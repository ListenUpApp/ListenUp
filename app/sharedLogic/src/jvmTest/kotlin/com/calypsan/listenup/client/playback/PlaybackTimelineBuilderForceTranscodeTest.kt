package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.PreparePurpose
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AudioFile
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.core.BookId
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/** A build asked to force a transcode tells the server so; an ordinary build lets the device's codecs decide. */
class PlaybackTimelineBuilderForceTranscodeTest :
    FunSpec({
        val file =
            AudioFile(
                id = "af-0",
                index = 0,
                filename = "book.m4b",
                format = "m4b",
                codec = "aac",
                duration = 1_800_000L,
                size = 45_000_000L,
                codecProfile = "xhe",
            )

        fun recordingBuilder(asked: MutableList<Boolean>): PlaybackTimelineBuilder {
            val downloads: DownloadService = mock()
            everySuspend { downloads.getLocalPaths(any()) } returns emptyMap()
            val stub = testPlaybackPrepareRepository("af-0")
            val recording =
                object : PlaybackPrepareRepository by stub {
                    override suspend fun prepare(
                        bookId: BookId,
                        forceTranscode: Boolean,
                        purpose: PreparePurpose,
                    ) = stub.prepare(bookId, forceTranscode, purpose).also { asked += forceTranscode }
                }
            return PlaybackTimelineBuilder(downloadService = downloads, prepareRepository = recording)
        }

        test("a forced build asks the server to transcode") {
            runTest {
                val asked = mutableListOf<Boolean>()
                recordingBuilder(asked)
                    .build(BookId("book-1"), listOf(file), "https://example.test", forceTranscode = true)
                    .shouldBeSuccess()
                asked shouldBe listOf(true)
            }
        }

        test("an ordinary build leaves the decision to the device's declared codecs") {
            runTest {
                val asked = mutableListOf<Boolean>()
                recordingBuilder(asked).build(BookId("book-1"), listOf(file), "https://example.test").shouldBeSuccess()
                asked shouldBe listOf(false)
            }
        }
    })

private fun <T> AppResult<T>.shouldBeSuccess() {
    (this is AppResult.Success) shouldBe true
}
