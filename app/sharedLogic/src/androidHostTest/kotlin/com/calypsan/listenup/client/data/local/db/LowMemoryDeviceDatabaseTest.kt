package com.calypsan.listenup.client.data.local.db

import android.app.ActivityManager
import android.content.Context
import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Android says which devices are short of memory. There Room keeps no write-ahead log, without which nobody can read
 * during a write, and so has one connection for everything.
 */
@RunWith(RobolectricTestRunner::class)
class LowMemoryDeviceDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db by lazy {
        Room
            .databaseBuilder<ListenUpDatabase>(context, context.getDatabasePath("listenup.db").absolutePath)
            .buildConfigured(BundledSQLiteDriver())
    }

    @Before
    fun isShortOfMemory() {
        shadowOf(context.getSystemService(ActivityManager::class.java)).setIsLowRamDevice(true)
        // The Android build of the driver has SQLite for devices only; the build unpacks the one for this machine.
        val library = File(checkNotNull(System.getProperty("listenup.hostSqlite")) { "Run through Gradle" }).listFiles().orEmpty().single()
        System.setProperty("androidx.sqlite.driver.bundled.path", library.parent)
        System.setProperty("androidx.sqlite.driver.bundled.name", library.name)
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun `it reads and writes on one connection, without a write-ahead log`() =
        runBlocking<Unit>(Dispatchers.IO) {
            val journal = CompletableDeferred<String>()
            val reading =
                launch {
                    db.useReaderConnection { reader ->
                        journal.complete(
                            reader.usePrepared("PRAGMA journal_mode") { mode ->
                                mode.step()
                                mode.getText(0)
                            },
                        )
                        awaitCancellation()
                    }
                }
            journal.await() shouldBe "truncate"
            endsWithin(300.milliseconds) { db.useWriterConnection { } } shouldBe false
            reading.cancel()
        }

    @Test
    fun `many who read and write at once are all served`() =
        runBlocking<Unit>(Dispatchers.IO) {
            val all =
                List(12) { number ->
                    async {
                        repeat(50) { round ->
                            RoomTransactionRunner(db).atomically {
                                db.seriesDao().upsert(series("$number-$round"))
                            }
                            db.seriesDao().getById("$number-$round").shouldNotBeNull()
                        }
                    }
                }
            endsWithin(60.seconds) { val _ = all.awaitAll() } shouldBe true
        }

    @Test
    fun `it is idle at once when nobody uses it, and then closes`() =
        runBlocking<Unit>(Dispatchers.IO) {
            db.seriesDao().upsert(series("1"))

            endsWithin(3.seconds) { db.awaitIdle() } shouldBe true
            db.close()
        }

    private fun series(id: String) =
        SeriesEntity(SeriesId(id), "A series", description = null, createdAt = Timestamp(1), updatedAt = Timestamp(1))
}
