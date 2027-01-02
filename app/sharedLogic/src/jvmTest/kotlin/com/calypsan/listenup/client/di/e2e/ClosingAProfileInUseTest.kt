package com.calypsan.listenup.client.di.e2e

import androidx.sqlite.SQLiteException
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.NoDownloadsService
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A profile closes while something of it is still busy: whoever comes next never waits for it without end. */
class ClosingAProfileInUseTest :
    FunSpec({
        val device = autoClose(ProfileDevice())
        val home = ProfileHome.Original

        /** Closes [profile] as the app does, from its one main thread. Null when that took more than ten seconds. */
        suspend fun closeFromMain(
            profile: KoinApplication,
            release: () -> Unit,
        ): Int? {
            val main = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
            val ticks = AtomicInteger()
            val ticking =
                main.launch {
                    while (true) {
                        val _ = ticks.incrementAndGet()
                        delay(10.milliseconds)
                    }
                }
            val closing = main.launch { device.close(profile) }
            val isClosed = withTimeoutOrNull(10.seconds) { closing.join() } != null
            val seen = ticks.get()
            release()
            closing.join()
            ticking.cancel()
            return seen.takeIf { isClosed }
        }

        test("a job that never ends holds it up for a few seconds and no longer") {
            val profile = device.open(home, UNREACHABLE)
            val never = Job()
            val _ =
                profile.koin.get<CoroutineScope>(named("appScope")).launch {
                    withContext(NonCancellable) { never.join() }
                }

            closeFromMain(profile, release = never::cancel) shouldNotBe null
        }

        test("downloads that never stop hold it up for a few seconds and no longer") {
            val never = Job()
            val stuck =
                object : DownloadService by NoDownloadsService() {
                    override suspend fun haltAll() = withContext(NonCancellable) { never.join() }
                }
            val profile = device.open(home, UNREACHABLE, module { single<DownloadService> { stuck } })

            closeFromMain(profile, release = never::cancel) shouldNotBe null
        }

        test("a screen's long write may end during the close, and that is no error") {
            val rows =
                List(20_000) {
                    SeriesEntity(SeriesId("s$it"), "n", description = null, createdAt = Timestamp(1), updatedAt = Timestamp(1))
                }
            val uncaught = CopyOnWriteArrayList<Throwable>()
            repeat(3) {
                val profile = device.open(home, UNREACHABLE)
                val db = profile.koin.get<ListenUpDatabase>()
                val _ = db.userDao().getCurrentUser()
                val screen =
                    CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> uncaught += e })
                val underWay = CompletableDeferred<Unit>()
                val writing =
                    screen.launch {
                        RoomTransactionRunner(db).atomically {
                            underWay.complete(Unit)
                            db.seriesDao().upsertAll(rows)
                        }
                    }
                underWay.await()
                screen.cancel()
                device.close(profile)
                withTimeoutOrNull(10.seconds) { writing.join() } shouldNotBe null
            }

            uncaught.shouldBeEmpty()
        }

        test("a finish that won't be saved doesn't keep the place of the book that plays from it") {
            val playing = BookId("persuasion")
            val never = Job()
            val engine = FakePlayerEngine().apply { loadedBookId.value = playing }
            // The graph stops what plays as it finds nobody signed in, which is no matter here.
            val playingOn =
                object : PlayerEngine by engine {
                    override fun stop() = Unit
                }
            val profile = device.open(home, UNREACHABLE, module { single<PlayerEngine> { playingOn } })
            val tracker = profile.koin.get<ProgressTracker>()
            tracker.onPlaybackStarted(playing, positionMs = 10_000, speed = 1f, durationMs = BOOK_MS)
            tracker.places.awaitWaiting()
            engine.positionMs.value = 17_000
            tracker.heldFinish.hold(BookId("emma")) { withContext(NonCancellable) { never.join() } }

            closeFromMain(profile, release = never::cancel) shouldNotBe null

            device.use(home, UNREACHABLE) {
                koin
                    .get<ListenUpDatabase>()
                    .playbackPositionDao()
                    .get(playing)
                    ?.positionMs shouldBe 17_000
            }
        }

        test("a database that wouldn't open is closed all the same") {
            ProfileDevice().use { broken ->
                File(broken.root, "listenup.db").writeText("This is no database. ".repeat(100))
                val profile = broken.open(home, UNREACHABLE)
                val db = profile.koin.get<ListenUpDatabase>()
                shouldThrow<SQLiteException> { db.userDao().getCurrentUser() }

                broken.close(profile)

                shouldThrow<IllegalStateException> { db.userDao().getCurrentUser() }.message shouldBe "Database is closed"
            }
        }

        test("a database is closed though the jobs to end can't be told") {
            val broken = module { single<CoroutineScope>(named("broken")) { error("no such scope") } }
            val profile = device.open(home, UNREACHABLE, broken)
            val db = profile.koin.get<ListenUpDatabase>()
            val _ = db.userDao().getCurrentUser()

            device.close(profile)

            shouldThrow<IllegalStateException> { db.userDao().getCurrentUser() }.message shouldBe "Database is closed"
        }

        test("somebody's transaction holds up neither the close for long nor the thread it was asked on") {
            val profile = device.open(home, UNREACHABLE)
            val db = profile.koin.get<ListenUpDatabase>()
            val held = CountDownLatch(1)
            val goOn = CountDownLatch(1)
            val screen = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
            val _ =
                screen.launch {
                    RoomTransactionRunner(db).atomically {
                        held.countDown()
                        goOn.await()
                    }
                }
            held.await()
            // A new reader has Room look at the tables it follows, which waits for the transaction.
            val _ = screen.launch { db.shelfDao().observeMyShelvesWithBookCount().collect {} }
            delay(300.milliseconds)

            val ticks = closeFromMain(profile, release = goOn::countDown)
            screen.cancel()

            ticks.shouldNotBeNull() shouldBeGreaterThan 50
        }
    })
