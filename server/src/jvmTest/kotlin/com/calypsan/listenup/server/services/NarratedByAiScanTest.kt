package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.server.testing.NarrationRig
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.authorNames
import com.calypsan.listenup.server.testing.narratorNames
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

private const val PATH = "Bram Stoker/Dracula"
private const val VOICE = "Virtual Voice"

private fun SqlTestDatabases.hasContributorNamed(name: String): Boolean =
    sql.contributorsQueries
        .selectLiveIds()
        .executeAsList()
        .any { id ->
            sql.contributorsQueries
                .selectById(id)
                .executeAsOne()
                .name == name
        }

/** The scan [NarrationRig.scan] does, through the path a whole library takes. */
private suspend fun NarrationRig.scanInBatch(vararg narratorsByPath: Pair<String, List<String>>) {
    val scanned = narratorsByPath.map { [path, narrators] -> scanned(path, narrators = narrators) }
    val _ =
        books.resolveOrInsertAll(
            NarrationRig.LIBRARY,
            NarrationRig.FOLDER,
            scanned,
            emptyMap(),
            null,
            books.resolveScanIdentities(scanned),
        ) { _, _ -> }
}

private suspend fun NarrationRig.markByHand(
    book: BookSyncPayload,
    narratedByAi: Boolean,
) {
    bookService.updateBook(BookId(book.id), BookUpdate(narratedByAi = narratedByAi)).shouldSucceed()
}

