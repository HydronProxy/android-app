package com.protonvpn.app.vpn.proxy

import com.protonvpn.android.R
import com.protonvpn.android.redesign.settings.ui.ProxySettingsInput
import com.protonvpn.android.redesign.settings.ui.SettingValue
import com.protonvpn.android.redesign.settings.ui.SettingsViewModel
import com.protonvpn.android.redesign.settings.ui.toInput
import com.protonvpn.android.redesign.settings.ui.validateProxySettings
import com.protonvpn.android.settings.data.KillSwitchMode
import com.protonvpn.android.settings.data.ProxySettings
import com.protonvpn.android.utils.isValidDnsIp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxySettingsTests {
    private fun input(
        port: String = "1080",
        dnsPort: String = "1053",
        isAuthEnabled: Boolean = false,
        username: String = "",
        password: String = "",
    ) = ProxySettingsInput(port, dnsPort, isAuthEnabled, username, password)

    private fun authInput(username: String = "user", password: String = "pass") =
        input(isAuthEnabled = true, username = username, password = password)

    @Test
    fun `defaults are valid`() {
        assertTrue(validateProxySettings(ProxySettings().toInput()).isValid)
    }

    @Test
    fun `ports must be in the range that apps can listen on`() {
        listOf("", "abc", "0", "1023", "65536", "-1").forEach {
            assertEquals(it, R.string.settings_proxy_port_invalid, validateProxySettings(input(port = it)).port)
            assertEquals(it, R.string.settings_proxy_port_invalid, validateProxySettings(input(dnsPort = it)).dnsPort)
        }
        assertTrue(validateProxySettings(input(port = "1024", dnsPort = "65535")).isValid)
    }

    @Test
    fun `ports must differ`() {
        val errors = validateProxySettings(input(port = "2000", dnsPort = "2000"))
        assertEquals(R.string.settings_proxy_ports_same, errors.dnsPort)
        assertFalse(errors.isValid)
    }

    @Test
    fun `credentials are limited to 255 bytes, not characters`() {
        assertTrue(validateProxySettings(authInput("a".repeat(255), "a".repeat(255))).isValid)
        assertEquals(
            R.string.settings_proxy_credential_too_long,
            validateProxySettings(authInput(username = "é".repeat(128))).username,
        )
        assertEquals(
            R.string.settings_proxy_credential_too_long,
            validateProxySettings(authInput(password = "a".repeat(256))).password,
        )
    }

    @Test
    fun `authentication needs both a username and a password`() {
        assertTrue(validateProxySettings(authInput()).isValid)
        assertEquals(R.string.settings_proxy_username_empty, validateProxySettings(authInput(username = "")).username)
        assertEquals(R.string.settings_proxy_password_empty, validateProxySettings(authInput(password = "")).password)
    }

    @Test
    fun `hidden credentials aren't validated when authentication is off`() {
        assertTrue(validateProxySettings(input(username = "user")).isValid)
        assertTrue(validateProxySettings(input(password = "a".repeat(256))).isValid)
    }

    @Test
    fun `saved settings convert to the input that the form compares against`() {
        val settings = ProxySettings(port = 2000, dnsPort = 2001, isAuthEnabled = true, username = "user", password = "pass")
        assertEquals(ProxySettingsInput("2000", "2001", true, "user", "pass"), settings.toInput())
    }

    @Test
    fun `proxy row only shows a value when a server failed to start`() {
        assertEquals(null, SettingsViewModel.SettingViewState.Proxy(hasServerError = false).settingValueView)
        assertEquals(
            SettingValue.SettingStringRes(R.string.settings_proxy_state_port_error),
            SettingsViewModel.SettingViewState.Proxy(hasServerError = true).settingValueView,
        )
    }

    @Test
    fun `kill switch row shows off or the mode`() {
        fun value(isEnabled: Boolean, mode: KillSwitchMode) =
            SettingsViewModel.SettingViewState.KillSwitch(isEnabled, mode).settingValueView

        assertEquals(SettingValue.SettingStringRes(R.string.netshield_state_off), value(false, KillSwitchMode.Advanced))
        assertEquals(
            SettingValue.SettingStringRes(R.string.settings_kill_switch_standard),
            value(true, KillSwitchMode.Standard),
        )
        assertEquals(
            SettingValue.SettingStringRes(R.string.settings_kill_switch_advanced),
            value(true, KillSwitchMode.Advanced),
        )
    }

    @Test
    fun `DNS servers are limited to plain addresses`() {
        listOf("1.1.1.1", "2001:0db8::1", "::ffff:1.1.1.1", "1:2:3:4:5:6:7:8")
            .forEach { assertTrue(it, it.isValidDnsIp()) }
        listOf(
            "1.1.1.01", "fe80::1%wlan0", "00001::1", "1.1.1.*", "1.1.1.1-5", "2001:db8::*", "*", "10.0.0.355-",
            "127.0.0.1", "1.1.1.1/32", " 1.1.1.1",
        ).forEach { assertFalse(it, it.isValidDnsIp()) }
    }

    @Test
    fun `password isn't exposed by toString`() {
        assertFalse(ProxySettings(password = "secret").toString().contains("secret"))
    }
}
