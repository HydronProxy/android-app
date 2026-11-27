package com.protonvpn.mocks

import com.protonvpn.android.settings.data.KillSwitchState
import com.protonvpn.android.vpn.proxy.ProxyEngine
import com.protonvpn.android.vpn.proxy.ProxyServiceLauncher
import javax.inject.Inject

class NoopProxyEngine @Inject constructor() : ProxyEngine {
    override fun startProxy(port: Int, username: String, password: String) = Unit
    override fun stopProxy() = Unit
    override fun startDns(port: Int) = Unit
    override fun stopDns() = Unit
    override fun setDnsUpstream(dnsServers: String) = Unit
    override fun setKillSwitch(state: KillSwitchState) = Unit
    override fun setSwitchingConnection(switching: Boolean) = Unit
}

class NoopProxyServiceLauncher @Inject constructor() : ProxyServiceLauncher {
    override fun start() = true
    override fun stop() = Unit
}
