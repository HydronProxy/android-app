/*
 * Copyright (c) 2024 Proton AG
 *
 * This file is part of ProtonVPN.
 *
 * ProtonVPN is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * ProtonVPN is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with ProtonVPN.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.protonvpn.android.vpn

import android.os.Build
import androidx.annotation.VisibleForTesting
import com.protonvpn.android.logging.AppDNS
import com.protonvpn.android.logging.ProtonLogger
import com.protonvpn.android.utils.runCatchingCheckedExceptions
import com.protonvpn.android.vpn.proxy.LocalProxyState
import dagger.Reusable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import org.xbill.DNS.Lookup
import org.xbill.DNS.SimpleResolver
import org.xbill.DNS.Type
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

//TODO: add support in core
@Reusable
class VpnDns(
    private val inTunnel: StateFlow<Boolean>,
    private val systemResolver: suspend (String) -> List<InetAddress>,
    private val protonResolver: suspend (String) -> List<InetAddress>,
) : Dns {

    @Inject
    constructor(
        mainScope: CoroutineScope,
        vpnStateMonitor: VpnStateMonitor,
        localProxyState: LocalProxyState,
    ) : this(
        inTunnel = vpnStateMonitor.internalVpnProtocolState.map { it == VpnState.Connected }
            .stateIn(mainScope, SharingStarted.Eagerly, false),
        systemResolver = ::systemResolver,
        protonResolver = { hostname -> localServerResolver(hostname, localProxyState.dnsPort) },
    )

    @Throws(UnknownHostException::class)
    override fun lookup(hostname: String): List<InetAddress> = runBlocking {
        lookupSuspend(hostname)
    }

    @VisibleForTesting
    suspend fun lookupSuspend(hostname: String): List<InetAddress> {
        // The system resolver is outside of the tunnel, so don't use it while the API traffic goes through the tunnel.
        val result = if (!inTunnel.value || customLookupNotAvailable()) {
            systemResolver(hostname)
        } else {
            protonResolver(hostname)
        }
        return result.ifEmpty {
            val fallback = when (hostname) {
                "dns.google" -> "8.8.8.8"
                "dns.quad9.net" -> "9.9.9.9"
                "dns9.quad9.net" -> "9.9.9.9"
                "dns10.quad9.net" -> "9.9.9.10"
                "dns11.quad9.net" -> "9.9.9.11"
                "dns12.quad9.net" -> "9.9.9.12"
                else -> null
            }
            if (fallback != null)
                InetAddress.getAllByName(fallback).toList()
            else
                throw UnknownHostException("Unable to resolve host \"$hostname\". Please check your connection.")
        }
    }

    private fun customLookupNotAvailable() =
        // org.xbill.DNS.Lookup crashes on API 25 but it's shouldn't have system DNS setting anyway.
        // SDK_INT 0 is for JVM unit tests.
        Build.VERSION.SDK_INT in 1..<26
}

private fun systemResolver(hostname: String): List<InetAddress> =
    try {
        Dns.SYSTEM.lookup(hostname)
    } catch (e: IOException) {
        ProtonLogger.log(AppDNS, "System DNS failed to resolve $hostname (${e.message})")
        emptyList()
    }

// The local DNS server forwards to the tunnel's DNS servers. If it's not running, there's no way into the tunnel.
private fun localServerResolver(hostname: String, port: Int?): List<InetAddress> =
    if (port != null) resolveHostname(hostname, port) else systemResolver(hostname)

private fun resolveHostname(hostname: String, port: Int): List<InetAddress> = {
    val resolver = SimpleResolver("127.0.0.1")
    resolver.port = port
    resolver.timeout = 2.seconds.toJavaDuration()
    val lookup = Lookup(hostname, Type.A)
    lookup.setResolver(resolver)
    val records = lookup.run()
    records?.mapNotNull { (it as? org.xbill.DNS.ARecord)?.address }
}.runCatchingCheckedExceptions {
    ProtonLogger.log(AppDNS, "Proton DNS failed to resolve $hostname (${it.message})")
    null
} ?: emptyList()
