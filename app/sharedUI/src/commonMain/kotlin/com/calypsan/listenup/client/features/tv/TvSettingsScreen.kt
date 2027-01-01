package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.presentation.auth.SignOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.playback.PlaybackPresets
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_settings
import listenup.composeapp.generated.resources.history_spoken_seconds
import listenup.composeapp.generated.resources.settings_app_version
import listenup.composeapp.generated.resources.settings_open_source_licenses
import listenup.composeapp.generated.resources.settings_server_version
import listenup.composeapp.generated.resources.tv_off
import listenup.composeapp.generated.resources.tv_on
import listenup.composeapp.generated.resources.tv_rewind_on_resume
import listenup.composeapp.generated.resources.tv_server_label
import listenup.composeapp.generated.resources.tv_settings_elsewhere
import listenup.composeapp.generated.resources.tv_settings_listening
import listenup.composeapp.generated.resources.tv_sign_out_of
import listenup.composeapp.generated.resources.tv_skip_back
import listenup.composeapp.generated.resources.settings_skip_forward
import listenup.composeapp.generated.resources.tv_this_tv
import listenup.composeapp.generated.resources.tv_usual_sleep_timer
import listenup.composeapp.generated.resources.tv_usual_speed
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** How somebody listens, and what this television is connected to. */
internal data class TvSettings(
    val skipBackSec: Int,
    val skipForwardSec: Int,
    val speed: Float,
    /** Null for no timer. */
    val sleepMinutes: Int?,
    /** Whether the server can keep that they want none. */
    val canTurnSleepOff: Boolean,
    val rewindsOnResume: Boolean,
    val serverName: String?,
    val serverVersion: String?,
    val appVersion: String,
)

/** Everything the settings can ask for. */
internal data class TvSettingsActions(
    val skipBack: (seconds: Int) -> Unit,
    val skipForward: (seconds: Int) -> Unit,
    val speed: (Float) -> Unit,
    val sleep: (minutes: Int?) -> Unit,
    val rewindOnResume: (Boolean) -> Unit,
    val openLicenses: () -> Unit,
    val signingOut: SignOut,
    /** Null where nobody else shares this television. */
    val switchProfile: (() -> Unit)?,
)

/** What is being chosen, in the panel at the right. */
internal enum class TvSettingsPanel { SkipBack, SkipForward, Speed, Sleep, SignOut }

private const val LISTENING = "listening"
private const val THIS_TV = "tv"
private const val REWIND = "rewind"
private const val LICENSES = "licenses"
private val Listening =
    [
        TvSettingsPanel.SkipBack.name,
        TvSettingsPanel.SkipForward.name,
        TvSettingsPanel.Speed.name,
        TvSettingsPanel.Sleep.name,
        REWIND,
    ]
private val ThisTv = [LICENSES, TvSettingsPanel.SignOut.name]

/**
 * The few settings that matter to whoever listens in front of a television, on one page. Everything else is set on a
 * phone or in a browser.
 *
 * @param name Whose settings they are.
 */
@Composable
internal fun TvSettingsScreen(
    settings: TvSettings,
    name: String,
    picture: (@Composable () -> Unit)?,
    actions: TvSettingsActions,
    frame: TvPageFrame,
) {
    val places = rememberTvPlaces()
    var panel by remember { mutableStateOf<TvSettingsPanel?>(null) }
    TvPage(
        places = places,
        rows = mapOf(LISTENING to Listening, THIS_TV to ThisTv),
        start = LISTENING,
        isCovered = frame.isCovered || panel != null,
        onBack = frame.leave,
    ) {
        Column(Modifier.fillMaxSize().padding(start = TvEdge, top = PageTop, end = TvEdge, bottom = 27.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.common_settings),
                    style = TvText.title,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                picture?.invoke()
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(70.dp),
                modifier = Modifier.weight(1f).padding(top = if (isLargeText()) 18.dp else 36.dp),
            ) {
                ListeningRows(settings = settings, places = places, open = { panel = it }, actions = actions)
                ThisTvRows(settings = settings, places = places, open = { panel = it }, actions = actions)
            }
            Text(stringResource(Res.string.tv_settings_elsewhere), style = TvText.body, color = quietColor())
        }
    }
    TvSettingsPanels(panel = panel, settings = settings, name = name, actions = actions, onClose = { panel = null })
}

