package com.protonvpn.android.redesign.settings.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.protonvpn.android.R
import com.protonvpn.android.base.ui.largeScreenContentPadding
import com.protonvpn.android.base.ui.rtlMirror
import com.protonvpn.android.redesign.base.ui.SettingsRadioItemSmall
import com.protonvpn.android.settings.data.KillSwitchMode

@Composable
fun KillSwitchSetting(
    onClose: () -> Unit,
    killSwitch: SettingsViewModel.SettingViewState.KillSwitch,
    onLearnMore: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onModeSelected: (KillSwitchMode) -> Unit,
) {
    val listState = rememberLazyListState()
    FeatureSubSettingScaffold(
        title = stringResource(id = killSwitch.titleRes),
        onClose = onClose,
        listState = listState,
        titleInListIndex = 1,
    ) { contentPadding ->
        val horizontalItemPaddingModifier = Modifier
            .padding(horizontal = 16.dp)
            .largeScreenContentPadding()
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(contentPadding)
        ) {
            addFeatureSettingItems(
                setting = killSwitch,
                imageRes = R.drawable.killswitch_settings_promo,
                onLearnMore = onLearnMore,
                onToggle = onToggle,
                itemModifier = horizontalItemPaddingModifier,
                imageModifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .rtlMirror(),
            )
            if (killSwitch.value) {
                KillSwitchMode.entries.forEach { mode ->
                    item(key = mode) {
                        SettingsRadioItemSmall(
                            title = stringResource(mode.titleRes),
                            description = stringResource(mode.descriptionRes),
                            selected = mode == killSwitch.mode,
                            onSelected = { onModeSelected(mode) },
                            horizontalContentPadding = 16.dp,
                            modifier = Modifier
                                .largeScreenContentPadding()
                                .animateItem(),
                        )
                    }
                }
            }
        }
    }
}

internal val KillSwitchMode.titleRes: Int
    @StringRes get() = when (this) {
        KillSwitchMode.Standard -> R.string.settings_kill_switch_standard
        KillSwitchMode.Advanced -> R.string.settings_kill_switch_advanced
    }

private val KillSwitchMode.descriptionRes: Int
    @StringRes get() = when (this) {
        KillSwitchMode.Standard -> R.string.settings_kill_switch_standard_description
        KillSwitchMode.Advanced -> R.string.settings_kill_switch_advanced_description
    }
