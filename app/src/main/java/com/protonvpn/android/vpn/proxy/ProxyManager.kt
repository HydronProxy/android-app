package com.protonvpn.android.vpn.proxy

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.protonvpn.android.auth.usecase.CurrentUser
import com.protonvpn.android.concurrency.VpnDispatcherProvider
import com.protonvpn.android.logging.LogCategory
import com.protonvpn.android.logging.LogLevel
import com.protonvpn.android.logging.ProtonLogger
import com.protonvpn.android.settings.data.EffectiveCurrentUserSettings
import com.protonvpn.android.settings.data.ProxySettings
import com.protonvpn.android.ui.ForegroundActivityTracker
import com.protonvpn.android.vpn.VpnState
import com.protonvpn.android.vpn.VpnStateMonitor
import com.protonvpn.android.vpn.wireguard.WireguardWrapperService
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import javax.inject.Inject
import javax.inject.Singleton

interface ProxyServiceLauncher {
    // Returns false when Android doesn't allow a foreground service to start right now.
    fun start(): Boolean
    fun stop()
}

@Reusable
class ProxyServiceLauncherImpl @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : ProxyServiceLauncher {
    private val intent get() = Intent(appContext, WireguardWrapperService::class.java)

    override fun start(): Boolean = try {
        ContextCompat.startForegroundService(appContext, intent)
        true
    } catch (e: IllegalStateException) {
        // Typically ForegroundServiceStartNotAllowedException when in background.
        ProtonLogger.logCustom(LogLevel.WARN, LogCategory.CONN, "Unable to start proxy service: $e")
        false
    }

    override fun stop() {
        appContext.stopService(intent)
    }
}

/**
 * Runs the local SOCKS5 and DNS servers while the user is logged in or a connection is active, the latter being
 * for Guest Hole. Otherwise their ports are closed, which blocks client apps just like a hard kill switch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ProxyManager @Inject constructor(
    private val mainScope: CoroutineScope,
    private val dispatcherProvider: VpnDispatcherProvider,
    private val engine: ProxyEngine,
    private val serviceLauncher: ProxyServiceLauncher,
    private val state: LocalProxyState,
    private val currentUser: CurrentUser,
    private val vpnStateMonitor: VpnStateMonitor,
    private val effectiveSettings: EffectiveCurrentUserSettings,
    private val foregroundActivityTracker: ForegroundActivityTracker,
) {
    private data class ServerConfig(val proxy: ProxySettings, val dnsServers: String)

    private var appliedConfig: ServerConfig? = null
    private var isServiceStarted = false

    fun start() {
        val shouldRun = combine(
            currentUser.vpnUserFlow.map { it != null },
            vpnStateMonitor.status.map { it.state != VpnState.Disabled },
        ) { isLoggedIn, isConnectionActive -> isLoggedIn || isConnectionActive }
            .distinctUntilChanged()

        val serverConfig = combine(
            effectiveSettings.effectiveSettings,
            foregroundActivityTracker.isInForegroundFlow, // Coming to foreground retries failed servers.
        ) { settings, _ ->
            // Only used without a tunnel. An empty list makes the DNS server use the OS resolver.
            val dnsServers =
                if (settings.proxy.useCustomDnsWhenDisconnected) settings.customDns.effectiveDnsList else emptyList()
            ServerConfig(settings.proxy, dnsServers.joinToString(","))
        }

        shouldRun
            .flatMapLatest { if (it) serverConfig else flowOf(null) }
            .onEach(::applyConfig)
            .launchIn(mainScope + dispatcherProvider.Io)

        combine(shouldRun, foregroundActivityTracker.isInForegroundFlow) { run, _ -> run }
            .onEach(::updateService)
            .launchIn(mainScope)
    }

    private fun applyConfig(config: ServerConfig?) {
        val old = appliedConfig
        appliedConfig = config
        if (config == null) {
            if (old != null) stopServers()
            return
        }

        // The kill switch goes first: no client may get through before it applies.
        if (old?.proxy?.killSwitch != config.proxy.killSwitch) {
            ProtonLogger.logCustom(LogCategory.CONN, "Proxy kill switch: ${config.proxy.killSwitch}")
            engine.setKillSwitch(config.proxy.killSwitch)
        }
        updateDns(old, config)
        updateProxy(config)
        state.serversRunning.value = true
    }

    private fun updateDns(old: ServerConfig?, new: ServerConfig) {
        if (old?.dnsServers != new.dnsServers) {
            try {
                engine.setDnsUpstream(new.dnsServers)
            } catch (e: Exception) { // gomobile only declares java.lang.Exception.
                // Custom DNS is validated at input, so this is a bug. The DNS server refuses the queries.
                ProtonLogger.logCustom(LogLevel.ERROR, LogCategory.CONN, "Invalid DNS servers: ${e.message}")
            }
        }

        val port = new.proxy.dnsPort
        if (state.dnsPort == port) return
        try {
            engine.startDns(port)
            state.dnsPort = port
            state.errors.update { it.copy(dnsPort = null) }
        } catch (e: Exception) {
            logStartError("DNS server on port $port", e)
            state.dnsPort = null
            state.errors.update { it.copy(dnsPort = port) }
        }
    }

    private fun updateProxy(new: ServerConfig) {
        val endpoint = with(new.proxy) { SocksEndpoint(port, activeUsername, activePassword) }
        if (state.socksEndpoint == endpoint) return
        try {
            engine.startProxy(endpoint.port, endpoint.username, endpoint.password)
            state.socksEndpoint = endpoint
            state.errors.update { it.copy(proxyPort = null) }
        } catch (e: Exception) {
            logStartError("SOCKS5 server on port ${endpoint.port}", e)
            state.socksEndpoint = null
            state.errors.update { it.copy(proxyPort = endpoint.port) }
        }
    }

    private fun stopServers() {
        engine.stopProxy()
        engine.stopDns()
        state.socksEndpoint = null
        state.dnsPort = null
        state.errors.value = ProxyServerErrors()
        state.serversRunning.value = false
    }

    // The system can stop the service, such as when it couldn't enter foreground. The next update restarts it.
    fun onServiceDestroyed() {
        isServiceStarted = false
    }

    private fun updateService(shouldRun: Boolean) {
        if (!shouldRun) {
            // Whatever isServiceStarted says: after a sticky restart the service runs even if starting it was refused.
            serviceLauncher.stop()
            isServiceStarted = false
        } else if (!isServiceStarted) {
            isServiceStarted = serviceLauncher.start()
        }
    }

    private fun logStartError(what: String, e: Exception) {
        ProtonLogger.logCustom(LogLevel.ERROR, LogCategory.CONN, "Unable to start $what: ${e.message}")
    }
}
