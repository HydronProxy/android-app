package com.protonvpn.android.redesign.settings.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import com.protonvpn.android.R
import com.protonvpn.android.settings.data.CurrentUserLocalSettingsManager
import com.protonvpn.android.settings.data.EffectiveCurrentUserSettings
import com.protonvpn.android.settings.data.ProxySettings
import com.protonvpn.android.vpn.proxy.LocalProxyState
import com.protonvpn.android.vpn.proxy.ProxyServerErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProxySettingsInput(
    val port: String,
    val dnsPort: String,
    val isAuthEnabled: Boolean,
    val username: String,
    val password: String,
)

data class ProxySettingsInputErrors(
    @StringRes val port: Int? = null,
    @StringRes val dnsPort: Int? = null,
    @StringRes val username: Int? = null,
    @StringRes val password: Int? = null,
) {
    val isValid get() = this == ProxySettingsInputErrors()
}

fun ProxySettings.toInput() =
    ProxySettingsInput(port.toString(), dnsPort.toString(), isAuthEnabled, username, password)

private const val MIN_PORT = 1024 // Android doesn't let apps listen on lower ports.
private const val MAX_PORT = 65535
private const val MAX_CREDENTIAL_BYTES = 255 // The SOCKS5 limit.

fun validateProxySettings(input: ProxySettingsInput): ProxySettingsInputErrors {
    fun checkPort(value: String) =
        if (value.toIntOrNull() in MIN_PORT..MAX_PORT) null else R.string.settings_proxy_port_invalid
    // SOCKS5 requires both a username and a password, 1 to 255 bytes each.
    fun checkCredential(value: String, @StringRes emptyError: Int) = when {
        !input.isAuthEnabled -> null
        value.isEmpty() -> emptyError
        value.toByteArray().size > MAX_CREDENTIAL_BYTES -> R.string.settings_proxy_credential_too_long
        else -> null
    }

    val portError = checkPort(input.port)
    val dnsPortError = checkPort(input.dnsPort)
    val samePorts = portError == null && dnsPortError == null && input.port.toInt() == input.dnsPort.toInt()
    return ProxySettingsInputErrors(
        port = portError,
        dnsPort = dnsPortError ?: R.string.settings_proxy_ports_same.takeIf { samePorts },
        username = checkCredential(input.username, R.string.settings_proxy_username_empty),
        password = checkCredential(input.password, R.string.settings_proxy_password_empty),
    )
}

@HiltViewModel
class ProxySettingsViewModel @Inject constructor(
    private val mainScope: CoroutineScope,
    private val userSettingsManager: CurrentUserLocalSettingsManager,
    effectiveSettings: EffectiveCurrentUserSettings,
    localProxyState: LocalProxyState,
) : ViewModel() {
    val settings: Flow<ProxySettings> = effectiveSettings.effectiveSettings.map { it.proxy }.distinctUntilChanged()
    val serverErrors: StateFlow<ProxyServerErrors> = localProxyState.errors

    // Expects a valid input.
    fun save(input: ProxySettingsInput) {
        mainScope.launch {
            userSettingsManager.updateProxy {
                it.copy(
                    port = input.port.toInt(),
                    dnsPort = input.dnsPort.toInt(),
                    isAuthEnabled = input.isAuthEnabled,
                    username = input.username,
                    password = input.password,
                )
            }
        }
    }

    // Used by the Custom DNS screens, which save each change straight away.
    fun setUseCustomDnsWhenDisconnected(enabled: Boolean) {
        mainScope.launch {
            userSettingsManager.updateProxy { it.copy(useCustomDnsWhenDisconnected = enabled) }
        }
    }
}
