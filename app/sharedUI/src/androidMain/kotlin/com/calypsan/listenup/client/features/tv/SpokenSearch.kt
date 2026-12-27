package com.calypsan.listenup.client.features.tv

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/** The loudness a recogniser reports for silence and for a clear voice, in decibels. */
private const val SILENCE_DB = -2f
private const val VOICE_DB = 10f

/** Whether anything on this device can turn speech into words. */
internal fun Context.canHear(): Boolean = SpeechRecognizer.isRecognitionAvailable(this)

/** The book that plays, which goes quiet while somebody speaks. */
internal interface QuietWhileSpeaking {
    /** Pauses it, if it plays. */
    fun begin()

    /** Plays it on, if [begin] paused it. */
    fun end()
}

/**
 * Listens with the device's own speech recogniser.
 *
 * @param askToListen Asks for the microphone, and answers through [onAnswer].
 * @param onWords What was said, as soon as it is known.
 */
@Stable
internal class SpokenSearch(
    private val context: Context,
    private val playing: QuietWhileSpeaking,
    private val askToListen: () -> Unit,
    private val onWords: (String) -> Unit,
) : TvVoice {
    override var state by mutableStateOf<TvVoiceState?>(null)
        private set
    override var level by mutableFloatStateOf(0f)
        private set

    private var recognizer: SpeechRecognizer? = null

    override fun listen() {
        val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
        if (permission == PackageManager.PERMISSION_GRANTED) start() else askToListen()
    }

    /** Whether whoever holds the remote allowed the microphone. */
    fun onAnswer(isAllowed: Boolean) {
        if (isAllowed) start() else state = TvVoiceState.NotAllowed
    }

    override fun finish() {
        recognizer?.stopListening()
    }

    override fun close() {
        stop()
        state = null
    }

    override fun openSettings() {
        val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
        try {
            context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            logger.warn(e) { "This device has no settings page for the app" }
        }
    }

    private fun start() {
        stop()
        playing.begin()
        level = 0f
        state = TvVoiceState.Listening
        recognizer =
            SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(Listener())
                startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(
                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH,
                        ).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
                )
            }
    }

    private fun stop() {
        val used = recognizer ?: return
        recognizer = null
        used.destroy()
        playing.end()
    }

    private inner class Listener : RecognitionListener {
        override fun onResults(results: Bundle?) {
            val words =
                results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
            stop()
            if (words.isEmpty()) {
                state = TvVoiceState.NotCaught
            } else {
                onWords(words)
                state = null
            }
        }

        override fun onError(error: Int) {
            logger.info { "Speech recognition ended with error $error" }
            stop()
            state =
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    TvVoiceState.NotAllowed
                } else {
                    TvVoiceState.NotCaught
                }
        }

        override fun onRmsChanged(rmsdB: Float) {
            level = ((rmsdB - SILENCE_DB) / (VOICE_DB - SILENCE_DB)).coerceIn(0f, 1f)
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) = Unit
    }
}

/** Search by voice, or null on a television where nothing can listen. */
@Composable
internal fun rememberSpokenSearch(
    playing: QuietWhileSpeaking,
    onWords: (String) -> Unit,
): TvVoice? {
    val context = LocalContext.current
    val canHear = remember(context) { context.canHear() }
    val latest by rememberUpdatedState(onWords)
    var answer by remember { mutableStateOf<(Boolean) -> Unit>({}) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { answer(it) }
    val voice =
        remember(context, playing) {
            SpokenSearch(
                context = context,
                playing = playing,
                askToListen = { permission.launch(Manifest.permission.RECORD_AUDIO) },
                onWords = { latest(it) },
            )
        }
    DisposableEffect(voice) {
        answer = voice::onAnswer
        onDispose { voice.close() }
    }
    // Nobody is heard from behind another app.
    LifecycleStartEffect(voice) {
        onStopOrDispose { if (voice.state == TvVoiceState.Listening) voice.close() }
    }
    return voice.takeIf { canHear }
}
