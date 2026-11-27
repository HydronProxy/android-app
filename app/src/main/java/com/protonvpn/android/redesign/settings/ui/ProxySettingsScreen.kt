package com.protonvpn.android.redesign.settings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.protonvpn.android.R
import com.protonvpn.android.base.ui.ProtonSolidButton
import com.protonvpn.android.base.ui.SettingsFeatureToggle
import com.protonvpn.android.redesign.base.ui.ProtonOutlinedTextField
import com.protonvpn.android.settings.data.ProxySettings
import com.protonvpn.android.tv.settings.TvSettingsItemSwitch
import com.protonvpn.android.tv.ui.TvUiConstants
import com.protonvpn.android.vpn.proxy.ProxyServerErrors
import me.proton.core.compose.theme.ProtonTheme
import me.proton.core.compose.theme.defaultSmallWeak
import me.proton.core.presentation.R as CoreR

@Composable
fun ProxySettingsScreen(
    onClose: () -> Unit,
    viewModel: ProxySettingsViewModel = hiltViewModel(),
) {
    val settings = viewModel.settings.collectAsStateWithLifecycle(initialValue = null).value ?: return
    val serverErrors = viewModel.serverErrors.collectAsStateWithLifecycle().value
    SubSetting(
        modifier = Modifier.imePadding(), // Keep the lower fields and Save reachable above the keyboard.
        title = stringResource(R.string.settings_proxy_title),
        onClose = onClose,
    ) {
        ProxySettingsForm(
            settings = settings,
            serverErrors = serverErrors,
            onSave = { input ->
                viewModel.save(input)
                onClose()
            },
        )
    }
}

@Composable
private fun ProxySettingsForm(
    settings: ProxySettings,
    serverErrors: ProxyServerErrors,
    onSave: (ProxySettingsInput) -> Unit,
) {
    var port by rememberSaveable { mutableStateOf(settings.port.toString()) }
    var dnsPort by rememberSaveable { mutableStateOf(settings.dnsPort.toString()) }
    var isAuthEnabled by rememberSaveable { mutableStateOf(settings.isAuthEnabled) }
    var username by rememberSaveable { mutableStateOf(settings.username) }
    var password by rememberSaveable { mutableStateOf(settings.password) }
    var isPasswordVisible by rememberSaveable { mutableStateOf(false) }
    var showErrors by rememberSaveable { mutableStateOf(false) }

    val input = ProxySettingsInput(port, dnsPort, isAuthEnabled, username, password)
    val inputErrors = validateProxySettings(input)
    val errors = if (showErrors) inputErrors else ProxySettingsInputErrors()
    // Errors are shown after trying to save, until the next edit.
    LaunchedEffect(input) { showErrors = false }

    val focusManager = LocalFocusManager.current
    val submit = {
        if (inputErrors.isValid) {
            focusManager.clearFocus()
            onSave(input)
        } else {
            showErrors = true
        }
    }

    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingsSectionHeading(text = stringResource(R.string.settings_proxy_servers_heading))
        PortField(
            value = port,
            onValueChange = { port = it },
            label = stringResource(R.string.settings_proxy_port),
            error = errors.port?.let { stringResource(it) }
                ?: serverErrors.proxyPort?.toPortInUseError(port),
        )
        PortField(
            value = dnsPort,
            onValueChange = { dnsPort = it },
            label = stringResource(R.string.settings_proxy_dns_port),
            error = errors.dnsPort?.let { stringResource(it) }
                ?: serverErrors.dnsPort?.toPortInUseError(dnsPort),
        )
        Text(
            text = stringResource(R.string.settings_proxy_servers_note),
            style = ProtonTheme.typography.defaultSmallWeak,
        )

        SettingsSectionHeading(text = stringResource(R.string.settings_proxy_auth_heading))
        SettingsFeatureToggle(
            label = stringResource(R.string.settings_proxy_auth_toggle),
            checked = isAuthEnabled,
            onCheckedChange = { isAuthEnabled = it },
        )
        Text(
            text = stringResource(R.string.settings_proxy_auth_description),
            style = ProtonTheme.typography.defaultSmallWeak,
        )
        AnimatedVisibility(visible = isAuthEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ProtonOutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = username,
                    onValueChange = { username = it },
                    labelText = stringResource(R.string.settings_proxy_username),
                    isError = errors.username != null,
                    errorText = errors.username?.let { stringResource(it) },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    singleLine = true,
                )
                ProtonOutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = password,
                    onValueChange = { password = it },
                    labelText = stringResource(R.string.settings_proxy_password),
                    isError = errors.password != null,
                    errorText = errors.password?.let { stringResource(it) },
                    visualTransformation =
                        if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                            Icon(
                                painter = painterResource(
                                    if (isPasswordVisible) CoreR.drawable.ic_proton_eye_slash
                                    else CoreR.drawable.ic_proton_eye
                                ),
                                contentDescription = stringResource(
                                    if (isPasswordVisible) R.string.settings_proxy_hide_password
                                    else R.string.settings_proxy_show_password
                                ),
                            )
                        }
                    },
                )
            }
        }
        ProtonSolidButton(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            enabled = input != settings.toInput(),
            onClick = submit,
        ) {
            Text(stringResource(R.string.saveButton))
        }
    }
}

// For the Custom DNS screens. Not shown when editing a profile: the setting is global.
@Composable
fun CustomDnsWhenDisconnectedToggle(
    modifier: Modifier = Modifier,
    viewModel: ProxySettingsViewModel = hiltViewModel(),
) {
    val settings = viewModel.settings.collectAsStateWithLifecycle(initialValue = null).value ?: return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsFeatureToggle(
            label = stringResource(R.string.settings_proxy_custom_dns_when_disconnected),
            checked = settings.useCustomDnsWhenDisconnected,
            onCheckedChange = viewModel::setUseCustomDnsWhenDisconnected,
        )
        Text(
            text = stringResource(R.string.settings_proxy_custom_dns_when_disconnected_description),
            style = ProtonTheme.typography.defaultSmallWeak,
        )
    }
}

@Composable
fun TvCustomDnsWhenDisconnectedToggle(
    modifier: Modifier = Modifier,
    viewModel: ProxySettingsViewModel = hiltViewModel(),
) {
    val settings = viewModel.settings.collectAsStateWithLifecycle(initialValue = null).value ?: return
    Column(modifier = modifier) {
        TvSettingsItemSwitch(
            title = stringResource(R.string.settings_proxy_custom_dns_when_disconnected),
            checked = settings.useCustomDnsWhenDisconnected,
            onToggle = viewModel::setUseCustomDnsWhenDisconnected,
        )
        Text(
            modifier = Modifier
                .padding(horizontal = TvUiConstants.SelectionPaddingHorizontal)
                .padding(top = 12.dp, bottom = 16.dp),
            text = stringResource(R.string.settings_proxy_custom_dns_when_disconnected_description),
            style = ProtonTheme.typography.body2Regular,
            color = ProtonTheme.colors.textHint,
        )
    }
}

// The error of a port that failed to start applies only while the field still shows that port.
@Composable
private fun Int.toPortInUseError(fieldValue: String): String? =
    if (toString() == fieldValue) stringResource(R.string.settings_proxy_port_in_use, this) else null

@Composable
private fun PortField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
) {
    ProtonOutlinedTextField(
        modifier = Modifier.fillMaxWidth(),
        value = value,
        onValueChange = { onValueChange(it.filter(Char::isDigit).take(MAX_PORT_DIGITS)) },
        labelText = label,
        isError = error != null,
        errorText = error,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
        singleLine = true,
    )
}

private const val MAX_PORT_DIGITS = 5
