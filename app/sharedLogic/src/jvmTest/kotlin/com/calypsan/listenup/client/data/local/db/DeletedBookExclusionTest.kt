package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import kotlinx.coroutines.flow.first

/**
 * A deleted book keeps its links to its series and its authors, so that they are whole when it returns. The lists of a
 * series' or an author's books leave it out until then.
 */
class DeletedBookExclusionTest :
    FunSpec({
        test("a series' books — \"next book\" by voice") {
            withHeldBookDb { db ->
                db.seriesDao().upsert(
                    SeriesEntity(
                        id = SeriesId("series"),
                        name = "A Series",
                        description = null,
                        createdAt = Timestamp(0L),
                        updatedAt = Timestamp(0L),
                    ),
                )
                ["here", "deleted", "withdrawn"].forEach { id ->
                    HeldBookFixture.seedBook(db, id)
                    db.bookSeriesDao().insertAll([BookSeriesCrossRef(BookId(id), SeriesId("series"))])
                }
                db.bookDao().softDelete(BookId("deleted"), deletedAt = 3_000L, revision = 2L)
                db.bookDao().tombstoneByIds(["withdrawn"], now = 3_000L)

                db.seriesDao().getBookIdsForSeries("series") shouldContainExactly ["here"]
                db.seriesDao().observeBookIdsForSeries("series").first() shouldContainExactly ["here"]

                HeldBookFixture.seedBook(db, "deleted")

                db.seriesDao().getBookIdsForSeries("series") shouldContainExactlyInAnyOrder ["here", "deleted"]
            }
        }

        test("an author's books — Android Auto's author shelf") {
            withHeldBookDb { db ->
                db.contributorDao().upsert(
                    ContributorEntity(
                        id = ContributorId("ann"),
                        name = "Ann",
                        description = null,
                        imagePath = null,
                        createdAt = Timestamp(0L),
                        updatedAt = Timestamp(0L),
                    ),
                )
                ["here", "deleted", "withdrawn"].forEach { id ->
                    HeldBookFixture.seedBook(db, id)
                    db.bookContributorDao().insert(
                        BookContributorCrossRef(bookId = BookId(id), contributorId = ContributorId("ann"), role = "author"),
                    )
                }
                db.bookDao().softDelete(BookId("deleted"), deletedAt = 3_000L, revision = 2L)
                db.bookDao().tombstoneByIds(["withdrawn"], now = 3_000L)

                db.contributorDao().getBookIdsForContributor("ann") shouldContainExactly ["here"]
                db.contributorDao().observeBookIdsForContributor("ann").first() shouldContainExactly ["here"]

                HeldBookFixture.seedBook(db, "deleted")

                db.contributorDao().getBookIdsForContributor("ann") shouldContainExactlyInAnyOrder ["here", "deleted"]
            }
        }
    })
