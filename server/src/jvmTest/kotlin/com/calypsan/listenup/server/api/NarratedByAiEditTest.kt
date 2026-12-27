package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.server.testing.NarrationRig
import com.calypsan.listenup.server.testing.authorNames
import com.calypsan.listenup.server.testing.isEditedByHand
import com.calypsan.listenup.server.testing.narratorNames
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

private val ID = BookId("b1")
private const val VOICE = "Virtual Voice"

/** Every credit of this book as an editor sends it back, those in [role] replaced by [names]. */
private fun BookSyncPayload.edited(
    role: String,
    vararg names: String,
): List<BookContributorInput> {
    val kept = contributors.filter { it.role != role }.map { Triple(ContributorId(it.id), it.name, it.role) }
    val all = kept + names.map { Triple(null, it, role) }
    return all.mapIndexed { index, [id, name, itsRole] ->
        BookContributorInput(id = id, name = name, role = itsRole, position = index)
    }
}

/** A book is read by people or by AI, never both, whichever edit comes last. */
class NarratedByAiEditTest :
    FunSpec({
        test("marking a book as narrated by AI takes its narrators off, and counts as a hand edit of the narrators") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narrators = ["Nora Vale", "Theo Marsh"])

                    rig.bookService.updateBook(ID, BookUpdate(narratedByAi = true)).shouldSucceed()

                    val book = rig.book("b1")
                    book.narratedByAi shouldBe true
                    book.narratorNames.shouldBeEmpty()
                    book.authorNames shouldBe ["Bram Stoker"]
                    book.isEditedByHand(BookField.NARRATORS) shouldBe true
                    book.isEditedByHand(BookField.AUTHORS) shouldBe false
                }
            }
        }

        test("taking the mark off leaves no narrator, and is a hand edit too") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narratedByAi = true)

                    rig.bookService.updateBook(ID, BookUpdate(narratedByAi = false)).shouldSucceed()

                    val book = rig.book("b1")
                    book.narratedByAi shouldBe false
                    book.narratorNames.shouldBeEmpty()
                    book.isEditedByHand(BookField.NARRATORS) shouldBe true
                }
            }
        }

        test("an edit that says nothing about AI leaves the mark alone") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narratedByAi = true)

                    rig.bookService.updateBook(ID, BookUpdate(title = "Dracula, Annotated")).shouldSucceed()

                    rig.book("b1").narratedByAi shouldBe true
                    rig.book("b1").isEditedByHand(BookField.NARRATORS) shouldBe false
                }
            }
        }

        test("naming a narrator takes the mark off, as an app that doesn't know it would") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narratedByAi = true)

                    rig.bookService.setBookContributors(ID, stored.edited("narrator", "Nora Vale")).shouldSucceed()

                    rig.book("b1").narratedByAi shouldBe false
                    rig.book("b1").narratorNames shouldBe ["Nora Vale"]
                }
            }
        }

        test("changing the authors of an AI-narrated book leaves the mark alone") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narratedByAi = true)

                    rig.bookService.setBookContributors(ID, stored.edited("author", "Mary Shelley")).shouldSucceed()

                    val book = rig.book("b1")
                    book.narratedByAi shouldBe true
                    book.authorNames shouldBe ["Mary Shelley"]
                    book.isEditedByHand(BookField.NARRATORS) shouldBe false
                }
            }
        }

        test("changing only the authors marks only the authors as edited by hand, and the other way round") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val first = rig.store("b1", narrators = ["Nora Vale"])
                    rig.bookService.setBookContributors(ID, first.edited("author", "Mary Shelley")).shouldSucceed()
                    rig.book("b1").isEditedByHand(BookField.AUTHORS) shouldBe true
                    rig.book("b1").isEditedByHand(BookField.NARRATORS) shouldBe false

                    val second = rig.store("b2", narrators = ["Nora Vale"])
                    rig.bookService.setBookContributors(BookId("b2"), second.edited("narrator", "Theo Marsh")).shouldSucceed()
                    rig.book("b2").isEditedByHand(BookField.AUTHORS) shouldBe false
                    rig.book("b2").isEditedByHand(BookField.NARRATORS) shouldBe true
                }
            }
        }

        test("putting the same people in another order is an edit; saving them unchanged is not") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narrators = ["Nora Vale", "Theo Marsh"])

                    rig.bookService.setBookContributors(ID, stored.edited("editor")).shouldSucceed()
                    rig
                        .book("b1")
                        .fieldProvenance.keys
                        .shouldBeEmpty()

                    rig.bookService
                        .setBookContributors(ID, stored.edited("narrator", "Theo Marsh", "Nora Vale"))
                        .shouldSucceed()
                    rig.book("b1").fieldProvenance.keys shouldBe setOf(BookField.NARRATORS)
                }
            }
        }

        test("an edit queued before the book was marked keeps the mark, and doesn't bring the AI voice back") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narrators = [VOICE])
                    val voice = ContributorId(stored.contributors.first { it.role == "narrator" }.id)
                    rig.contributorService.markVirtualVoiceBooks(voice).shouldSucceed()

                    rig.bookService.setBookContributors(ID, stored.edited("author", "Mary Shelley")).shouldSucceed()

                    val book = rig.book("b1")
                    book.narratedByAi shouldBe true
                    book.narratorNames.shouldBeEmpty()
                    book.authorNames shouldBe ["Mary Shelley"]
                    checkNotNull(rig.contributors.findById(voice.value)).deletedAt.shouldNotBeNull()
                }
            }
        }

        test("the AI voice is recognised by its contributor under another name, and by its name without one") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narrators = [VOICE])
                    val voice = ContributorId(stored.contributors.first { it.role == "narrator" }.id)
                    rig.contributorService.markVirtualVoiceBooks(voice).shouldSucceed()
                    val renamed = BookContributorInput(voice, "A Voice", role = "narrator", position = 1)
                    val typed = BookContributorInput(null, " virtual voice", role = "narrator", position = 1)

                    for (narrator in [renamed, typed]) {
                        rig.bookService
                            .setBookContributors(ID, stored.edited("narrator") + narrator)
                            .shouldSucceed()

                        rig.book("b1").narratedByAi shouldBe true
                        rig.book("b1").narratorNames.shouldBeEmpty()
                        checkNotNull(rig.contributors.findById(voice.value)).deletedAt.shouldNotBeNull()
                    }
                }
            }
        }

        test("an edit queued before the book was marked that names a person takes the mark off, as naming one does") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", narrators = ["Nora Vale"])
                    rig.bookService.updateBook(ID, BookUpdate(narratedByAi = true)).shouldSucceed()

                    rig.bookService.setBookContributors(ID, stored.edited("author", "Mary Shelley")).shouldSucceed()

                    rig.book("b1").narratedByAi shouldBe false
                    rig.book("b1").narratorNames shouldBe ["Nora Vale"]
                }
            }
        }

        test("an editor that lists each person once doesn't edit the narrators by changing an author") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    val stored = rig.store("b1", authors = ["Nora Vale"], narrators = ["Theo Marsh", "Nora Vale"])
                    val [nora, theo] = stored.contributors.map { ContributorId(it.id) }.distinct()

                    rig.bookService
                        .setBookContributors(
                            ID,
                            [
                                BookContributorInput(nora, "Nora Vale", role = "author", position = 0),
                                BookContributorInput(nora, "Nora Vale", role = "narrator", position = 1),
                                BookContributorInput(theo, "Theo Marsh", role = "narrator", position = 2),
                                BookContributorInput(null, "Mary Shelley", role = "author", position = 3),
                            ],
                        ).shouldSucceed()

                    rig.book("b1").fieldProvenance.keys shouldBe setOf(BookField.AUTHORS)
                }
            }
        }

        test("a deleted book's tombstone says nothing about who read it") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narratedByAi = true)
                    rig.books.softDelete(ID).shouldSucceed()
                    rig.books
                        .pullByIds(userId = null, matchColumn = "id", matchValues = ["b1"], rowFilter = null)
                        .items
                        .single()
                        .narratedByAi shouldBe false
                }
            }
        }
    })
