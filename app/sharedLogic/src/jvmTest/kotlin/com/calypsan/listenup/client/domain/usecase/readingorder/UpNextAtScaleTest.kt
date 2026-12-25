package com.calypsan.listenup.client.domain.usecase.readingorder

import androidx.room3.useReaderConnection
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.HEARD_SPANS_SQL
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.READING_PROGRESS_SQL
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.github.oshai.kotlinlogging.KotlinLogging
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlin.time.measureTime

/**
 * Up next in a large library: 5,000 books in 400 series three deep, 30 orders of up to 200 books, five of them
 * followed, and 2,000 positions. The guard is the query plan rather than a stopwatch, which a loaded CI runner can't
 * keep steady; the times are logged.
 */
class UpNextAtScaleTest :
    FunSpec({
        test("the progress query finds every position, book and part by key, and Up next answers from the whole library") {
            withUpNextRig {
                seedLargeLibrary()

                val plan = planOf(READING_PROGRESS_SQL)
                logger.info { "EXPLAIN QUERY PLAN:\n" + plan.joinToString("\n") }
                plan.filter { it.startsWith("SCAN") } shouldHaveSize 0
                plan.filter { it.startsWith("SEARCH") } shouldHaveSize 3

                timed("no order followed") { firstUpNext() shouldBe [] }
                repeat(FOLLOWED) { follow(rootOf(it), "order$it") }
                timed("five orders followed") { firstUpNext().shouldNotBeEmpty() }
                val books = observeFollowedReading().first().orders.flatMapTo(HashSet()) { o -> o.places.map { it.bookId } }
                timed("the progress query alone, ${books.size} books") {
                    readingOrders.observeReadingStates(books).first().isEmpty() shouldBe false
                }
            }
        }

        test("what was heard is found by its book, whatever the length of the history") {
            withUpNextRig {
                val plan = planOf(HEARD_SPANS_SQL)

                plan.single { it.startsWith("SEARCH") } shouldStartWith "SEARCH listening_events"
                // The span that is still open, a table of one row.
                plan.filter { it.startsWith("SCAN") } shouldBe ["SCAN tentative_span"]
            }
        }
    })

private val logger = KotlinLogging.logger {}

private const val BOOKS = 5_000
private const val ROOTS = 40
private const val MIDDLES_PER_ROOT = 3
private const val LEAVES_PER_MIDDLE = 2
private const val SERIES = ROOTS * (1 + MIDDLES_PER_ROOT * (1 + LEAVES_PER_MIDDLE))
private const val ORDERS = 30
private const val ORDER_SIZE = 200
private const val FOLLOWED = 5
private const val BOOKS_PER_TWO_READ = 5
private const val RUNS = 9

private fun rootOf(index: Int) = "root$index"

/** How SQLite would answer [sql] for three books, step by step. */
private suspend fun UpNextRoomRig.planOf(sql: String): List<String> =
    db.useReaderConnection { connection ->
        connection.usePrepared("EXPLAIN QUERY PLAN " + sql.replace(":bookIds", "'b1', 'b2', 'b3'")) { statement ->
            buildList { while (statement.step()) add(statement.getText(3)) }
        }
    }

/** A fresh pipeline's first answer, as when Home opens. */
private suspend fun UpNextRoomRig.firstUpNext(): List<Any> {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    return try {
        UpNextRoomRig(db, scope).observeUpNext().first()
    } finally {
        scope.cancel()
    }
}

private suspend fun timed(
    what: String,
    block: suspend () -> Unit,
) {
    block() // warm
    val timings = (1..RUNS).map { measureTime { block() }.inWholeMilliseconds }.sorted()
    logger.info { "UP NEXT AT SCALE $what: median ${timings[RUNS / 2]} ms over $RUNS runs (all: $timings)" }
}

private suspend fun UpNextRoomRig.seedLargeLibrary() {
    HeldBookFixture.seedSystemCollections(db)
    val leaves = seedSeries()
    val books = (0 until BOOKS).map { "b$it" }
    db.bookDao().upsertAll(
        books.map { id ->
            BookEntity(
                id = BookId(id),
                libraryId = LibraryId("lib1"),
                folderId = FolderId("folder1"),
                title = id,
                coverHash = null,
                totalDuration = 3_600_000L,
                createdAt = Timestamp(0),
                updatedAt = Timestamp(0),
            )
        },
    )
    books.forEach { db.collectionBookDao().upsert(HeldBookFixture.membership(HeldBookFixture.ALL_BOOKS, it)) }
    // The followed roots hold a full order's worth of books each; the rest share the others.
    val [followedLeaves, otherLeaves] = leaves.partition { leaf -> (0 until FOLLOWED).any { leaf.startsWith("${rootOf(it)}-") } }
    val seriesOfBook =
        books.mapIndexed { index, id ->
            val among = if (index < FOLLOWED * ORDER_SIZE) followedLeaves else otherLeaves
            id to among[index % among.size]
        }
    db.bookSeriesDao().insertAll(seriesOfBook.map { [id, leaf] -> BookSeriesCrossRef(BookId(id), SeriesId(leaf)) })
    repeat(ORDERS) { index ->
        val root = rootOf(index)
        val own = seriesOfBook.filter { [_, leaf] -> leaf.startsWith("$root-") }.map { [id, _] -> id }
        order("order$index", root, *own.take(ORDER_SIZE).toTypedArray())
    }
    db.playbackPositionDao().saveAll(
        books.filterIndexed { index, _ -> index % BOOKS_PER_TWO_READ < 2 }.mapIndexed { index, id ->
            PlaybackPositionEntity(
                bookId = BookId(id),
                positionMs = 0,
                playbackSpeed = 1f,
                updatedAt = index.toLong(),
                isFinished = true,
                finishedAt = index.toLong(),
                lastPlayedAt = index.toLong(),
            )
        },
    )
}

/** [ROOTS] top-level series, each three deep. Returns the ids of the innermost ones. */
private suspend fun UpNextRoomRig.seedSeries(): List<String> {
    val all = mutableListOf<Pair<String, String?>>()
    val leaves = mutableListOf<String>()
    repeat(ROOTS) { root ->
        all += rootOf(root) to null
        repeat(MIDDLES_PER_ROOT) { middle ->
            val middleId = "${rootOf(root)}-m$middle"
            all += middleId to rootOf(root)
            repeat(LEAVES_PER_MIDDLE) { leaf ->
                all += "$middleId-l$leaf" to middleId
                leaves += "$middleId-l$leaf"
            }
        }
    }
    all.size shouldBe SERIES
    db.seriesDao().upsertAll(
        all.map { [id, parent] ->
            SeriesEntity(
                id = SeriesId(id),
                name = id,
                description = null,
                parentId = parent,
                createdAt = Timestamp(0),
                updatedAt = Timestamp(0),
            )
        },
    )
    return leaves
}