@Composable
private fun ListeningRows(
    settings: TvSettings,
    places: TvPlaces,
    open: (TvSettingsPanel) -> Unit,
    actions: TvSettingsActions,
) {
    Column(Modifier.width(393.dp)) {
        TvHeading(stringResource(Res.string.tv_settings_listening))
        Column(Modifier.outdent().padding(top = 6.dp).tvRow(places, LISTENING)) {
            SettingRow(
                text = stringResource(Res.string.tv_skip_back),
                value = skipLength(settings.skipBackSec),
                onClick = { open(TvSettingsPanel.SkipBack) },
                modifier = Modifier.listening(places, TvSettingsPanel.SkipBack.name),
            )
            SettingRow(
                text = stringResource(Res.string.settings_skip_forward),
                value = skipLength(settings.skipForwardSec),
                onClick = { open(TvSettingsPanel.SkipForward) },
                modifier = Modifier.listening(places, TvSettingsPanel.SkipForward.name),
            )
            SettingRow(
                text = stringResource(Res.string.tv_usual_speed),
                value = PlaybackPresets.speedLabel(settings.speed),
                onClick = { open(TvSettingsPanel.Speed) },
                modifier = Modifier.listening(places, TvSettingsPanel.Speed.name),
            )
            SettingRow(
                text = stringResource(Res.string.tv_usual_sleep_timer),
                value = settings.sleepMinutes?.let { spokenDuration(it.minutes) } ?: stringResource(Res.string.tv_off),
                onClick = { open(TvSettingsPanel.Sleep) },
                modifier = Modifier.listening(places, TvSettingsPanel.Sleep.name),
            )
            SettingRow(
                text = stringResource(Res.string.tv_rewind_on_resume),
                value = stringResource(if (settings.rewindsOnResume) Res.string.tv_on else Res.string.tv_off),
                onClick = { actions.rewindOnResume(!settings.rewindsOnResume) },
                modifier = Modifier.listening(places, REWIND),
            )
        }
    }
}

private fun Modifier.listening(
    places: TvPlaces,
    item: String,
) = tvItem(
    places = places,
    row = LISTENING,
    item = item,
    isPlace = item == places.itemOf(LISTENING, Listening),
    ends = RowEnds(isFirst = true, isLast = false),
)

@Composable
private fun ThisTvRows(
    settings: TvSettings,
    places: TvPlaces,
    open: (TvSettingsPanel) -> Unit,
    actions: TvSettingsActions,
) {
    Column(Modifier.width(380.dp)) {
        TvHeading(stringResource(Res.string.tv_this_tv))
        Column(
            verticalArrangement = Arrangement.spacedBy(if (isLargeText()) 2.dp else 10.dp),
            modifier = Modifier.padding(top = 14.dp, bottom = 10.dp),
        ) {
            settings.serverName?.let { Fact(stringResource(Res.string.tv_server_label), it) }
            settings.serverVersion?.let { Fact(stringResource(Res.string.settings_server_version), it) }
            Fact(stringResource(Res.string.settings_app_version), settings.appVersion)
        }
        Column(Modifier.outdent().tvRow(places, THIS_TV)) {
            TvListRow(
                text = stringResource(Res.string.settings_open_source_licenses),
                resting = MaterialTheme.colorScheme.surface,
                onClick = actions.openLicenses,
                modifier = Modifier.thisTv(places, LICENSES),
            )
            TvListRow(
                text = stringResource(Res.string.tv_sign_out_of),
                resting = MaterialTheme.colorScheme.surface,
                onClick = { open(TvSettingsPanel.SignOut) },
                modifier = Modifier.thisTv(places, TvSettingsPanel.SignOut.name),
            )
        }
    }
}

private fun Modifier.thisTv(
    places: TvPlaces,
    item: String,
) = tvItem(
    places = places,
    row = THIS_TV,
    item = item,
    isPlace = item == places.itemOf(THIS_TV, ThisTv),
    ends = RowEnds(isFirst = false, isLast = true),
)

@Composable
private fun SettingRow(
    text: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    TvListRow(
        text = text,
        onClick = onClick,
        end = value,
        resting = MaterialTheme.colorScheme.surface,
        maxLines = 1,
        modifier = modifier,
    )
}

/** Something to know rather than to change. */
@Composable
private fun ColumnScope.Fact(
    name: String,
    value: String,
) {
    if (isLargeText()) {
        // Beside each other, so that the page still fits.
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(text = name, style = TvText.body, color = quietColor(), modifier = Modifier.weight(1f))
            Text(value, style = TvText.body, maxLines = 1)
        }
    } else {
        Column(Modifier.align(Alignment.Start).semantics(mergeDescendants = true) {}) {
            Text(name, style = TvText.body, color = quietColor())
            Text(value, style = TvText.body, maxLines = 1)
        }
    }
}

/** How far a skip goes, in full. */
@Composable
private fun skipLength(sec: Int): String =
    if (sec % SECONDS_PER_MINUTE == 0) {
        spokenDuration(sec.seconds)
    } else {
        stringResource(Res.string.history_spoken_seconds, sec)
    }

internal const val SECONDS_PER_MINUTE = 60
