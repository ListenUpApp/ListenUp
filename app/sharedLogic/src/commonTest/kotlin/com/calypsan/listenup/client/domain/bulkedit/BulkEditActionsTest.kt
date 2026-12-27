package com.calypsan.listenup.client.domain.bulkedit

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Genre
import com.calypsan.listenup.client.domain.model.Mood
import com.calypsan.listenup.client.domain.model.Tag
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.GenreId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * The one pure function bulk editing is built on.
 *
 * Every property that keeps a bulk edit safe is decided here, not in the form: a field nobody
 * touched produces nothing, an instruction a book already satisfies produces nothing, and adding
 * never removes. Testing it at this level means the guarantees hold no matter what the UI does.
 */
class BulkEditActionsTest :
    FunSpec({

        fun book(
            publisher: String? = null,
            publishYear: Int? = null,
            language: String? = null,
            genres: List<Genre> = [],
            tags: List<Tag> = [],
            moods: List<Mood> = [],
            series: List<BookSeries> = [],
            contributors: List<BookContributor> = [],
            narratedByAi: Boolean = false,
        ) = BookDetail(
            id = BookId("b1"),
            libraryId = LibraryId("lib"),
            folderId = FolderId("folder"),
            title = "The Way of Kings",
            authors = [],
            narrators = [],
            duration = 1_000L,
            coverPath = null,
            addedAt = Timestamp(0L),
            updatedAt = Timestamp(0L),
            publisher = publisher,
            publishYear = publishYear,
            language = language,
            genres = genres,
            tags = tags,
            moods = moods,
            series = series,
            allContributors = contributors,
            narratedByAi = narratedByAi,
        )

        fun credit(
            name: String,
            role: String,
        ) = BookContributorInput(id = null, name = name, role = role, position = 0)

        fun genre(id: String) = Genre(id = id, name = id, slug = id, path = "/$id")

        test("no instructions produce no actions") {
            emptyList<BulkEdit>().actionsFor(book()).shouldBeEmpty()
        }

        test("a field the book already satisfies produces nothing") {
            // The dedupe that stops forty selected books becoming forty pointless outbox rows and
            // forty sync frames to every other device.
            val edits = [BulkEdit.SetPublisher("Tor")]

            edits.actionsFor(book(publisher = "Tor")).shouldBeEmpty()
        }

        test("a scalar that differs only in surrounding space is not a change") {
            [BulkEdit.SetPublisher(" Tor ")].actionsFor(book(publisher = "Tor")).shouldBeEmpty()
        }

        test("the last Set instruction wins") {
            val edits = [BulkEdit.SetPublisher("Gollancz"), BulkEdit.SetPublisher("Tor")]

            val update =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.Update>()
                    .patch
            withClue("a later instruction is the user correcting an earlier one") {
                update.publisher shouldBe "Tor"
            }
        }

        test("scalars merge into a single Update rather than three") {
            val edits =
                [
                    BulkEdit.SetPublisher("Tor"),
                    BulkEdit.SetPublishYear(2024),
                    BulkEdit.SetLanguage("en"),
                ]

            val actions = edits.actionsFor(book())

            actions.size shouldBe 1
            val patch = actions.single().shouldBeInstanceOf<BulkAction.Mutate>().mutation
            val update = patch.shouldBeInstanceOf<BookMutation.Update>().patch
            update.publisher shouldBe "Tor"
            update.publishYear shouldBe 2024
            update.language shouldBe "en"
        }

        test("only the scalars that actually differ reach the patch") {
            val edits = [BulkEdit.SetPublisher("Tor"), BulkEdit.SetPublishYear(2024)]

            val actions = edits.actionsFor(book(publisher = "Tor"))

            val update =
                actions
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.Update>()
                    .patch
            withClue("a value the book already has must not be restated") {
                update.publisher shouldBe null
            }
            update.publishYear shouldBe 2024
        }

        test("adding genres keeps the ones already there") {
            val edits = [BulkEdit.AddGenres([BookGenreInput(genreId = GenreId("grimdark"))])]

            val actions = edits.actionsFor(book(genres = [genre("epic-fantasy")]))

            val genres =
                actions
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetGenres>()
                    .genres
                    .map { it.genreId.value }
            withClue("union, not replace — the book's own classification must survive") {
                genres shouldContainExactly ["epic-fantasy", "grimdark"]
            }
        }

        test("a genre the book already has produces no action") {
            val edits = [BulkEdit.AddGenres([BookGenreInput(genreId = GenreId("epic-fantasy"))])]

            edits.actionsFor(book(genres = [genre("epic-fantasy")])).shouldBeEmpty()
        }

        test("a genre named twice across instructions is added once") {
            val edits =
                [
                    BulkEdit.AddGenres([BookGenreInput(genreId = GenreId("grimdark"))]),
                    BulkEdit.AddGenres([BookGenreInput(genreId = GenreId("grimdark"))]),
                ]

            val genres =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetGenres>()
                    .genres
            genres.map { it.genreId.value } shouldContainExactly ["grimdark"]
        }

        test("adding a series unions, and leaves sequence unset") {
            // The instruction carries a position on purpose: the planner must drop it, or forty
            // selected books all become "Book 1".
            val edits =
                [BulkEdit.AddToSeries(BookSeriesInput(id = null, name = "Stormlight", position = 1.0))]

            val actions =
                edits.actionsFor(
                    book(series = [BookSeries(seriesId = "s1", seriesName = "Cosmere", sequence = 3.0)]),
                )

            val series =
                actions
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetSeries>()
                    .series
            series.map { it.name } shouldContainExactly ["Cosmere", "Stormlight"]
            withClue("the existing membership keeps its number") {
                series.first { it.name == "Cosmere" }.position shouldBe 3.0
            }
            withClue("one value across forty books would make them all Book 1") {
                series.first { it.name == "Stormlight" }.position shouldBe null
            }
        }

        test("adding a series the book is already in produces no action") {
            val edits = [BulkEdit.AddToSeries(BookSeriesInput(id = null, name = "Cosmere"))]

            val existing = [BookSeries(seriesId = "s1", seriesName = "Cosmere", sequence = 3.0)]

            edits.actionsFor(book(series = existing)).shouldBeEmpty()
        }

        test("a series the book is already in, differing only in case, produces no action") {
            val edits = [BulkEdit.AddToSeries(BookSeriesInput(id = null, name = " cosmere "))]

            val existing = [BookSeries(seriesId = "s1", seriesName = "Cosmere", sequence = 3.0)]

            edits.actionsFor(book(series = existing)).shouldBeEmpty()
        }

        test("a series named twice across instructions is added once, first spelling winning") {
            val edits =
                [
                    BulkEdit.AddToSeries(BookSeriesInput(id = null, name = "Stormlight")),
                    BulkEdit.AddToSeries(BookSeriesInput(id = null, name = "Stormlight")),
                ]

            val series =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetSeries>()
                    .series
            series.map { it.name } shouldContainExactly ["Stormlight"]
        }

        test("adding contributors keeps existing credits and renumbers positions") {
            val edits =
                [
                    BulkEdit.AddContributors(
                        [BookContributorInput(id = null, name = "Kate Reading", role = "narrator", position = 0)],
                    ),
                ]

            val existing =
                [BookContributor(id = "c1", name = "Brandon Sanderson", roles = ["author"])]

            val contributors =
                edits
                    .actionsFor(book(contributors = existing))
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetContributors>()
                    .contributors

            contributors.map { it.name } shouldContainExactly ["Brandon Sanderson", "Kate Reading"]
            withClue("positions must be contiguous from zero or the server's ordering is wrong") {
                contributors.map { it.position } shouldContainExactly [0, 1]
            }
        }

        test("a narrator is not added to a book narrated by AI") {
            val edit = BulkEdit.AddContributors([credit("Kate Reading", " Narrator ")])

            [edit].actionsFor(book(narratedByAi = true)).shouldBeEmpty()
            edit.withholdsNarratorFrom(book(narratedByAi = true)) shouldBe true
            edit.withholdsNarratorFrom(book()) shouldBe false
        }

        test("an author still reaches a book narrated by AI when a narrator is added with them") {
            val edit = BulkEdit.AddContributors([credit("Jane Austen", "author"), credit("Kate Reading", "narrator")])

            [edit]
                .actionsFor(book(narratedByAi = true))
                .single()
                .shouldBeInstanceOf<BulkAction.Mutate>()
                .mutation
                .shouldBeInstanceOf<BookMutation.SetContributors>()
                .contributors
                .map { it.name } shouldContainExactly ["Jane Austen"]
        }

        test("a contributor already credited in that role produces no action") {
            val edits =
                [
                    BulkEdit.AddContributors(
                        [
                            BookContributorInput(
                                id = null,
                                name = "Brandon Sanderson",
                                role = "author",
                                position = 0,
                            ),
                        ],
                    ),
                ]

            val existing =
                [BookContributor(id = "c1", name = "Brandon Sanderson", roles = ["author"])]

            edits.actionsFor(book(contributors = existing)).shouldBeEmpty()
        }

        test("a credit that differs only in case or spacing produces no action") {
            // The junction key is (book, contributor, role) and roles are stored verbatim, so an
            // exact-match dedupe would persist a *second* credit for the same person.
            val edits =
                [
                    BulkEdit.AddContributors(
                        [
                            BookContributorInput(
                                id = null,
                                name = " Brandon Sanderson ",
                                role = "Author",
                                position = 0,
                            ),
                        ],
                    ),
                ]

            val existing =
                [BookContributor(id = "c1", name = "Brandon Sanderson", roles = ["author"])]

            edits.actionsFor(book(contributors = existing)).shouldBeEmpty()
        }

        test("the same person in a different role is a genuinely new credit") {
            val edits =
                [
                    BulkEdit.AddContributors(
                        [
                            BookContributorInput(
                                id = null,
                                name = "Brandon Sanderson",
                                role = "narrator",
                                position = 0,
                            ),
                        ],
                    ),
                ]

            val existing =
                [BookContributor(id = "c1", name = "Brandon Sanderson", roles = ["author"])]

            val contributors =
                edits
                    .actionsFor(book(contributors = existing))
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetContributors>()
                    .contributors
            withClue("the role is half the key — an author is not already a narrator") {
                contributors.map { it.role } shouldContainExactly ["author", "narrator"]
            }
        }

        test("a new credit is emitted with the canonical lowercase role") {
            val edits =
                [
                    BulkEdit.AddContributors(
                        [BookContributorInput(id = null, name = "Kate Reading", role = " Narrator ", position = 0)],
                    ),
                ]

            val contributors =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetContributors>()
                    .contributors
            withClue("the single-book path writes ContributorRole.apiValue; bulk must agree") {
                contributors.single().role shouldBe "narrator"
            }
        }

        test("a contributor named twice across instructions is credited once") {
            val kate = BookContributorInput(id = null, name = "Kate Reading", role = "narrator", position = 0)
            val edits =
                [
                    BulkEdit.AddContributors([kate, kate]),
                    BulkEdit.AddContributors([kate]),
                ]

            val contributors =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetContributors>()
                    .contributors
            contributors.map { it.name } shouldContainExactly ["Kate Reading"]
        }

        test("tags and moods become their own actions, one per name") {
            val edits =
                [
                    BulkEdit.AddTags(["Found Family", "Grimdark"]),
                    BulkEdit.AddMoods(["Bleak"]),
                ]

            val actions = edits.actionsFor(book())

            actions.filterIsInstance<BulkAction.AddTag>().map { it.name } shouldContainExactly
                ["Found Family", "Grimdark"]
            actions.filterIsInstance<BulkAction.AddMood>().map { it.name } shouldContainExactly ["Bleak"]
        }

        test("a tag is carried as the display name the user read, not as its slug") {
            // addTagToBook slugifies server-side. Handing it a slug names any newly-created tag
            // "found-family" — permanently, for everyone, on every device.
            val edits = [BulkEdit.AddTags(["  Found Family  "])]

            val tag = edits.actionsFor(book()).filterIsInstance<BulkAction.AddTag>().single()
            withClue("trimmed so the padding cannot become part of the created tag's name, and never lowercased") {
                tag.name shouldBe "Found Family"
            }
        }

        test("a tag the book already carries under that slug produces no action") {
            // The book holds "Found Family"/"found-family"; the picker offers the display name. If
            // the dedupe compared only the slug, the instruction would look new and re-add a tag the
            // user can already see on the book.
            val edits = [BulkEdit.AddTags(["Found Family"])]

            val existing = [Tag(id = "t1", name = "Found Family", slug = "found-family")]

            edits.actionsFor(book(tags = existing)).shouldBeEmpty()
        }

        test("a tag named by its slug is still recognised as already carried") {
            val edits = [BulkEdit.AddTags(["found-family"])]

            val existing = [Tag(id = "t1", name = "Found Family", slug = "found-family")]

            edits.actionsFor(book(tags = existing)).shouldBeEmpty()
        }

        test("a mood the book already carries produces no action, by name or by slug") {
            val existing = [Mood(id = "m1", name = "Bleak", slug = "bleak")]

            [BulkEdit.AddMoods(["Bleak"])].actionsFor(book(moods = existing)).shouldBeEmpty()
            [BulkEdit.AddMoods(["bleak"])].actionsFor(book(moods = existing)).shouldBeEmpty()
        }

        test("a name given twice, within or across instructions, becomes one action") {
            val edits =
                [
                    BulkEdit.AddTags(["Grimdark", "grimdark"]),
                    BulkEdit.AddTags([" Grimdark "]),
                    BulkEdit.AddMoods(["Bleak", "bleak"]),
                    BulkEdit.AddMoods(["Bleak"]),
                ]

            val actions = edits.actionsFor(book())

            actions.filterIsInstance<BulkAction.AddTag>().map { it.name } shouldContainExactly ["Grimdark"]
            actions.filterIsInstance<BulkAction.AddMood>().map { it.name } shouldContainExactly ["Bleak"]
        }

        test("an Add instruction with nothing to add is rejected, and names the empty list") {
            shouldThrow<IllegalArgumentException> { BulkEdit.AddTags([]) }
                .message
                .orEmpty() shouldContain "names"
            shouldThrow<IllegalArgumentException> { BulkEdit.AddGenres([]) }
                .message
                .orEmpty() shouldContain "genres"
            shouldThrow<IllegalArgumentException> { BulkEdit.AddContributors([]) }
                .message
                .orEmpty() shouldContain "contributors"
        }

        test("a year outside the supported range is rejected where it is written, not where it lands") {
            shouldThrow<IllegalArgumentException> { BulkEdit.SetPublishYear(BookUpdate.MAX_YEAR + 1) }
            shouldThrow<IllegalArgumentException> { BulkEdit.SetPublishYear(BookUpdate.MIN_YEAR - 1) }
        }

        test("a blank scalar is rejected — clearing a field has no expression in this pass") {
            shouldThrow<IllegalArgumentException> { BulkEdit.SetPublisher("") }
            shouldThrow<IllegalArgumentException> { BulkEdit.SetPublisher("   ") }
            shouldThrow<IllegalArgumentException> { BulkEdit.SetLanguage("") }
        }

        test("an over-long scalar is rejected, so planning cannot throw mid-preview") {
            shouldThrow<IllegalArgumentException> {
                BulkEdit.SetPublisher("x".repeat(BookUpdate.MAX_PUBLISHER + 1))
            }
            shouldThrow<IllegalArgumentException> {
                BulkEdit.SetLanguage("x".repeat(BookUpdate.MAX_LANGUAGE + 1))
            }
        }
        test("a new name is written trimmed, not with the padding the picker handed over") {
            // dedupKey() already trims for the comparison, so " Kate Reading " is correctly seen as
            // absent. What follows is the write — and creating the contributor row with the padding
            // intact would mint a second, visually identical person the next dedupe cannot match.
            val edits =
                [
                    BulkEdit.AddContributors(
                        [BookContributorInput(id = null, name = "  Kate Reading  ", role = "narrator", position = 0)],
                    ),
                ]

            val contributors =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetContributors>()
                    .contributors

            contributors.map { it.name } shouldContainExactly ["Kate Reading"]
        }

        test("a new series name is written trimmed too") {
            val edits = [BulkEdit.AddToSeries(BookSeriesInput(id = null, name = "  Stormlight  "))]

            val series =
                edits
                    .actionsFor(book())
                    .single()
                    .shouldBeInstanceOf<BulkAction.Mutate>()
                    .mutation
                    .shouldBeInstanceOf<BookMutation.SetSeries>()
                    .series

            series.map { it.name } shouldContainExactly ["Stormlight"]
        }
    })
