package com.protonvpn.app.vpn.proxy

import android.app.Activity
import com.protonvpn.android.auth.usecase.CurrentUser
import com.protonvpn.android.settings.data.CustomDnsSettings
import com.protonvpn.android.settings.data.EffectiveCurrentUserSettings
import com.protonvpn.android.settings.data.KillSwitchMode
import com.protonvpn.android.settings.data.KillSwitchState
import com.protonvpn.android.settings.data.LocalUserSettings
import com.protonvpn.android.settings.data.ProxySettings
import com.protonvpn.android.ui.ForegroundActivityTracker
import com.protonvpn.android.vpn.VpnState
import com.protonvpn.android.vpn.VpnStateMonitor
import com.protonvpn.android.vpn.proxy.LocalProxyState
import com.protonvpn.android.vpn.proxy.ProxyEngine
import com.protonvpn.android.vpn.proxy.ProxyManager
import com.protonvpn.android.vpn.proxy.ProxyServerErrors
import com.protonvpn.android.vpn.proxy.ProxyServiceLauncher
import com.protonvpn.android.vpn.proxy.SocksEndpoint
import com.protonvpn.test.shared.TestCurrentUserProvider
import com.protonvpn.test.shared.TestDispatcherProvider
import com.protonvpn.test.shared.TestUser
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeEngine : ProxyEngine {
    val calls = mutableListOf<String>()
    var failProxyStart = false
    var failDnsStart = false
    var rejectDnsServers = false

    override fun startProxy(port: Int, username: String, password: String) {
        calls += "startProxy($port,$username,$password)"
        if (failProxyStart) throw Exception("address already in use")
    }

    override fun stopProxy() {
        calls += "stopProxy"
    }

    override fun startDns(port: Int) {
        calls += "startDns($port)"
        if (failDnsStart) throw Exception("address already in use")
    }

    override fun stopDns() {
        calls += "stopDns"
    }

    override fun setDnsUpstream(dnsServers: String) {
        calls += "setDnsUpstream($dnsServers)"
        if (rejectDnsServers && dnsServers.isNotEmpty()) throw Exception("upstream host must be an IP address")
    }

    override fun setKillSwitch(state: KillSwitchState) {
        calls += "setKillSwitch($state)"
    }

    override fun setSwitchingConnection(switching: Boolean) {
        calls += "setSwitching($switching)"
    }
}

private class FakeServiceLauncher : ProxyServiceLauncher {
    var allowStart = true
    var isRunning = false

    override fun start(): Boolean {
        if (allowStart) isRunning = true
        return allowStart
    }

