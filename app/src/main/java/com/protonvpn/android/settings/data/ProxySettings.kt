package com.protonvpn.android.settings.data

import kotlinx.serialization.Serializable

// The kill switch setting's modes, named as in the UI. Persisted by name.
@Serializable
enum class KillSwitchMode { Standard, Advanced }

// How traffic through the proxy is handled when the VPN is not connected. Not persisted.
enum class KillSwitchState { None, Soft, Hard }

@Serializable
data class ProxySettings(
    val port: Int = 1080,
    val dnsPort: Int = 1053,
    // Off: without a tunnel the DNS server answers with the OS resolver, as DNS works without a VpnService.
    val useCustomDnsWhenDisconnected: Boolean = false,
    val isAuthEnabled: Boolean = false,
    // Kept while authentication is off, so that turning it back on restores them.
    val username: String = "",
    val password: String = "",
    val isKillSwitchEnabled: Boolean = false,
    val killSwitchMode: KillSwitchMode = KillSwitchMode.Standard,
) {
    val killSwitch: KillSwitchState get() = when {
        !isKillSwitchEnabled -> KillSwitchState.None
        killSwitchMode == KillSwitchMode.Standard -> KillSwitchState.Soft
        else -> KillSwitchState.Hard
    }

    // The credentials the server enforces. Empty ones disable authentication.
    val activeUsername: String get() = if (isAuthEnabled) username else ""
    val activePassword: String get() = if (isAuthEnabled) password else ""

    override fun toString() =
        "ProxySettings(port=$port, dnsPort=$dnsPort, customDnsWhenDisconnected=$useCustomDnsWhenDisconnected, " +
            "auth=$isAuthEnabled, killSwitch=$killSwitch)"
}
