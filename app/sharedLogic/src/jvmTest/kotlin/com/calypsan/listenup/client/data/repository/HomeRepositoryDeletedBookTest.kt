package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.awaitItemMatching
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.test.db.realBookRepository
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Continue Listening over real Room: a book that was deleted, or that the listener may no longer see, leaves it. The
 * place itself is kept, so the book comes back where it was.
 */
class HomeRepositoryDeletedBookTest :
    FunSpec({
        suspend fun startedBook(
            db: ListenUpDatabase,
            id: String,
            lastPlayedAt: Long,
        ) {
            HeldBookFixture.seedBook(db, id)
            db.playbackPositionDao().save(
                PlaybackPositionEntity(
                    bookId = BookId(id),
                    positionMs = 90_000L,
                    playbackSpeed = 1.0f,
                    updatedAt = lastPlayedAt,
                    isFinished = false,
                    lastPlayedAt = lastPlayedAt,
                ),
            )
        }

        fun places(db: ListenUpDatabase) =
            homeRepositoryOf(realBookRepository(db), db.playbackPositionDao(), firstCatchUpRunning = flowOf(false))
                .observeContinueListening(limit = 10)
                .map { items ->
                    items.filterIsInstance<ContinueListeningItem.Ready>().map { it.book.bookId to it.book.currentPositionMs }
                }

        test("a deleted book is not on Continue Listening") {
            withHeldBookDb { db ->
                startedBook(db, "here", lastPlayedAt = 1_000L)
                startedBook(db, "deleted", lastPlayedAt = 2_000L)
                db.bookDao().softDelete(BookId("deleted"), deletedAt = 3_000L, revision = 2L)

                places(db).first() shouldBe ["here" to 90_000L]
            }
        }

        test("a book whose access was withdrawn is not on Continue Listening") {
            withHeldBookDb { db ->
                startedBook(db, "here", lastPlayedAt = 1_000L)
                startedBook(db, "withdrawn", lastPlayedAt = 2_000L)
                db.bookDao().tombstoneByIds(["withdrawn"], now = 3_000L)

                places(db).first() shouldBe ["here" to 90_000L]
            }
        }

        test("a book deleted while the list is open leaves it, and comes back with its place") {
            withHeldBookDb { db ->
                startedBook(db, "book", lastPlayedAt = 1_000L)
                places(db).test {
                    awaitItem() shouldBe ["book" to 90_000L]

                    db.bookDao().softDelete(BookId("book"), deletedAt = 3_000L, revision = 2L)
                    awaitItemMatching { it.isEmpty() }

                    HeldBookFixture.seedBook(db, "book")
                    awaitItemMatching { it.isNotEmpty() } shouldBe ["book" to 90_000L]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })
