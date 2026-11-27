package com.protonvpn.android.vpn.proxy

import com.proton.gopenpgp.wgAndroid.WgAndroid
import com.protonvpn.android.settings.data.KillSwitchState
import javax.inject.Inject

// Keeps the Go library, which JVM tests can't load, out of the classes that use it.
interface ProxyEngine {
    fun startProxy(port: Int, username: String, password: String)
    fun stopProxy()
    fun startDns(port: Int)
    fun stopDns()
    fun setDnsUpstream(dnsServers: String)
    fun setKillSwitch(state: KillSwitchState)
    fun setSwitchingConnection(switching: Boolean)
}

class WgAndroidProxyEngine @Inject constructor() : ProxyEngine {
    override fun startProxy(port: Int, username: String, password: String) =
        WgAndroid.startProxy(port, username, password)

    override fun stopProxy() = WgAndroid.stopProxy()

    override fun startDns(port: Int) = WgAndroid.startDns(port)

    override fun stopDns() = WgAndroid.stopDns()

    override fun setDnsUpstream(dnsServers: String) = WgAndroid.setDnsUpstream(dnsServers)

    override fun setKillSwitch(state: KillSwitchState) = WgAndroid.setKillSwitch(
        when (state) {
            KillSwitchState.None -> WgAndroid.KillSwitchNone
            KillSwitchState.Soft -> WgAndroid.KillSwitchSoft
            KillSwitchState.Hard -> WgAndroid.KillSwitchHard
        }
    )

    override fun setSwitchingConnection(switching: Boolean) = WgAndroid.setSwitchingConnection(switching)
}
