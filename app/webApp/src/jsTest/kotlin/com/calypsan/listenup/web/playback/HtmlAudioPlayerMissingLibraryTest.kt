package com.calypsan.listenup.web.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.playback.AudioSegment
import com.calypsan.listenup.client.playback.PlaybackState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag

private const val SEGMENT_MS = 1_021L

/** An element of a browser that says [answer] when asked whether it plays HLS itself. */
private fun elementAnswering(answer: String): HTMLAudioElement =
    (document.createElement("audio") as HTMLAudioElement).also { element ->
        element.asDynamic().canPlayType = { _: String -> answer }
    }

/** hls.js, downloaded, in a browser without the Media Source Extensions it needs. */
private fun libraryWithoutMediaSource(): HlsLibrary =
    HlsLibrary(js("({ isSupported: function() { return false; } })").unsafeCast<HlsClass>())

/** One real second of AAC as an HLS book, which needs hls.js in this browser. */
private fun hlsBook(): AudioSegment {
    val playlist =
        """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-PLAYLIST-TYPE:VOD
        #EXT-X-TARGETDURATION:2
        #EXTINF:1.021678,
        ${window.location.origin}/test/fixtures/hls/seg0.aac
        #EXT-X-ENDLIST
        """.trimIndent()
    val url = URL.createObjectURL(Blob(arrayOf(playlist), BlobPropertyBag(type = "application/vnd.apple.mpegurl")))
    return AudioSegment(url = url, hlsUrl = url, localPath = null, durationMs = SEGMENT_MS, offsetMs = 0)
}

private suspend fun HtmlAudioPlayer.awaitFailure(): AppError =
    withTimeout(AWAIT_TIMEOUT_MS) { state.first { it is PlaybackState.Error } }
        .let { (it as PlaybackState.Error).error }

/**
 * A book that needs hls.js when hls.js could not be downloaded: a dropped connection, or a tab left open across a
 * server upgrade, asking for a file the new server does not have. The browser may play it perfectly well next time.
 */
class HtmlAudioPlayerMissingLibraryTest :
    FunSpec({
        test("a failed download is a connection failure, and the next load asks for it again and plays") {
            val downloads = ArrayDeque<HlsLibrary?>([null, loadHlsLibrary()])
            val player = HtmlAudioPlayer(element = elementAnswering(""), fetchHlsLibrary = { downloads.removeFirst() })
            val book = hlsBook()

            player.load([book])
            player.awaitFailure().shouldBeInstanceOf<PlaybackError.ConnectionLost>().isRetryable shouldBe true

            player.load([book])
            player.play()
            player.awaitState(PlaybackState.Playing)

            player.releasePlayer()
        }

        test("a failed download is a connection failure in a browser that only claims to play HLS") {
            // Chromium answered "maybe" for years before it could: it took the playlist, then rejected it as a format it
            // did not know. This one can, so a playlist it cannot read stands in.
            val player = HtmlAudioPlayer(element = elementAnswering("maybe"), fetchHlsLibrary = { null })
            val unreadable = URL.createObjectURL(Blob(arrayOf("not a playlist"), BlobPropertyBag(type = "text/plain")))

            player.load([hlsBook().copy(hlsUrl = unreadable)])

            player.awaitFailure().shouldBeInstanceOf<PlaybackError.ConnectionLost>()
            player.releasePlayer()
        }

        test("a failed download does not matter to a browser that plays HLS itself") {
            // Audio this element can take on `src` stands in for a playlist Safari can.
            val sound = silentSegment(SEGMENT_MS)
            val player = HtmlAudioPlayer(element = elementAnswering("maybe"), fetchHlsLibrary = { null })

            player.load([sound.copy(hlsUrl = sound.url)])
            player.play()

            player.awaitState(PlaybackState.Playing)
            player.usesHlsJs shouldBe false
            player.releasePlayer()
        }

        test("a browser with neither Media Source nor its own HLS cannot play the book, and is told so") {
            val player = HtmlAudioPlayer(element = elementAnswering(""), fetchHlsLibrary = { libraryWithoutMediaSource() })

            player.load([hlsBook()])

            player.awaitFailure().shouldBeInstanceOf<PlaybackError.UnsupportedFormat>()
        }
    })
