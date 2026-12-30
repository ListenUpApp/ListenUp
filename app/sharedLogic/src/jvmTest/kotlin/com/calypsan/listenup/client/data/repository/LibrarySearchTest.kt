package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.shouldSucceed
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

private const val CROWD = 1_500

/** The order of what a search finds, through the repository that every page, picker, assistant and car asks. */
class LibrarySearchTest :
    FunSpec({
        test("a title is first at every keystroke, in a library whose descriptions are full of its words") {
            withHeldBookDb { db ->
                db.crowd(description = "In the pale tide of his age a tidewater paler than dark, page after page.")
                // The longer its own description, the less the text index thinks of its title.
                val about = "A long and quiet story about other things, told slowly. ".repeat(40)
                db.add("asked", "Pale Tide", series = "The Ember Cycle", description = about)
                db.add("lookalike", "Drawn Lots", series = "The Pale Harbour", description = "Hours before the tides.")

                for (length in 3.."pale tide".length) {
                    val typed = "pale tide".take(length)
                    withClue(typed) { db.search(typed, limit = 4).first() shouldBe "asked" }
                    withClue(typed) { db.playable(typed, limit = 4).first() shouldBe "asked" }
                    withClue(typed) { db.toAdd(typed, limit = 4).first() shouldBe "asked" }
                }
            }
        }

        test("titles first, by how much of them was asked for; then series, author, narrator; descriptions last") {
            withHeldBookDb { db ->
                db.add("letters", "Repaled Untidey")
                db.add("words", "A Tide Turned Pale")
                db.add("description", "Kettles", description = "A pale and rising tide.")
                db.add("narrator", "Lanterns", narrator = "Tide Paley")
                db.add("in order", "Pale Morning, Low Tide")
                db.add("substrings", "Buttons", description = "Impaled, and then untidey.")
                db.add("author", "Anchors", author = "Tide Paley")
                db.add("starts", "The Pale Tides of Winter")
                db.add("series", "Zinnias", series = "Pale Tide")
                db.add("is", "The Pale Tide")
                db.add("phrase", "Return to the Pale Tide")

                db.search("pale tide") shouldContainExactly
                    [
                        "is", "starts", "phrase", "in order", "words",
                        "series", "author", "narrator",
                        "letters",
                        "description", "substrings",
                    ]
            }
        }

        test("case, accents, punctuation, an ampersand and a leading article make no difference") {
            withHeldBookDb { db ->
                db.crowd()
                db.add("cafe", "The Café of Señor Łukasz")
                db.add("salt", "Salt & Stone: A Keeper's Tale")

                for (typed in ["cafe of senor", "CAFÉ OF SEÑOR", "the cafe", "a cafe of senor lukasz"]) {
                    withClue(typed) { db.search(typed).first() shouldBe "cafe" }
                }
                for (typed in ["salt and stone", "salt & stone", "salt stone", "salt and stone a keepers tale", "keeper’s"]) {
                    withClue(typed) { db.search(typed).first() shouldBe "salt" }
                }
            }
        }

        test("words of two letters neither hide a book nor put another before it") {
            withHeldBookDb { db ->
                db.crowd(description = "Of it, to it, by it, of the gate.")
                db.add("gate", "Gate to Iron")

                for (typed in ["gate to", "gate to iron", "gate of iron", "gate iron", "iron gate"]) {
                    withClue(typed) { db.search(typed).first() shouldBe "gate" }
                }
            }
        }

        test("a held book is marked where it is found, and takes no place where it can't be used") {
            withHeldBookDb { db ->
                db.add("held", "Pale Tide")
                HeldBookFixture.hold(db, "held")
                db.add("here", "Pale Tides")

                db
                    .repository()
                    .search("pale", types = [SearchHitType.BOOK])
                    .shouldSucceed()
                    .hits
                    .map { it.id to it.isHeld } shouldBe
                    ["held" to true, "here" to false]
                db.playable("pale", limit = 1) shouldBe ["here"]
            }
        }

        test("a person is found without the accents, before somebody whose biography has the name") {
            withHeldBookDb { db ->
                for ([id, name, about] in [
                    Triple("fan", "Ada Quill", "Compared to Zoe Brandt; Zoe Brandt wrote about her."),
                    Triple("zoe", "Zoë Brandt", null),
                ]) {
                    db.addPerson(id, name, about)
                }

                db
                    .repository()
                    .search("zoe brandt", types = [SearchHitType.CONTRIBUTOR])
                    .shouldSucceed()
                    .hits
                    .map { it.id } shouldBe ["zoe", "fan"]
            }
        }

        test("an id is nothing to find: neither a book's, nor a person's, nor a series'") {
            withHeldBookDb { db ->
                db.add("a100f", "Kettles")
                db.add("asked", "Lanterns", description = "The other 100 of them.")
                db.addPerson("c100d", "Zoe Brandt", about = null)
                db.seriesDao().upsert(
                    SeriesEntity(
                        id = SeriesId("e100b"),
                        name = "Volume Set",
                        description = null,
                        createdAt = Timestamp(1),
                        updatedAt = Timestamp(1),
                    ),
                )
                db.searchDao().insertSeriesFts("e100b", "Volume Set", description = null)

                db.search("100") shouldBe ["asked"]
                db.playable("100", limit = 9) shouldBe ["asked"]
                db
                    .repository()
                    .search("100")
                    .shouldSucceed()
                    .hits
                    .map { it.id } shouldBe ["asked"]
            }
        }

        test("letters inside a word still find it") {
            withHeldBookDb { db ->
                db.add("book", "Foundling")

                db.search("undli") shouldContain "book"
            }
        }
    })