/** What a scan makes of files that name Audible's AI voice, and what it leaves alone. */
class NarratedByAiScanTest :
    FunSpec({
        test("files naming only the AI voice make an AI-narrated book and no contributor") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)

                    val book = rig.scan(PATH, narrators = [" virtual voice "])

                    book.narratedByAi shouldBe true
                    book.narratorNames.shouldBeEmpty()
                    book.authorNames shouldBe ["Bram Stoker"]
                    hasContributorNamed(VOICE) shouldBe false
                }
            }
        }

        test("a whole library scanned at once follows the same rule") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)

                    rig.scanInBatch("A/One" to [VOICE], "A/Two" to ["Nora Vale", VOICE], "A/Three" to ["Nora Vale"])

                    // Scanning each again finds nothing to change, so this reads what the batch stored.
                    rig.scan("A/One", narrators = [VOICE]).run { narratedByAi to narratorNames } shouldBe (true to [])
                    rig.scan("A/Two", narrators = ["Nora Vale", VOICE]).run { narratedByAi to narratorNames } shouldBe
                        (false to ["Nora Vale"])
                    rig.scan("A/Three", narrators = ["Nora Vale"]).narratorNames shouldBe ["Nora Vale"]
                    hasContributorNamed(VOICE) shouldBe false
                }
            }
        }

        test("names that only look like the AI voice stay people") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)

                    val book = rig.scan(PATH, narrators = ["Ai Voice"])

                    book.narratedByAi shouldBe false
                    book.narratorNames shouldBe ["Ai Voice"]
                }
            }
        }

        test("a rescan that finds nothing new writes nothing, and one that finds a person changes the book") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val first = rig.scan(PATH, narrators = [VOICE])

                    rig.scan(PATH, narrators = [VOICE]).revision shouldBe first.revision

                    val retagged = rig.scan(PATH, narrators = ["Nora Vale"])
                    retagged.narratedByAi shouldBe false
                    retagged.narratorNames shouldBe ["Nora Vale"]
                }
            }
        }

        test("a choice made by hand survives every scan, either way") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val unticked = rig.scan("A/Unticked", narrators = [VOICE])
                    rig.markByHand(unticked, narratedByAi = false)
                    val ticked = rig.scan("A/Ticked", narrators = ["Nora Vale"])
                    rig.markByHand(ticked, narratedByAi = true)
                    val revisions = [rig.book(unticked.id).revision, rig.book(ticked.id).revision]

                    val untickedAgain = rig.scan("A/Unticked", narrators = [VOICE])
                    val tickedAgain = rig.scan("A/Ticked", narrators = ["Nora Vale"])
                    rig.scanInBatch("A/Unticked" to [VOICE], "A/Ticked" to ["Nora Vale"])

                    untickedAgain.narratedByAi shouldBe false
                    untickedAgain.narratorNames.shouldBeEmpty()
                    tickedAgain.narratedByAi shouldBe true
                    tickedAgain.narratorNames.shouldBeEmpty()
                    [rig.book(unticked.id).revision, rig.book(ticked.id).revision] shouldBe revisions
                }
            }
        }

        test("a book already credited to a Virtual Voice contributor stays as it is") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val scanned = rig.scan(PATH, narrators = ["Nora Vale"])
                    val stored = rig.creditNarrator(scanned, VOICE)

                    val single = rig.scan(PATH, narrators = [VOICE])
                    rig.scanInBatch(PATH to [VOICE])

                    single.narratedByAi shouldBe false
                    single.narratorNames shouldBe [VOICE]
                    rig.book(scanned.id).revision shouldBe stored.revision
                    // A new book of the same library is told apart from the start.
                    rig.scan("Mary Shelley/Frankenstein", narrators = [VOICE]).narratedByAi shouldBe true
                }
            }
        }

        test("and so does one whose Virtual Voice was merged into a contributor of another name") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val _ = rig.creditNarrator(rig.scan(PATH, narrators = ["Nora Vale"]), VOICE)
                    val voice = rig.contributors.resolveOrCreate(VOICE, null)
                    val robot = rig.contributors.resolveOrCreate("Reading Machine", null)
                    rig.contributorService.mergeContributors(voice, robot).shouldSucceed()

                    val book = rig.scan(PATH, narrators = [VOICE])

                    book.contributors.single { it.role == "narrator" }.id shouldBe robot.value
                    book.narratedByAi shouldBe false
                    rig.contributors.findCredited(VOICE) shouldBe robot
                }
            }
        }

        test("looking the AI voice up neither creates nor revives a contributor") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.contributors.findCredited(VOICE).shouldBeNull()
                    val voice: ContributorId = rig.contributors.resolveOrCreate(VOICE, null)
                    rig.contributors.findCredited(VOICE) shouldBe voice
                    rig.contributors.softDelete(voice).shouldSucceed()

                    rig.contributors.findCredited(VOICE).shouldBeNull()
                    hasContributorNamed(VOICE) shouldBe false
                }
            }
        }

        test("authors edited by hand stay while the files still say who narrates, and the other way round") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val book = rig.scan(PATH, authors = ["B. Stoker"], narrators = ["Nora Vale"])
                    rig.protect(book, BookField.AUTHORS)

                    val rescanned = rig.scan(PATH, authors = ["Abraham Stoker"], narrators = ["Theo Marsh"])

                    rescanned.authorNames shouldBe ["B. Stoker"]
                    rescanned.narratorNames shouldBe ["Theo Marsh"]

                    rig.protect(rescanned, BookField.NARRATORS)
                    val again = rig.scan(PATH, authors = ["Abraham Stoker"], narrators = [VOICE])
                    again.authorNames shouldBe ["Abraham Stoker"]
                    again.narratorNames shouldBe ["Theo Marsh"]
                    again.narratedByAi shouldBe false
                }
            }
        }

        test("listenup.json decides over the names in the files") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.scan("A/One", narratedByAi = true).narratedByAi shouldBe true
                    rig.scan("A/Two", narratedByAi = false).narratedByAi shouldBe false
                }
            }
        }
    })

/** Credits [name] as the book's narrator, a contributor like any other: what a scan by an earlier server stored. */
private suspend fun NarrationRig.creditNarrator(
    book: BookSyncPayload,
    name: String,
): BookSyncPayload {
    val id = contributors.resolveOrCreate(name, null).value
    val narrator = BookContributorPayload(id = id, name = name, sortName = null, role = "narrator", creditedAs = null)
    return books
        .upsert(book.copy(contributors = book.contributors.filter { it.role != "narrator" } + narrator))
        .shouldSucceed()
}

/** Marks [field] as set by hand and leaves its value alone. */
private suspend fun NarrationRig.protect(
    book: BookSyncPayload,
    field: BookField,
) {
    val _ =
        books
            .upsert(book.copy(fieldProvenance = mapOf(field to FieldProvenance(FieldSourceKind.USER, at = 1L))))
            .shouldSucceed()
}
