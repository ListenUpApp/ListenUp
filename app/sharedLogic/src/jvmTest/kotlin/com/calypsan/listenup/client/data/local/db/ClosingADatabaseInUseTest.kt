package com.calypsan.listenup.client.data.local.db

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Closing a database while somebody uses it, through the one place every database is built. The bundled driver frees
 * its memory under a call on another thread, which ends the process and so can't fail a test: [WatchedDriver] stands
 * between Room and that driver, and says what was freed during a call instead of freeing it.
 */
class ClosingADatabaseInUseTest :
    FunSpec({
        test("closing waits for the call under way, and frees nothing it is using") {
            coroutineScope {
                val driver = WatchedDriver()
                val db = driver.openDatabase()
                driver.holdsNextStep = true
                val reading = async(Dispatchers.IO) { refusalOf { db.seriesDao().getById("series-1") } }
                driver.stepping.await()

                val closing = thread { db.close() }
                val isHeldUp =
                    try {
                        eventually(10.seconds) { closing.isHeldUpOrDone() shouldBe true }
                        closing.isAlive
                    } finally {
                        driver.stepGoesOn.countDown()
                    }
                closing.join()

                driver.freedInUse.shouldBeEmpty()
                isHeldUp shouldBe true
                // It ends either way: with what it read, or with the news that the database is closed.
                val _ = reading.await()
            }
        }

        test("whoever waits for the connection hears that it is closed") {
            coroutineScope {
                // Unconfined, so that each read is in line for the connection before the next line runs here. One that
                // only began once the database was closed never waits, and Room turns it away with another exception.
                val db = WatchedDriver().openDatabase(queryContext = Dispatchers.Unconfined)
                val hasConnection = CompletableDeferred<Unit>()
                val closed = CompletableDeferred<Unit>()
                val holding =
                    async(Dispatchers.IO) {
                        refusalOf {
                            RoomTransactionRunner(db).atomically {
                                hasConnection.complete(Unit)
                                closed.await()
                            }
                        }
                    }
                hasConnection.await()
                val waiting = List(3) { async(Dispatchers.Unconfined) { refusalOf { db.seriesDao().getById("series-1") } } }

                db.close()
                closed.complete(Unit)

                // Not withTimeout: Room takes anybody's timeout for its own, and tries for the connection again at once.
                eventually(10.seconds) { waiting.all { it.isCompleted } shouldBe true }
                (waiting + holding).awaitAll().forEach { it.shouldNotBeNull() }
            }
        }

        test("a transaction the close came into is rolled back, and the file can be written again") {
            val file = File(tempdir(), "library.db")
            val db = database(file)
            val hasWritten = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            coroutineScope {
                val writing =
                    async(Dispatchers.IO) {
                        refusalOf {
                            RoomTransactionRunner(db).atomically {
                                db.seriesDao().upsert(series)
                                hasWritten.complete(Unit)
                                closed.await()
                            }
                        }
                    }
                hasWritten.await()
                db.close()
                closed.complete(Unit)
                writing.await().shouldNotBeNull()
            }

            val again = database(file)
            again.seriesDao().getById("series-1") shouldBe null
            again.seriesDao().upsert(series)
            again.close()
        }

        test("a write the close came into ends quietly for a screen that is gone, and with an error for one that isn't") {
            val rows = List(50_000) { series.copy(id = SeriesId("series-$it")) }

            suspend fun uncaughtWhenClosed(isScreenGone: Boolean): List<Throwable> {
                val driver = WatchedDriver()
                val db = driver.openDatabase()
                val uncaught = CopyOnWriteArrayList<Throwable>()
                val screen = CoroutineScope(Job() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> uncaught += e })
                driver.holdsNextStep = true
                val writing = screen.launch { db.seriesDao().upsertAll(rows) }
                driver.stepping.await()
                if (isScreenGone) screen.cancel()
                val closing = thread { db.close() }
                try {
                    eventually(10.seconds) { closing.isHeldUpOrDone() shouldBe true }
                } finally {
                    driver.stepGoesOn.countDown()
                }
                closing.join()
                writing.join()
                return uncaught
            }

            uncaughtWhenClosed(isScreenGone = true).shouldBeEmpty()
            uncaughtWhenClosed(isScreenGone = false).single().shouldBeInstanceOf<SQLiteException>()
        }

        test("a cancelled caller hears of a close as a cancellation, and of any other error as it is") {
            val connection = BundledSQLiteDriver().guardedWhileClosing().open(":memory:")
            val whileOpen = CompletableDeferred<Throwable?>()
            val onceItsStatementsAre = CompletableDeferred<Throwable?>()
            val onceClosed = CompletableDeferred<Throwable?>()
            val whileCommitting = CompletableDeferred<Throwable?>()
            val _ =
                CoroutineScope(Job() + Dispatchers.IO + callerContext).launch {
                    cancel()
                    whileOpen.complete(runCatching { connection.prepare("SELECT 1 FROM nowhere") }.exceptionOrNull())
                    // Room closes the statements it keeps before it closes their connection.
                    val statement = connection.prepare("SELECT 1")
                    statement.close()
                    onceItsStatementsAre.complete(runCatching { statement.step() }.exceptionOrNull())
                    connection.close()
                    onceClosed.complete(runCatching { connection.prepare("SELECT 1") }.exceptionOrNull())
                    // Room begins and ends a transaction this way.
                    withContext(NonCancellable) {
                        whileCommitting.complete(runCatching { connection.prepare("COMMIT") }.exceptionOrNull())
                    }
                }

            whileOpen.await().shouldBeInstanceOf<SQLiteException>()
            onceItsStatementsAre.await().shouldBeInstanceOf<CancellationException>()
            onceClosed.await().shouldBeInstanceOf<CancellationException>()
            whileCommitting.await().shouldBeInstanceOf<CancellationException>()
        }

        test("nobody has the database once it is idle, not even between two statements") {
            val file = File(tempdir(), "library.db")
            val db = database(file)
            val hasWritten = CompletableDeferred<Unit>()
            val goesOn = CompletableDeferred<Unit>()
            coroutineScope {
                val writing =
                    launch(Dispatchers.IO) {
                        RoomTransactionRunner(db).atomically {
                            db.seriesDao().upsert(series)
                            hasWritten.complete(Unit)
                            goesOn.await()
                            db.seriesDao().upsert(series.copy(id = SeriesId("series-2")))
                        }
                    }
                hasWritten.await()
                val idle = async(Dispatchers.IO) { db.awaitIdle() }
                delay(200.milliseconds)
                idle.isCompleted shouldBe false

                goesOn.complete(Unit)
                idle.await()
                db.close()
                writing.join()
            }

            val again = database(file)
            again.seriesDao().getById("series-2").shouldNotBeNull()
            again.close()
        }

        test("it isn't idle while one of them still reads, whichever that is") {
            repeat(ROOMS_READERS) { last ->
                val db = database(File(tempdir(), "library.db"))
                coroutineScope {
                    val readers = List(ROOMS_READERS) { db.startReading(this) }
                    val idle = launch(Dispatchers.IO) { db.awaitIdle() }

                    readers.forEachIndexed { number, reader -> if (number != last) reader.cancelAndJoin() }
                    delay(50.milliseconds)
                    idle.isCompleted shouldBe false

                    readers[last].cancelAndJoin()
                    withTimeoutOrNull(3.seconds) { idle.join() }.shouldNotBeNull()
                }
                db.close()
            }
        }

        test("the connections it waits for are all that Room reads on") {
            val db = database(File(tempdir(), "library.db"))
            coroutineScope {
                val readers = List(ROOMS_READERS) { db.startReading(this) }

                endsWithin(300.milliseconds) { db.useReaderConnection { } } shouldBe false

                readers.forEach { it.cancelAndJoin() }
            }
            db.close()
        }

        test("with one connection for everything, it is idle once that one is free") {
            val db =
                Room
                    .databaseBuilder<ListenUpDatabase>(name = File(tempdir(), "library.db").path)
                    .setSingleConnectionPool()
                    .buildConfigured(BundledSQLiteDriver())
            coroutineScope {
                val reader = db.startReading(this)
                endsWithin(300.milliseconds) { db.useWriterConnection { } } shouldBe false
                val idle = launch(Dispatchers.IO) { db.awaitIdle() }
                delay(50.milliseconds)
                idle.isCompleted shouldBe false

                reader.cancelAndJoin()
                withTimeoutOrNull(3.seconds) { idle.join() }.shouldNotBeNull()
            }
            db.close()
        }

        test("those who go on reading and writing keep it from being idle no longer than their turn") {
            val db = database(File(tempdir(), "library.db"))
            coroutineScope {
                val busy =
                    List(12) { number ->
                        launch(Dispatchers.IO) {
                            while (true) {
                                db.seriesDao().upsert(series.copy(id = SeriesId("series-$number")))
                                val _ = db.seriesDao().getById("series-$number")
                            }
                        }
                    }
                delay(200.milliseconds)

                val idle = launch(Dispatchers.IO) { db.awaitIdle() }
                withTimeoutOrNull(3.seconds) { idle.join() }.shouldNotBeNull()

                busy.forEach { it.cancelAndJoin() }
            }
            db.close()
        }

        test("a statement left open ends with its connection, and so does the transaction it was in") {
            val file = File(tempdir(), "notes.db").path
            val driver = BundledSQLiteDriver().guardedWhileClosing()
            val connection = driver.open(file)
            connection.execSQL("CREATE TABLE note (text TEXT)")
            connection.execSQL("BEGIN IMMEDIATE")
            val statement = connection.prepare("INSERT INTO note VALUES ('unfinished') RETURNING text")
            statement.step() shouldBe true

            connection.close()

            shouldThrow<SQLiteException> { statement.getText(0) }
            shouldThrow<SQLiteException> { statement.step() }
            shouldThrow<SQLiteException> { connection.prepare("SELECT 1") }
            connection.inTransaction() shouldBe false
            statement.close()
            connection.close()
            val next = driver.open(file)
            next.execSQL("INSERT INTO note VALUES ('next')")
            next.prepare("SELECT count(*) FROM note").use { count ->
                count.step() shouldBe true
                count.getLong(0) shouldBe 1L
            }
            next.close()
        }

        test("a statement that fails to close keeps neither the others nor the connection open") {
            val driver = StubbornDriver()
            val connection = driver.guardedWhileClosing().open(":memory:")
            repeat(3) { val _ = connection.prepare("SELECT 1") }

            shouldThrow<SQLiteException> { connection.close() }

            driver.closed shouldBe ["statement", "statement", "statement", "connection"]
        }
    })

