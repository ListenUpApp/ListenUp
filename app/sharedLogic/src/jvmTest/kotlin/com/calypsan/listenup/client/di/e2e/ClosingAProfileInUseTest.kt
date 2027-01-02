package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.NoDownloadsService
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldNotBe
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