private fun ListenUpDatabase.repository() = SearchRepositoryImpl(searchDao(), seriesDao(), chapterDao(), imageStorage = mock())

private suspend fun ListenUpDatabase.search(
    typed: String,
    limit: Int = 20,
) = repository()
    .search(typed, types = [SearchHitType.BOOK], limit = limit)
    .shouldSucceed()
    .hits
    .map { it.id }

private suspend fun ListenUpDatabase.playable(
    typed: String,
    limit: Int,
) = repository().searchPlayableBooks(typed, limit).map { it.id }

private suspend fun ListenUpDatabase.toAdd(
    typed: String,
    limit: Int,
) = repository().searchBooksToAdd(typed, limit).map { it.bookId.value }

private suspend fun ListenUpDatabase.addPerson(
    id: String,
    name: String,
    about: String?,
) {
    contributorDao().upsert(
        ContributorEntity(
            id = ContributorId(id),
            name = name,
            description = about,
            imagePath = null,
            createdAt = Timestamp(1),
            updatedAt = Timestamp(1),
        ),
    )
    searchDao().insertContributorFts(id, name, sortName = null, aliases = null, description = about)
}

/** A shelf of invented books, all with the same [description]. */
private suspend fun ListenUpDatabase.crowd(description: String = "A quiet story.") {
    val first = ["Amber", "Hollow", "Silver", "Northern", "Broken", "Quiet", "Last", "Winter"]
    val second = ["Garden", "Signal", "Orchard", "Lantern", "Harbour", "Engine", "Letter"]
    repeat(CROWD) { index ->
        add(
            id = "crowd-$index",
            title = "${first[index % first.size]} ${second[index % second.size]} $index",
            series = "Volume Set ${index / 10}",
            author = "Writer ${index % 90}",
            description = description,
        )
    }
}

private suspend fun ListenUpDatabase.add(
    id: String,
    title: String,
    series: String? = null,
    author: String? = null,
    narrator: String? = null,
    description: String? = null,
) {
    bookDao().upsert(
        BookEntity(
            id = BookId(id),
            libraryId = LibraryId("library"),
            folderId = FolderId("folder"),
            title = title,
            totalDuration = 1_000,
            description = description,
            createdAt = Timestamp(1),
            updatedAt = Timestamp(1),
        ),
    )
    searchDao().insertBookFts(
        bookId = id,
        title = title,
        subtitle = null,
        description = description,
        author = author,
        narrator = narrator,
        seriesName = series,
        genres = null,
    )
}
