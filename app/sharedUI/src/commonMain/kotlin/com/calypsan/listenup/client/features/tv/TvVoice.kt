package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.tv_listening
import listenup.composeapp.generated.resources.tv_listening_text
import listenup.composeapp.generated.resources.tv_no_microphone
import listenup.composeapp.generated.resources.tv_no_microphone_text
import listenup.composeapp.generated.resources.tv_not_caught
import listenup.composeapp.generated.resources.tv_not_caught_text
import listenup.composeapp.generated.resources.tv_open_tv_settings
import listenup.composeapp.generated.resources.tv_stop_listening
import listenup.composeapp.generated.resources.tv_type_it
import org.jetbrains.compose.resources.stringResource

/** What the microphone is about, from the moment it is pressed until there are words to search for. */
internal enum class TvVoiceState { Listening, NotCaught, NotAllowed }

/** Searching by voice, on a television that can hear. */
@Stable
internal interface TvVoice {
    /** Null while nobody is speaking to it. */
    val state: TvVoiceState?

    /** How loud the voice is at this moment, from 0 to 1. */
    val level: Float

    /** Listens, once whoever holds the remote allows it. */
    fun listen()

    /** Ends listening and takes what was said so far. */
    fun finish()

    /** Forgets about it, whatever was said. */
    fun close()

    /** Opens the television's own page about this app, where the microphone can be allowed. */
    fun openSettings()
}

internal const val VOICE = "voice"
internal const val VOICE_FIRST = "first"
private const val VOICE_SECOND = "second"

/** The buttons under what [state] says. */
internal fun voiceKeys(state: TvVoiceState): List<String> =
    if (state == TvVoiceState.Listening) [VOICE_FIRST] else [VOICE_FIRST, VOICE_SECOND]

private val CircleSize = 110.dp
private val RingRoom = 18.dp

/** Instead of what was found, while the microphone is what they are busy with. */
@Composable
internal fun VoicePage(
    voice: TvVoice,
    state: TvVoiceState,
    places: TvPlaces,
    onType: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Microphone(state = state, level = { voice.level })
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.widthIn(max = 580.dp).semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(stringResource(state.title()), style = TvText.title, textAlign = TextAlign.Center)
            Text(
                text = stringResource(state.text()),
                style = TvText.body,
                color = quietColor(),
                textAlign = TextAlign.Center,
            )
        }
        VoiceButtons(voice = voice, state = state, places = places, onType = onType)
    }
}

private fun TvVoiceState.title() =
    when (this) {
        TvVoiceState.Listening -> Res.string.tv_listening
        TvVoiceState.NotCaught -> Res.string.tv_not_caught
        TvVoiceState.NotAllowed -> Res.string.tv_no_microphone
    }

private fun TvVoiceState.text() =
    when (this) {
        TvVoiceState.Listening -> Res.string.tv_listening_text
        TvVoiceState.NotCaught -> Res.string.tv_not_caught_text
        TvVoiceState.NotAllowed -> Res.string.tv_no_microphone_text
    }

@Composable
private fun VoiceButtons(
    voice: TvVoice,
    state: TvVoiceState,
    places: TvPlaces,
    onType: () -> Unit,
) {
    val keys = voiceKeys(state)
    val place = places.itemOf(VOICE, keys)

    fun Modifier.button(index: Int) =
        tvItem(
            places = places,
            row = VOICE,
            item = keys[index],
            isPlace = keys[index] == place,
            ends = RowEnds(index, keys.size),
        )

    // One button that changes its words, not one after another: taken away, it would take the focus with it.
    val [firstLabel, onFirst] =
        when (state) {
            TvVoiceState.Listening -> Res.string.tv_stop_listening to voice::finish
            TvVoiceState.NotCaught -> Res.string.common_try_again to voice::listen
            TvVoiceState.NotAllowed -> Res.string.tv_type_it to onType
        }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.tvRow(places, VOICE)) {
        RemoteButton(stringResource(firstLabel), onFirst, Modifier.button(0))
        when (state) {
            TvVoiceState.Listening -> {}

            TvVoiceState.NotCaught -> {
                RemoteButton(stringResource(Res.string.tv_type_it), onType, Modifier.button(1))
            }

            TvVoiceState.NotAllowed -> {
                RemoteButton(stringResource(Res.string.tv_open_tv_settings), voice::openSettings, Modifier.button(1))
            }
        }
    }
}

/** A microphone in a circle, with a ring around it that grows with the voice. */
@Composable
private fun Microphone(
    state: TvVoiceState,
    level: () -> Float,
) {
    val isListening = state == TvVoiceState.Listening
    val colors = MaterialTheme.colorScheme
    val circle = if (isListening) colors.primaryContainer else colors.surfaceContainerHigh
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(CircleSize + RingRoom * 2)) {
        if (isListening) {
            Canvas(Modifier.matchParentSize()) {
                val radius = CircleSize.toPx() / 2 + RingRoom.toPx() * level().coerceIn(0f, 1f)
                drawCircle(circle.copy(alpha = RING_ALPHA), radius = radius)
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(CircleSize).background(circle, CircleShape),
        ) {
            Icon(
                imageVector =
                    if (state == TvVoiceState.NotAllowed) ListenUpIcons.MicOffFilled else ListenUpIcons.MicFilled,
                contentDescription = null,
                tint = if (isListening) colors.onPrimaryContainer else colors.onSurface,
                modifier = Modifier.padding(4.dp).size(48.dp),
            )
        }
    }
}

private const val RING_ALPHA = 0.5f
