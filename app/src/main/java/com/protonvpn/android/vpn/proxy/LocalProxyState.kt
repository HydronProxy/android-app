package com.protonvpn.android.vpn.proxy

import com.protonvpn.android.vpn.VpnState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class SocksEndpoint(val port: Int, val username: String, val password: String)

// The ports of the servers that failed to start.
data class ProxyServerErrors(val proxyPort: Int? = null, val dnsPort: Int? = null)

// The current state of the local servers. It has no dependencies, so that the shared OkHttp client can use it.
@Singleton
class LocalProxyState @Inject constructor() {
    @Volatile var socksEndpoint: SocksEndpoint? = null
    @Volatile var dnsPort: Int? = null

    // Set by the backend. This is the backend's own state rather than VpnStateMonitor's, which is updated
    // asynchronously: new sockets must see it before the backend resets OkHttp's connections.
    @Volatile var vpnProtocolState: StateFlow<VpnState>? = null

    val serversRunning = MutableStateFlow(false)
    val errors = MutableStateFlow(ProxyServerErrors())

    val isTunnelUp: Boolean get() = vpnProtocolState?.value == VpnState.Connected
}
