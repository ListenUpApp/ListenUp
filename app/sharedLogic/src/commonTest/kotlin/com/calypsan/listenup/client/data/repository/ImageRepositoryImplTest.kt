package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.remote.ImageUploadResponse
import com.calypsan.listenup.client.data.remote.ImageApiContract
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.ImageDownloaderContract
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Tests for [ImageRepositoryImpl].
 *
 * Covers the fire-and-forget [com.calypsan.listenup.client.domain.repository.ImageRepository.ensureBookCoverCached]
 * trigger that backs lazy offline cover persistence: it must launch a durable cover download on the
 * app scope so a streamed cover survives offline (independent of Coil/Nuke's evictable caches).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImageRepositoryImplTest :
    FunSpec({
        test("ensureBookCoverCached launches a durable cover download on the app scope") {
            runTest {
                val imageDownloader: ImageDownloaderContract = mock()
                everySuspend { imageDownloader.downloadCover(any()) } returns AppResult.Success(true)
                val repo =
                    ImageRepositoryImpl(
                        imageDownloader = imageDownloader,
                        imageStorage = mock(),
                        imageApi = mock(),
                        appScope = this,
                        serverSupport = FakeServerSupport(),
                    )

                repo.ensureBookCoverCached(BookId("book-1"))
                advanceUntilIdle()

                verifySuspend { imageDownloader.downloadCover(BookId("book-1")) }
            }
        }

        test("ensureContributorImageCached launches a durable contributor-image download on the app scope") {
            runTest {
                val imageDownloader: ImageDownloaderContract = mock()
                everySuspend { imageDownloader.downloadContributorImage(any()) } returns AppResult.Success(true)
                val repo =
                    ImageRepositoryImpl(
                        imageDownloader = imageDownloader,
                        imageStorage = mock(),
                        imageApi = mock(),
                        appScope = this,
                        serverSupport = FakeServerSupport(),
                    )

                repo.ensureContributorImageCached("contrib-1")
                advanceUntilIdle()

                verifySuspend { imageDownloader.downloadContributorImage("contrib-1") }
            }
        }

        test("ensureUserAvatarCached launches a durable avatar download on the app scope") {
            runTest {
                val imageDownloader: ImageDownloaderContract = mock()
                everySuspend { imageDownloader.downloadUserAvatar(any(), any()) } returns AppResult.Success(true)
                val repo =
                    ImageRepositoryImpl(
                        imageDownloader = imageDownloader,
                        imageStorage = mock(),
                        imageApi = mock(),
                        appScope = this,
                        serverSupport = FakeServerSupport(),
                    )

                repo.ensureUserAvatarCached("user-1")
                advanceUntilIdle()

                verifySuspend { imageDownloader.downloadUserAvatar("user-1", forceRefresh = false) }
            }
        }

        // ---- ensureSeriesCoverCached: one fetch per series at a time ----

        // Held fetches: advance with runCurrent(), as advanceUntilIdle() goes past the limit that ends them.
        class SeriesCoverRig(
            scope: CoroutineScope,
        ) {
            val started = mutableListOf<String>()
            val gates = mutableListOf<CompletableDeferred<Unit>>()
            val repo: ImageRepositoryImpl

            init {
                val imageDownloader: ImageDownloaderContract = mock()
                everySuspend { imageDownloader.downloadSeriesCover(any()) } calls { args ->
                    started += args.arg<String>(0)
                    val gate = CompletableDeferred<Unit>()
                    gates += gate
                    gate.await()
                    AppResult.Success(true)
                }
                repo =
                    ImageRepositoryImpl(
                        imageDownloader = imageDownloader,
                        imageStorage = mock(),
                        imageApi = mock(),
                        appScope = scope,
                        serverSupport = FakeServerSupport(),
                    )
            }
        }

        test("ensureSeriesCoverCached launches exactly one series cover download") {
            runTest {
                val rig = SeriesCoverRig(this)

                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()

                rig.started shouldBe ["series-1"]
                rig.gates.single().complete(Unit)
                runCurrent()
            }
        }

        test("a second ensureSeriesCoverCached for the same series while one is in flight launches nothing") {
            runTest {
                val rig = SeriesCoverRig(this)

                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()
                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()

                rig.started shouldBe ["series-1"]
                rig.gates.forEach { it.complete(Unit) }
                runCurrent()
            }
        }

        test("ensureSeriesCoverCached launches again once the first fetch has completed") {
            runTest {
                val rig = SeriesCoverRig(this)

                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()
                rig.gates.single().complete(Unit)
                runCurrent()
                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()

                rig.started shouldBe ["series-1", "series-1"]
                rig.gates.last().complete(Unit)
                runCurrent()
            }
        }

        test("ensureSeriesCoverCached launches again after the first fetch failed") {
            runTest {
                val rig = SeriesCoverRig(this)

                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()
                rig.gates.single().completeExceptionally(IllegalStateException("network down"))
                runCurrent()
                rig.repo.ensureSeriesCoverCached("series-1")
                runCurrent()

                rig.started shouldBe ["series-1", "series-1"]
                rig.gates.last().complete(Unit)
                runCurrent()
            }
        }

        test("ensureSeriesCoverCached for two different series launches both") {
            runTest {
                val rig = SeriesCoverRig(this)

                rig.repo.ensureSeriesCoverCached("series-1")
                rig.repo.ensureSeriesCoverCached("series-2")
                runCurrent()

                rig.started.sorted() shouldBe ["series-1", "series-2"]
                rig.gates.forEach { it.complete(Unit) }
                runCurrent()
            }
        }

        // ---- However many are asked for ----

        test("going fast through a library without images holds a few in memory at a time, and all arrive") {
            runTest {
                var held = 0
                var mostHeld = 0
                val arrived = mutableListOf<String>()

                suspend fun fetch(id: String): AppResult<Boolean> {
                    held++
                    mostHeld = maxOf(mostHeld, held)
                    delay(1.seconds)
                    held--
                    arrived += id
                    return AppResult.Success(true)
                }
                val imageDownloader: ImageDownloaderContract = mock()
                everySuspend { imageDownloader.downloadCover(any()) } calls { args -> fetch(args.arg<BookId>(0).value) }
                everySuspend { imageDownloader.downloadContributorImage(any()) } calls { args -> fetch(args.arg(0)) }
                everySuspend { imageDownloader.downloadSeriesCover(any()) } calls { args -> fetch(args.arg(0)) }
                everySuspend { imageDownloader.downloadUserAvatar(any(), any()) } calls { args -> fetch(args.arg(0)) }
                val repo =
                    ImageRepositoryImpl(
                        imageDownloader = imageDownloader,
                        imageStorage = mock(),
                        imageApi = mock(),
                        appScope = this,
                        serverSupport = FakeServerSupport(),
                    )

                repeat(1_500) { repo.ensureBookCoverCached(BookId("book-$it")) }
                repeat(50) { number ->
                    repo.ensureContributorImageCached("person-$number")
                    repo.ensureSeriesCoverCached("series-$number")
                    repo.ensureUserAvatarCached("user-$number")
                }
                advanceUntilIdle()

                mostHeld shouldBe 3
                arrived.distinct().size shouldBe 1_650
                arrived.size shouldBe 1_650
            }
        }

        test("what was asked for last comes first, and asking again moves it to the front") {
            runTest {
                val rig = SeriesCoverRig(this)
                ["a", "b", "c"].forEach(rig.repo::ensureSeriesCoverCached)
                runCurrent()
                ["passed", "wanted again", "on the screen", "wanted again"].forEach(rig.repo::ensureSeriesCoverCached)

                repeat(6) { place ->
                    rig.gates[place].complete(Unit)
                    runCurrent()
                }

                rig.started.drop(3) shouldBe ["wanted again", "on the screen", "passed"]
            }
        }

        test("a fetch whose connection was closed under it leaves the others their turn") {
            runTest {
                val arrived = mutableListOf<String>()
                val repo =
                    repositoryFetchingCovers(this) { id ->
                        if (id.startsWith("cut-off")) throw CancellationException("Parent job is Completed")
                        arrived += id
                        AppResult.Success(true)
                    }

                repeat(10) { repo.ensureBookCoverCached(BookId("waiting-$it")) }
                repeat(5) { repo.ensureBookCoverCached(BookId("cut-off-$it")) }
                advanceUntilIdle()

                arrived.size shouldBe 10
            }
        }

        test("when the app's scope ends, what waits is no longer fetched") {
            runTest {
                val started = mutableListOf<String>()
                val appScope = CoroutineScope(coroutineContext + Job())
                val repo =
                    repositoryFetchingCovers(appScope) { id ->
                        started += id
                        delay(1.seconds)
                        AppResult.Success(true)
                    }

                repeat(10) { repo.ensureBookCoverCached(BookId("book-$it")) }
                runCurrent()
                appScope.cancel()
                advanceUntilIdle()

                started.size shouldBe 3
            }
        }

        test("fetches that never end give their places back after a while, and may be asked for again") {
            runTest {
                val started = mutableListOf<String>()
                var arrivedAt: Duration? = null
                val repo =
                    repositoryFetchingCovers(this) { id ->
                        started += id
                        if (id.startsWith("stuck")) awaitCancellation()
                        arrivedAt = testScheduler.currentTime.milliseconds
                        AppResult.Success(true)
                    }

                repeat(3) { repo.ensureBookCoverCached(BookId("stuck-$it")) }
                runCurrent()
                repo.ensureBookCoverCached(BookId("waiting"))
                advanceUntilIdle()
                arrivedAt shouldBe 65.seconds

                repo.ensureBookCoverCached(BookId("stuck-0"))
                advanceUntilIdle()
                started.count { it == "stuck-0" } shouldBe 2
            }
        }

        test("a cover that needs the whole minute a request may take still arrives") {
            runTest {
                val arrived = mutableListOf<String>()
                val repo =
                    repositoryFetchingCovers(this) { id ->
                        delay(60.seconds)
                        arrived += id
                        AppResult.Success(true)
                    }

                repo.ensureBookCoverCached(BookId("large"))
                advanceUntilIdle()

                arrived shouldBe ["large"]
            }
        }

        test("a contributor photo goes up with its frame only on a server that keeps one") {
            runTest {
                val frame = ImageFrame(0.5, 0.2, 1.5)
                [serverRunning("0.9.1") to null, serverRunning("0.9.9") to frame].forEach { [server, sent] ->
                    val imageApi: ImageApiContract = mock()
                    everySuspend { imageApi.uploadContributorImage(any(), any(), any(), any()) } returns
                        AppResult.Success(ImageUploadResponse("https://server/image"))
                    val repo =
                        ImageRepositoryImpl(
                            imageDownloader = mock(),
                            imageStorage = mock(),
                            imageApi = imageApi,
                            appScope = this,
                            serverSupport = FakeServerSupport(server),
                        )

                    repo.uploadContributorImage("c1", byteArrayOf(1), "c1.jpg", frame) shouldBe
                        AppResult.Success("https://server/image")

                    verifySuspend { imageApi.uploadContributorImage("c1", any(), "c1.jpg", sent) }
                }
            }
        }
    })

private fun repositoryFetchingCovers(
    appScope: CoroutineScope,
    fetch: suspend (String) -> AppResult<Boolean>,
): ImageRepositoryImpl {
    val imageDownloader: ImageDownloaderContract = mock()
    everySuspend { imageDownloader.downloadCover(any()) } calls { args -> fetch(args.arg<BookId>(0).value) }
    return ImageRepositoryImpl(
        imageDownloader = imageDownloader,
        imageStorage = mock(),
        imageApi = mock(),
        appScope = appScope,
        serverSupport = FakeServerSupport(),
    )
}
