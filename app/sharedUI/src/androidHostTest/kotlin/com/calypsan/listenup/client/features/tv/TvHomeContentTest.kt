package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.features.home.finishedSlot
import com.calypsan.listenup.client.features.home.fourShelves
import com.calypsan.listenup.client.features.home.homeReady
import com.calypsan.listenup.client.features.home.nextBook
import com.calypsan.listenup.client.features.home.nothingSlot
import com.calypsan.listenup.client.features.home.readyItem
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.features.home.upNextCard
import com.calypsan.listenup.client.features.home.welcomeSlot
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.discover.DiscoverBooksUiState
import com.calypsan.listenup.client.presentation.discover.RecentlyAddedUiState
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeUiState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/** What a television's Home shows, whatever is going on. */
class TvHomeContentTest :
    FunSpec({
        val inProgress = [readyItem("a"), readyItem("b")]

        fun loaded(
            id: String,
            isPlaying: Boolean,
            isOver: Boolean = false,
        ) = TvLoadedBook(
            book = TvBook(id = id, title = id, authors = null, coverPath = null, coverHash = null),
            isPlaying = isPlaying,
            isOver = isOver,
        )

        fun books(sources: TvHomeSources) = tvHomeContent(sources).shouldBeInstanceOf<TvHomeContent.Books>()

        fun TvHomeContent.Books.reelIds() = reel?.books.orEmpty().map { it.book.id }

        fun TvHomeContent.Books.firstNote() = reel?.run { books.first().note }

        test("the books in progress come first, and OK plays them") {
            val content = books(sources(homeReady(HomeSlot.Absent, inProgress)))
            content.reel?.kind shouldBe TvReel.Kind.ContinueListening
            content.reelIds() shouldContainExactly ["a", "b"]
            content.firstNote() shouldBe TvNote.NarratedBy("N. Reader")
        }

        test("a book an AI voice reads says so") {
            val item = readyItem("a").run { copy(book = book.copy(narratorNames = null, narratedByAi = true)) }
            books(sources(homeReady(HomeSlot.Absent, [item]))).firstNote() shouldBe TvNote.NarratedByAi
        }

        test("a story in progress is itself, and not its book") {
            val story = BookPartInProgress(BookPart("bell", "The Ferryman's Bell"), percent = 45, remainingMs = 5_940_000L)
            val item = readyItem("a").run { copy(book = book.copy(part = story)) }
            val shown =
                books(sources(homeReady(HomeSlot.Absent, [item])))
                    .reel
                    .shouldNotBeNull()
                    .books
                    .single()
            shown.book.name shouldBe "The Ferryman's Bell"
            shown.book.title shouldBe item.book.title
            shown.place shouldBe TvReelBook.Place(progress = 0.45f, leftMs = 5_940_000L)
        }

        test("a book still on its way has no place") {
            val items = inProgress + ContinueListeningItem.Loading("c")
            books(sources(homeReady(HomeSlot.Absent, items))).reelIds() shouldContainExactly ["a", "b"]
        }

        test("the book in the player says whether it plays") {
            val home = homeReady(HomeSlot.Absent, inProgress)
            books(sources(home, loaded = loaded("a", isPlaying = true))).firstNote() shouldBe TvNote.NowPlaying
            books(sources(home, loaded = loaded("a", isPlaying = false))).firstNote() shouldBe TvNote.Paused
        }

        test("a book that plays is there even when it no longer counts as in progress") {
            // Its closing credits, say: the server calls it finished, and it can still be heard.
            val content = books(sources(homeReady(HomeSlot.Absent, inProgress), loaded = loaded("z", isPlaying = true)))
            content.reelIds() shouldContainExactly ["z", "a", "b"]
            content.firstNote() shouldBe TvNote.NowPlaying
            books(sources(homeReady(HomeSlot.Absent, []), loaded = loaded("z", isPlaying = true))).reel?.kind shouldBe
                TvReel.Kind.ContinueListening
        }

        test("and stays when it is paused, until it is over") {
            val home = homeReady(HomeSlot.Absent, inProgress)
            val paused = books(sources(home, loaded = loaded("z", isPlaying = false)))
            paused.reelIds() shouldContainExactly ["z", "a", "b"]
            paused.firstNote() shouldBe TvNote.Paused
            books(sources(home, loaded = loaded("z", isPlaying = false, isOver = true)))
                .reelIds() shouldContainExactly ["a", "b"]

            val alone = books(sources(homeReady(HomeSlot.Absent, []), loaded = loaded("z", isPlaying = false)))
            alone.reel?.kind shouldBe TvReel.Kind.ContinueListening
        }

        test("paused without the server, it needs a connection like any other") {
            val home = homeReady(HomeSlot.Absent, inProgress, connectivity = HomeConnectivity.ServerUnreachable)
            books(sources(home, loaded = loaded("z", isPlaying = false))).firstNote() shouldBe TvNote.NeedsConnection
        }

        test("only a book that finished, or left the library, is over") {
            PlayerPhase.Finished.isOver shouldBe true
            PlayerPhase.Unavailable(PlaybackError.NoLongerAvailable()).isOver shouldBe true
            listOf(PlayerPhase.Playing, PlayerPhase.Paused, PlayerPhase.Buffering, PlayerPhase.Restored).forEach {
                it.isOver shouldBe false
            }
        }

        test("a book that buffers is listened to as much as one that plays") {
            listOf(PlayerPhase.Playing, PlayerPhase.Buffering, PlayerPhase.Reconnecting, PlayerPhase.SleepFading).forEach {
                it.isListening shouldBe true
            }
            listOf(PlayerPhase.Paused, PlayerPhase.Restored, PlayerPhase.Finished).forEach { it.isListening shouldBe false }
        }

        test("without the server a book needs a connection, unless it still plays") {
            val home = homeReady(HomeSlot.Absent, inProgress, connectivity = HomeConnectivity.ServerUnreachable)
            val content = books(sources(home, loaded = loaded("a", isPlaying = true)))
            content.notice shouldBe TvNotice.ServerUnreachable
            content.reel?.run { books.map { it.note } } shouldBe [TvNote.NowPlaying, TvNote.NeedsConnection]
        }

        test("offline says offline") {
            val home = homeReady(HomeSlot.Absent, inProgress, connectivity = HomeConnectivity.Offline)
            books(sources(home)).notice shouldBe TvNotice.Offline
        }

        test("after a finished book the next in its series takes the first place") {
            val content = books(sources(homeReady(finishedSlot(), inProgress)))
            content.reel?.kind shouldBe TvReel.Kind.ContinueListening
            content.reelIds() shouldContainExactly ["wor", "a", "b"]
            content.firstNote() shouldBe TvNote.NextIn("Stormlight Archive", "The Way of Kings")
        }

        test("a next book already started keeps the place its progress gives it") {
            val content = books(sources(homeReady(finishedSlot(next = nextBook(id = "b")), inProgress)))
            content.reelIds() shouldContainExactly ["a", "b"]
        }

        fun story(name: String) = BookPartInProgress(BookPart("other", name), percent = 45, remainingMs = 5_940_000L)

        test("a story that is next is there though another part of its book is in progress") {
            val started = readyItem("low-water").run { copy(book = book.copy(part = story("Salt Road"))) }
            val content = books(sources(homeReady(finishedSlot(next = storyAsNext()), [started])))
            content.reel?.run { books.map { it.book.name } } shouldBe ["The Ferryman's Bell", "Salt Road"]
            content.reel?.run { books.map { it.book.key }.distinct().size } shouldBe 2
            content.firstNote() shouldBe TvNote.NextIn("Ultimate Read Order", "The Way of Kings")
        }

        test("and though its book is in the player as something else") {
            val home = homeReady(finishedSlot(next = storyAsNext()), [])
            books(sources(home, loaded = loaded("low-water", isPlaying = true)))
                .reel
                ?.run { books.map { it.book.name } } shouldBe ["low-water", "The Ferryman's Bell"]
        }

        test("a story that is next and already started keeps the place its progress gives it") {
            val started = readyItem("low-water").run { copy(book = book.copy(part = story("The Ferryman's Bell"))) }
            books(sources(homeReady(finishedSlot(next = storyAsNext()), [readyItem("a"), started])))
                .reelIds() shouldContainExactly ["a", "low-water"]
        }

        test("a story is up next though its book is in the large place") {
            val next = upNextCard(title = "Book a", story = "The Ferryman's Bell").copy(bookId = "a")
            val rows = books(sources(homeReady(HomeSlot.Absent, inProgress, upNext = [next]))).rows
            rows.filterIsInstance<TvRow.Books>().single().run { books.map { it.name } } shouldBe ["The Ferryman's Bell"]
        }

        test("with nothing started it offers books to begin, a followed series first") {
            val fresh = DiscoverBooksUiState.Ready([freshBook("x"), freshBook("wor")])
            val content = books(sources(homeReady(nothingSlot(), []), fresh = fresh))
            content.reel?.kind shouldBe TvReel.Kind.SomethingNew
            content.reelIds() shouldContainExactly ["wor", "x"]
        }

        test("the book they just had is not offered as one they haven't started") {
            val fresh = DiscoverBooksUiState.Ready([freshBook("x"), freshBook("y")])
            val finished = loaded("x", isPlaying = false, isOver = true)
            books(sources(homeReady(nothingSlot(null), []), fresh = fresh, loaded = finished))
                .reelIds() shouldContainExactly ["y"]
        }

        test("the large place holds ten books at most") {
            val many = (1..14).map { readyItem("$it") }
            books(sources(homeReady(HomeSlot.Absent, many))).reelIds().size shouldBe 10
        }

        test("rows keep their order, and an empty one is not there") {
            val home = homeReady(HomeSlot.Absent, inProgress, shelves = fourShelves(), upNext = [upNextCard()])
            val recent = RecentlyAddedUiState.Ready([recentBook("r")])
            books(sources(home, recent = recent, others = others(listener("Theo", "t")))).rows.map { it.kind } shouldContainExactly
                [TvRow.Kind.UpNext, TvRow.Kind.RecentlyAdded, TvRow.Kind.Shelves, TvRow.Kind.Others]
            books(sources(homeReady(HomeSlot.Absent, inProgress))).rows shouldBe []
        }

        test("a book in the large place isn't up next as well") {
            val home = homeReady(finishedSlot(next = nextBook(id = "next-in-ultimate")), [], upNext = [upNextCard()])
            books(sources(home)).rows shouldBe []
        }

        test("a library still arriving shows what is there so far, until something is in progress") {
            val recent = RecentlyAddedUiState.Ready([recentBook("r")])
            val arriving = homeReady(HomeSlot.FirstSync, [], isLibraryArriving = true)
            val content = tvHomeContent(sources(arriving, recent = recent)).shouldBeInstanceOf<TvHomeContent.Arriving>()
            content.soFar?.run { books.map { it.id } } shouldBe ["r"]
            books(sources(homeReady(HomeSlot.Absent, inProgress, isLibraryArriving = true), recent = recent))
        }

        test("covers stay where they are while a library arrives, and new ones come after them") {
            fun soFar(
                shown: List<TvBook>,
                vararg recent: String,
            ): List<TvBook> {
                val arriving = homeReady(HomeSlot.FirstSync, [], isLibraryArriving = true)
                val newest = RecentlyAddedUiState.Ready(recent.map(::recentBook))
                return tvHomeContent(sources(arriving, recent = newest).copy(shownSoFar = shown))
                    .shouldBeInstanceOf<TvHomeContent.Arriving>()
                    .soFar
                    ?.books
                    .orEmpty()
            }

            val first = soFar([], "b", "a")
            val second = soFar(first, "d", "c", "b")
            second.map { it.id } shouldBe ["b", "a", "d", "c"]
            soFar(second, *Array(10) { "later $it" }).map { it.id }.run {
                size shouldBe 10
                take(4) shouldBe ["b", "a", "d", "c"]
            }
        }

        test("an empty library says so") {
            tvHomeContent(sources(homeReady(welcomeSlot(covers = 0), []))) shouldBe TvHomeContent.Empty
        }

        test("a library with every book started and none in progress still has its rows") {
            val recent = RecentlyAddedUiState.Ready([recentBook("r")])
            val content = books(sources(homeReady(nothingSlot(null), []), DiscoverBooksUiState.AllStarted, recent))
            content.reel shouldBe null
            content.rows.map { it.kind } shouldContainExactly [TvRow.Kind.RecentlyAdded]
        }

        test("it waits for the books to begin rather than call the library empty") {
            tvHomeContent(sources(homeReady(welcomeSlot(), []), fresh = DiscoverBooksUiState.Loading)) shouldBe
                TvHomeContent.Loading
            tvHomeContent(sources(HomeUiState.Loading)) shouldBe TvHomeContent.Loading
        }

        test("when only the books in progress can't be read, the rest stays") {
            val home = homeReady(HomeSlot.Absent, [], continueListeningError = InternalError())
            val content = books(sources(home, recent = RecentlyAddedUiState.Ready([recentBook("r")])))
            content.notice shouldBe TvNotice.ListeningNotLoaded
            content.rows.map { it.kind } shouldContainExactly [TvRow.Kind.RecentlyAdded]
        }
    })
