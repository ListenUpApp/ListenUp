package com.calypsan.listenup.client.features.tv

import android.Manifest
import android.app.Application
import android.os.Bundle
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer

/** Listening with the device's recogniser: what it hears, what it can't, and the book that goes quiet meanwhile. */
@RunWith(RobolectricTestRunner::class)
class SpokenSearchTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val calls = mutableListOf<String>()
    private val playing =
        object : QuietWhileSpeaking {
            override fun begin() {
                calls += "quiet"
            }

            override fun end() {
                calls += "on"
            }
        }
    private val search =
        SpokenSearch(context, playing, askToListen = { calls += "ask" }, onWords = { calls += "words $it" })

    @Before
    fun allow() {
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun recognizer(): ShadowSpeechRecognizer {
        ShadowLooper.idleMainLooper()
        return shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    private fun heard(vararg words: String) =
        Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(*words))
        }

    @Test
    fun `the book goes quiet while it listens, and plays on once the words are there`() {
        search.listen()
        search.state shouldBe TvVoiceState.Listening
        calls shouldContainExactly ["quiet"]

        recognizer().triggerOnResults(heard("sherlock holmes", "sherlock homes"))

        search.state shouldBe null
        calls shouldContainExactly ["quiet", "on", "words sherlock holmes"]
    }

    @Test
    fun `silence is something it didn't catch`() {
        search.listen()
        recognizer().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        search.state shouldBe TvVoiceState.NotCaught
        calls shouldContainExactly ["quiet", "on"]
    }

    @Test
    fun `the microphone is asked for only when it is pressed, and refusing it says so`() {
        shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
        calls.shouldBeEmpty()
        search.listen()
        calls shouldContainExactly ["ask"]
        search.state shouldBe null

        search.onAnswer(isAllowed = false)
        search.state shouldBe TvVoiceState.NotAllowed
    }

    @Test
    fun `allowing it starts to listen at once`() {
        search.onAnswer(isAllowed = true)
        search.state shouldBe TvVoiceState.Listening
    }

    @Test
    fun `closing it lets the book play on`() {
        search.listen()
        search.close()
        search.state shouldBe null
        calls shouldContainExactly ["quiet", "on"]
    }
}
