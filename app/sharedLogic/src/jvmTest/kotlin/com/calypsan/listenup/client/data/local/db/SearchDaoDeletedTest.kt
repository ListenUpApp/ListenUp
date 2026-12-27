package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/**
 * The index may still name a person or a series that is gone; a search that returned one would open a page that says
 * it can't be found.
 */
class SearchDaoDeletedTest :
    FunSpec({
        test("a deleted series is not found") {
            withDatabase { db ->
                for ([id, deletedAt] in ["here" to null, "gone" to 999L]) {
                    db.seriesDao().upsert(
                        SeriesEntity(
                            id = SeriesId(id),
                            name = "The Lamp Keepers",
                            description = null,
                            deletedAt = deletedAt,
                            createdAt = Timestamp(1L),
                            updatedAt = Timestamp(1L),
                        ),
                    )
                    db.searchDao().insertSeriesFts(id, "The Lamp Keepers", null)
                }

                db.searchDao().searchSeries("lamp*").map { it.id.value } shouldBe ["here"]
            }
        }

        test("a deleted person is not found") {
            withDatabase { db ->
                for ([id, deletedAt] in ["here" to null, "gone" to 999L]) {
                    db.contributorDao().upsert(
                        ContributorEntity(
                            id = ContributorId(id),
                            name = "Wren Halloway",
                            description = null,
                            imagePath = null,
                            deletedAt = deletedAt,
                            createdAt = Timestamp(1L),
                            updatedAt = Timestamp(1L),
                        ),
                    )
                    db.searchDao().insertContributorFts(id, "Wren Halloway", null, null, null)
                }

                db.searchDao().searchContributors("wren*").map { it.id.value } shouldBe ["here"]
            }
        }
    })

private fun withDatabase(block: suspend (ListenUpDatabase) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
