package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.StringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import listenup.composeapp.generated.resources.profiles_checking
import listenup.composeapp.generated.resources.common_sign_out_unsent_title
import listenup.composeapp.generated.resources.common_sign_out_unsent_text
import listenup.composeapp.generated.resources.common_sign_out_unsent_confirm
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.SleepTimerChoices
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.player_sheet_custom_minutes
import listenup.composeapp.generated.resources.profiles_sign_out_switch
import listenup.composeapp.generated.resources.profiles_sign_out_title
import listenup.composeapp.generated.resources.settings_default_timer_hint
import listenup.composeapp.generated.resources.tv_off
import listenup.composeapp.generated.resources.tv_sign_out_of
import listenup.composeapp.generated.resources.tv_sign_out_text
import listenup.composeapp.generated.resources.tv_sign_out_text_shared
import listenup.composeapp.generated.resources.tv_skip_back
import listenup.composeapp.generated.resources.settings_skip_forward
import listenup.composeapp.generated.resources.tv_skip_seconds
import listenup.composeapp.generated.resources.tv_usual_sleep_timer
import listenup.composeapp.generated.resources.tv_usual_speed
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.minutes

private const val COLUMNS = 3

/** The choices behind each setting. Each closes with the choice that is made. */
@Composable
internal fun TvSettingsPanels(
    panel: TvSettingsPanel?,
    settings: TvSettings,
    name: String,
    actions: TvSettingsActions,
    onClose: () -> Unit,
) {
    PadPanel(
        isOpen = panel == TvSettingsPanel.SkipBack,
        title = stringResource(Res.string.tv_skip_back),
        choices = PlaybackPresets.skipBackwardChoicesIncluding(settings.skipBackSec),
        current = settings.skipBackSec,
        label = { skipLabel(it) },
        onChoose = actions.skipBack,
        onClose = onClose,
    )
    PadPanel(
        isOpen = panel == TvSettingsPanel.SkipForward,
        title = stringResource(Res.string.settings_skip_forward),
        choices = PlaybackPresets.skipForwardChoicesIncluding(settings.skipForwardSec),
        current = settings.skipForwardSec,
        label = { skipLabel(it) },
        onChoose = actions.skipForward,
        onClose = onClose,
    )
    PadPanel(
        isOpen = panel == TvSettingsPanel.Speed,
        title = stringResource(Res.string.tv_usual_speed),
        choices = PlaybackPresets.speedChoicesIncluding(settings.speed),
        current = settings.speed,
        // Two speeds that read the same are the same.
        label = { PlaybackPresets.speedLabel(it) },
        onChoose = actions.speed,
        onClose = onClose,
    )
    UsualSleepPanel(isOpen = panel == TvSettingsPanel.Sleep, settings = settings, actions = actions, onClose = onClose)
    SignOutPanel(isOpen = panel == TvSettingsPanel.SignOut, name = name, actions = actions, onClose = onClose)
}

@Composable
private fun skipLabel(sec: Int): String =
    if (sec % SECONDS_PER_MINUTE == 0) {
        stringResource(Res.string.player_sheet_custom_minutes, sec / SECONDS_PER_MINUTE)
    } else {
        stringResource(Res.string.tv_skip_seconds, sec)
    }

/** Short choices, three beside each other, open on the one in use. */
@Composable
private fun <T> PadPanel(
    isOpen: Boolean,
    title: String,
    choices: List<T>,
    current: T,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = title, onClose = onClose) {
        val inUse = label(current)
        // Fixed as it opens: a choice is saved while the panel still slides away.
        val start = remember { FocusRequester() }
        LaunchedEffect(Unit) { start.requestFocus() }
        for (row in choices.chunked(COLUMNS)) {
            Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
                for (choice in row) {
                    val text = label(choice)
                    PadKey(
                        text = text,
                        onClick = {
                            onChoose(choice)
                            onClose()
                        },
                        isChosen = text == inUse,
                        modifier =
                            Modifier
                                .weight(1f)
                                .then(if (text == inUse) Modifier.focusRequester(start) else Modifier),
                    )
                }
                repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun UsualSleepPanel(
    isOpen: Boolean,
    settings: TvSettings,
    actions: TvSettingsActions,
    onClose: () -> Unit,
) {
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.tv_usual_sleep_timer),
        onClose = onClose,
        note = stringResource(Res.string.settings_default_timer_hint),
    ) {
        val choices =
            SleepTimerChoices
                .defaultChoicesIncluding(settings.sleepMinutes)
                // An older server can't keep Off. It stays where it is already what they have.
                .filter { it != null || settings.canTurnSleepOff || settings.sleepMinutes == null }
        val start = remember { FocusRequester() }
        LaunchedEffect(Unit) { start.requestFocus() }
        for (minutes in choices) {
            val isChosen = minutes == settings.sleepMinutes
            TvListRow(
                text = minutes?.let { spokenDuration(it.minutes) } ?: stringResource(Res.string.tv_off),
                onClick = {
                    actions.sleep(minutes)
                    onClose()
                },
                isChosen = isChosen,
                modifier = if (isChosen) Modifier.focusRequester(start) else Modifier,
            )
        }
    }
}

