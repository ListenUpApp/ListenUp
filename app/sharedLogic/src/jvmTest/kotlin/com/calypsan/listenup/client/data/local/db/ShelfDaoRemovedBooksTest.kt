package com.calypsan.listenup.client.data.local.db

import app.cash.turbine.test
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.map

/**
 * A book removed from the library keeps its place on a shelf, so it is there again if the book comes back. Until
 * then the shelf page leaves it out, and the shelf's Room-derived count, covers and length must leave it out too.
 *
 * Two shapes: a book this device saw being removed (a tombstoned row), and one removed before the device first
 * synced (no row at all).
 */
class ShelfDaoRemovedBooksTest :
    FunSpec({
        suspend fun seedShelf(db: ListenUpDatabase) {
            HeldBookFixture.seedBook(db, "kept", durationMs = 1_000L, coverHash = "cover-kept")
            HeldBookFixture.seedBook(db, "removed", durationMs = 2_000L, coverHash = "cover-removed")
            db.shelfDao().upsert(
                ShelfEntity(id = "s1", name = "Reading", description = "", isPrivate = false, updatedAt = 1L, createdAt = 1L),
            )
            ["kept", "removed", "never-synced"].forEachIndexed { index, book ->
                db.shelfBookDao().upsert(
                    ShelfBookEntity(id = "sb-$book", shelfId = "s1", bookId = book, sortOrder = index, updatedAt = 1L, createdAt = 1L),
                )
            }
        }

        suspend fun remove(db: ListenUpDatabase) = db.bookDao().softDelete(BookId("removed"), deletedAt = 9L, revision = 2L)

        test("the shelf card's count drops when a book is removed from the library, and recovers when it returns") {
            withHeldBookDb { db ->
                seedShelf(db)
                db.shelfDao().observeMyShelvesWithBookCount().map { rows -> rows.single().bookCount }.test {
                    awaitItem() shouldBe 2
                    remove(db)
                    awaitItemMatching { it == 1 } shouldBe 1
                    HeldBookFixture.seedBook(db, "removed")
                    awaitItemMatching { it == 2 } shouldBe 2
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the shelf picker's count leaves removed books out") {
            withHeldBookDb { db ->
                seedShelf(db)
                remove(db)
                db.shelfDao().observeShelvesContainingBookWithBookCount("kept").map { rows -> rows.single().bookCount }.test {
                    awaitItem() shouldBe 1
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the card's covers and length leave removed books out") {
            withHeldBookDb { db ->
                seedShelf(db)
                remove(db)
                db.shelfDao().observeShelfBookFacts().map { rows -> rows.map { it.bookId } }.test {
                    awaitItem() shouldContainExactly ["kept"]
                    cancelAndIgnoreRemainingEvents()
                }
                db.shelfDao().observeShelfBookFactsFor("s1").map { rows -> rows.map { it.bookId } }.test {
                    awaitItem() shouldContainExactly ["kept"]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the one-shot card reads leave removed books out") {
            withHeldBookDb { db ->
                seedShelf(db)
                remove(db)
                db.shelfDao().bookCountFor("s1") shouldBe 1
                db.shelfDao().coverRowsForShelf("s1").map { it.coverHash } shouldContainExactly ["cover-kept"]
                db.shelfDao().totalDurationMsFor("s1") shouldBe 1_000L
            }
        }
    })