    override fun stop() {
        isRunning = false
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyManagerTests {
    private lateinit var testScope: TestScope
    private lateinit var engine: FakeEngine
    private lateinit var serviceLauncher: FakeServiceLauncher
    private lateinit var state: LocalProxyState
    private lateinit var userProvider: TestCurrentUserProvider
    private lateinit var vpnStateMonitor: VpnStateMonitor
    private lateinit var settingsFlow: MutableStateFlow<LocalUserSettings>
    private lateinit var foregroundActivity: MutableStateFlow<Activity?>
    private lateinit var manager: ProxyManager

    @Before
    fun setup() {
        val dispatcher = UnconfinedTestDispatcher()
        testScope = TestScope(dispatcher)
        engine = FakeEngine()
        serviceLauncher = FakeServiceLauncher()
        state = LocalProxyState()
        userProvider = TestCurrentUserProvider(vpnUser = null)
        vpnStateMonitor = VpnStateMonitor()
        settingsFlow = MutableStateFlow(LocalUserSettings.Default)
        foregroundActivity = MutableStateFlow(mockk())
        manager = ProxyManager(
            mainScope = testScope.backgroundScope,
            dispatcherProvider = TestDispatcherProvider(dispatcher),
            engine = engine,
            serviceLauncher = serviceLauncher,
            state = state,
            currentUser = CurrentUser(userProvider),
            vpnStateMonitor = vpnStateMonitor,
            effectiveSettings = EffectiveCurrentUserSettings(testScope.backgroundScope, settingsFlow),
            foregroundActivityTracker = ForegroundActivityTracker(testScope.backgroundScope, foregroundActivity),
        )
    }

    private fun logIn() {
        userProvider.vpnUser = TestUser.plusUser.vpnUser
    }

    private fun logOut() {
        userProvider.vpnUser = null
    }

    private fun updateProxy(transform: (ProxySettings) -> ProxySettings) {
        settingsFlow.value = settingsFlow.value.copy(proxy = transform(settingsFlow.value.proxy))
    }

    private fun setActiveConnection(state: VpnState) {
        vpnStateMonitor.updateStatus(VpnStateMonitor.Status(state, null))
    }

    @Test
    fun `WHEN logged out THEN nothing runs`() = testScope.runTest {
        manager.start()
        assertEquals(emptyList<String>(), engine.calls)
        assertFalse(serviceLauncher.isRunning)
        assertFalse(state.serversRunning.value)
    }

    @Test
    fun `WHEN logged in THEN kill switch applies before any server starts`() = testScope.runTest {
        manager.start()
        logIn()
        assertEquals(
            listOf("setKillSwitch(None)", "setDnsUpstream()", "startDns(1053)", "startProxy(1080,,)"),
            engine.calls,
        )
        assertTrue(serviceLauncher.isRunning)
        assertTrue(state.serversRunning.value)
        assertEquals(SocksEndpoint(1080, "", ""), state.socksEndpoint)
        assertEquals(1053, state.dnsPort)
    }

    @Test
    fun `WHEN logged out afterwards THEN servers and service stop`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        logOut()
        assertEquals(listOf("stopProxy", "stopDns"), engine.calls)
        assertFalse(serviceLauncher.isRunning)
        assertFalse(state.serversRunning.value)
        assertNull(state.socksEndpoint)
        assertNull(state.dnsPort)
    }

    @Test
    fun `WHEN logged out and connecting with Guest Hole THEN servers run until it disconnects`() = testScope.runTest {
        manager.start()
        setActiveConnection(VpnState.Connecting)
        assertTrue(state.serversRunning.value)
        assertTrue(serviceLauncher.isRunning)

        setActiveConnection(VpnState.Disabled)
        assertFalse(state.serversRunning.value)
        assertFalse(serviceLauncher.isRunning)
    }

    @Test
    fun `WHEN disconnecting while logged in THEN servers keep running`() = testScope.runTest {
        manager.start()
        logIn()
        setActiveConnection(VpnState.Connected)
        engine.calls.clear()
        setActiveConnection(VpnState.Disabled)
        assertEquals(emptyList<String>(), engine.calls)
        assertTrue(state.serversRunning.value)
    }

    @Test
    fun `WHEN kill switch changes THEN only the kill switch is updated`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        updateProxy { it.copy(isKillSwitchEnabled = true) }
        updateProxy { it.copy(killSwitchMode = KillSwitchMode.Advanced) }
        updateProxy { it.copy(isKillSwitchEnabled = false) }
        assertEquals(listOf("setKillSwitch(Soft)", "setKillSwitch(Hard)", "setKillSwitch(None)"), engine.calls)
    }

    @Test
    fun `WHEN kill switch mode changes while it's off THEN the kill switch stays off`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        updateProxy { it.copy(killSwitchMode = KillSwitchMode.Advanced) }
        assertEquals(emptyList<String>(), engine.calls)
    }

    @Test
    fun `WHEN proxy port or credentials change THEN only the proxy restarts`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        updateProxy { it.copy(port = 2000) }
        updateProxy { it.copy(isAuthEnabled = true, username = "user", password = "pass") }
        assertEquals(listOf("startProxy(2000,,)", "startProxy(2000,user,pass)"), engine.calls)
        assertEquals(SocksEndpoint(2000, "user", "pass"), state.socksEndpoint)
    }

    @Test
    fun `WHEN authentication is off THEN stored credentials aren't used`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        updateProxy { it.copy(username = "user", password = "pass") }
        assertEquals(emptyList<String>(), engine.calls)
        assertEquals(SocksEndpoint(1080, "", ""), state.socksEndpoint)

        updateProxy { it.copy(isAuthEnabled = true) }
        updateProxy { it.copy(isAuthEnabled = false) }
        assertEquals(listOf("startProxy(1080,user,pass)", "startProxy(1080,,)"), engine.calls)
    }

    @Test
    fun `WHEN DNS port changes THEN only the DNS server restarts`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        updateProxy { it.copy(dnsPort = 2000) }
        assertEquals(listOf("startDns(2000)"), engine.calls)
        assertEquals(2000, state.dnsPort)
    }

    private fun setCustomDns(vararg servers: String) {
        settingsFlow.value = settingsFlow.value.copy(
            customDns = CustomDnsSettings(toggleEnabled = true, rawDnsList = servers.toList())
        )
    }

    @Test
    fun `WHEN custom DNS is set but not used when disconnected THEN the OS resolver stays`() = testScope.runTest {
        manager.start()
        logIn()
        engine.calls.clear()
        setCustomDns("1.1.1.1")
        assertEquals(emptyList<String>(), engine.calls)
    }

    @Test
    fun `WHEN custom DNS when disconnected is toggled THEN upstream switches between it and the OS resolver`() =
        testScope.runTest {
            setCustomDns("1.1.1.1")
            manager.start()
            logIn()
            engine.calls.clear()
            updateProxy { it.copy(useCustomDnsWhenDisconnected = true) }
            updateProxy { it.copy(useCustomDnsWhenDisconnected = false) }
            assertEquals(listOf("setDnsUpstream(1.1.1.1)", "setDnsUpstream()"), engine.calls)
        }

    @Test
    fun `WHEN custom DNS is set THEN upstream is updated without restarting the server`() = testScope.runTest {
        updateProxy { it.copy(useCustomDnsWhenDisconnected = true) }
        manager.start()
        logIn()
        engine.calls.clear()
        setCustomDns("1.1.1.1", "8.8.8.8")
        assertEquals(listOf("setDnsUpstream(1.1.1.1,8.8.8.8)"), engine.calls)
    }

    @Test
    fun `WHEN custom DNS is set at start THEN it's set before the server starts`() = testScope.runTest {
        updateProxy { it.copy(useCustomDnsWhenDisconnected = true) }
        setCustomDns("1.1.1.1")
        manager.start()
        logIn()
        assertEquals(listOf("setDnsUpstream(1.1.1.1)", "startDns(1053)"), engine.calls.filter { "Dns" in it })
    }

    @Test
    fun `WHEN proxy port is taken THEN error is reported, the other server runs and it's retried`() =
        testScope.runTest {
            engine.failProxyStart = true
            manager.start()
            logIn()
            assertEquals(ProxyServerErrors(proxyPort = 1080), state.errors.value)
            assertNull(state.socksEndpoint)
            assertEquals(1053, state.dnsPort)

            // Coming to foreground retries.
            engine.failProxyStart = false
            foregroundActivity.value = null
            foregroundActivity.value = mockk()
            assertEquals(ProxyServerErrors(), state.errors.value)
            assertEquals(SocksEndpoint(1080, "", ""), state.socksEndpoint)
        }

    @Test
    fun `WHEN DNS port is taken THEN error is reported and changing the port fixes it`() = testScope.runTest {
        engine.failDnsStart = true
        manager.start()
        logIn()
        assertEquals(ProxyServerErrors(dnsPort = 1053), state.errors.value)
        assertNull(state.dnsPort)

        engine.failDnsStart = false
        updateProxy { it.copy(dnsPort = 2000) }
        assertEquals(ProxyServerErrors(), state.errors.value)
        assertEquals(2000, state.dnsPort)
    }

    @Test
    fun `WHEN DNS servers are rejected THEN the port stays up and nothing falls back`() = testScope.runTest {
        engine.rejectDnsServers = true
        updateProxy { it.copy(useCustomDnsWhenDisconnected = true) }
        setCustomDns("1.1.1.01")
        manager.start()
        logIn()
        assertEquals(listOf("setDnsUpstream(1.1.1.01)", "startDns(1053)"), engine.calls.filter { "Dns" in it })

        engine.calls.clear()
        setCustomDns("8.8.8.08")
        assertEquals(listOf("setDnsUpstream(8.8.8.08)"), engine.calls)
        assertEquals(ProxyServerErrors(), state.errors.value)
        assertEquals(1053, state.dnsPort)
    }

    @Test
    fun `WHEN the system stops the service THEN it restarts in foreground`() = testScope.runTest {
        manager.start()
        logIn()
        serviceLauncher.isRunning = false
        manager.onServiceDestroyed()

        foregroundActivity.value = null
        foregroundActivity.value = mockk()
        assertTrue(serviceLauncher.isRunning)
    }

    @Test
    fun `WHEN service can't start in background THEN servers run and service starts in foreground`() =
        testScope.runTest {
            foregroundActivity.value = null
            serviceLauncher.allowStart = false
            manager.start()
            logIn()
            assertFalse(serviceLauncher.isRunning)
            assertTrue(state.serversRunning.value)

            serviceLauncher.allowStart = true
            foregroundActivity.value = mockk()
            assertTrue(serviceLauncher.isRunning)
        }

    @Test
    fun `WHEN service runs after a sticky restart and can't be started THEN logging out still stops it`() =
        testScope.runTest {
            foregroundActivity.value = null
            serviceLauncher.allowStart = false
            serviceLauncher.isRunning = true
            logIn()
            manager.start()
            assertTrue(serviceLauncher.isRunning)

            logOut()
            assertFalse(serviceLauncher.isRunning)
        }
}