/**
 * Signing out takes a library off this television, so the gentler way has the focus. It stays while what is waiting is
 * sent, and [UnsentChangesPanel] takes over when that isn't enough.
 */
@Composable
private fun SignOutPanel(
    isOpen: Boolean,
    name: String,
    actions: TvSettingsActions,
    onClose: () -> Unit,
) {
    val step by actions.signingOut.step.collectAsStateWithLifecycle()
    val isBusy = step == SignOutStep.Working
    val close = { if (!isBusy) onClose() }
    UnsentChangesPanel(
        isOpen = isOpen && step.isQuestion,
        signingOut = actions.signingOut,
        step = step,
        onClose = onClose,
    )
    TvPanel(
        isOpen = isOpen && !step.isQuestion,
        title =
            if (name.isBlank()) {
                stringResource(Res.string.tv_sign_out_of)
            } else {
                stringResource(Res.string.profiles_sign_out_title, name)
            },
        onClose = close,
    ) {
        val gentler = remember { FocusRequester() }
        LaunchedEffect(Unit) { gentler.requestFocus() }
        val isShared = actions.switchProfile != null
        Text(
            text =
                stringResource(
                    if (isShared) Res.string.tv_sign_out_text_shared else Res.string.tv_sign_out_text,
                ),
            style = TvText.body,
            modifier = Modifier.padding(start = 10.dp, bottom = 6.dp),
        )
        if (actions.switchProfile != null) {
            PadKey(
                text = stringResource(Res.string.profiles_sign_out_switch),
                onClick = {
                    onClose()
                    actions.switchProfile()
                },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().focusRequester(gentler),
            )
        }
        SignOutKey(Res.string.common_sign_out, isBusy, onClick = actions.signingOut::start)
        PadKey(
            text = stringResource(Res.string.common_cancel),
            onClick = close,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().then(if (isShared) Modifier else Modifier.focusRequester(gentler)),
        )
    }
}

/** Whether to lose what the server hasn't got. The answer that changes nothing has the focus, and Back gives it too. */
@Composable
private fun UnsentChangesPanel(
    isOpen: Boolean,
    signingOut: SignOut,
    step: SignOutStep,
    onClose: () -> Unit,
) {
    val isBusy = step.isBusy
    val cancel = {
        if (!isBusy) {
            onClose()
            signingOut.cancel()
        }
    }
    TvPanel(isOpen = isOpen, title = stringResource(Res.string.common_sign_out_unsent_title), onClose = cancel) {
        val safe = remember { FocusRequester() }
        LaunchedEffect(Unit) { safe.requestFocus() }
        Text(
            text = stringResource(Res.string.common_sign_out_unsent_text),
            style = TvText.body,
            modifier = Modifier.padding(start = 10.dp, bottom = 6.dp),
        )
        PadKey(
            text = stringResource(Res.string.common_cancel),
            onClick = cancel,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().focusRequester(safe),
        )
        SignOutKey(Res.string.common_sign_out_unsent_confirm, isBusy, onClick = signingOut::goAhead)
    }
}

/** Signs out. It says aloud that it is at work: the focus stays on it, so nothing else would. */
@Composable
private fun SignOutKey(
    text: StringResource,
    isBusy: Boolean,
    onClick: () -> Unit,
) = PadKey(
    text = stringResource(if (isBusy) Res.string.profiles_checking else text),
    onClick = onClick,
    enabled = !isBusy,
    modifier = Modifier.fillMaxWidth().semantics { if (isBusy) liveRegion = LiveRegionMode.Polite },
)