private val series =
    SeriesEntity(id = SeriesId("series-1"), name = "A series", description = null, createdAt = Timestamp(1), updatedAt = Timestamp(1))

private fun database(file: File): ListenUpDatabase =
    Room.databaseBuilder<ListenUpDatabase>(name = file.path).buildConfigured(BundledSQLiteDriver())

/** Takes a connection to read on, and keeps it until it is cancelled. */
private suspend fun ListenUpDatabase.startReading(scope: CoroutineScope): Job {
    val hasIt = CompletableDeferred<Unit>()
    val reading =
        scope.launch(Dispatchers.IO) {
            useReaderConnection {
                hasIt.complete(Unit)
                awaitCancellation()
            }
        }
    withClue("A connection to read on is free") { withTimeoutOrNull(5.seconds) { hasIt.await() }.shouldNotBeNull() }
    return reading
}

/** What SQLite said to [use] the database, or null when it was served. */
private suspend fun refusalOf(use: suspend () -> Any?): SQLiteException? =
    try {
        val _ = use()
        null
    } catch (e: SQLiteException) {
        e
    }

/** Closing has ended, or is waiting for somebody. */
private fun Thread.isHeldUpOrDone(): Boolean =
    state in [Thread.State.BLOCKED, Thread.State.WAITING, Thread.State.TIMED_WAITING, Thread.State.TERMINATED]

/** The real driver, whose next step can be held under way. It notes, and leaves out, a close that comes during a call. */
private class WatchedDriver : SQLiteDriver {
    private val driver = BundledSQLiteDriver()
    private val callsUnderWay = AtomicInteger()

    @Volatile
    var holdsNextStep = false
    val stepping = CompletableDeferred<Unit>()
    val stepGoesOn = CountDownLatch(1)
    val freedInUse = CopyOnWriteArrayList<String>()

    /**
     * In memory: Room keeps one connection to it, which everyone waits their turn for. Opened by a read, for after a
     * write Room looks for changed tables on that connection too, and its close waits for that look by itself.
     */
    suspend fun openDatabase(queryContext: CoroutineContext = Dispatchers.IO): ListenUpDatabase =
        Room.inMemoryDatabaseBuilder<ListenUpDatabase>().buildConfigured(this, queryContext).also {
            it.seriesDao().getById("series-1") shouldBe null
        }

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement = watched(connection.prepare(sql))

            override fun close() = freeing("the connection") { connection.close() }
        }
    }

    private fun watched(statement: SQLiteStatement) =
        object : SQLiteStatement by statement {
            override fun step(): Boolean {
                val _ = callsUnderWay.incrementAndGet()
                try {
                    if (holdsNextStep) {
                        holdsNextStep = false
                        stepping.complete(Unit)
                        stepGoesOn.await()
                    }
                    return statement.step()
                } finally {
                    val _ = callsUnderWay.decrementAndGet()
                }
            }

            override fun close() = freeing("a statement") { statement.close() }
        }

    private fun freeing(
        what: String,
        free: () -> Unit,
    ) {
        if (callsUnderWay.get() > 0) freedInUse += what else free()
    }
}

/** The real driver, whose statements close and then say they could not. */
private class StubbornDriver : SQLiteDriver {
    private val driver = BundledSQLiteDriver()
    val closed = mutableListOf<String>()

    override fun open(fileName: String): SQLiteConnection {
        val connection = driver.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement = stubborn(connection.prepare(sql))

            override fun close() {
                closed += "connection"
                connection.close()
            }
        }
    }

    private fun stubborn(statement: SQLiteStatement) =
        object : SQLiteStatement by statement {
            override fun close() {
                closed += "statement"
                statement.close()
                throw SQLiteException("could not close")
            }
        }
}
