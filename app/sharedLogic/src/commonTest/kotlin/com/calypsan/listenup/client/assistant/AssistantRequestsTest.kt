package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MAX
import com.calypsan.listenup.client.playback.PLAYBACK_SPEED_MIN
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import io.kotest.core.spec.style.FunSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class AssistantRequestsTest :
    FunSpec({
        val playing = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Playing, isEngineBound = true)
        val restored = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Restored, isEngineBound = false)
        val chapters = [chapter("Prologue"), chapter("One"), chapter("Epilogue")]

        // ── sleep timer ──────────────────────────────────────────────────────────────────────────────

        test("a timer in minutes is that many minutes") {
            AssistantRequests.sleepTimer(45, null, playing, chapters) shouldBe
                AppResult.Success(SleepTimerMode.Duration(45))
        }

        test("until the end of the chapter is the end-of-chapter timer") {
            AssistantRequests.sleepTimer(null, true, playing, chapters) shouldBe
                AppResult.Success(SleepTimerMode.EndOfChapter)
        }

        test("minutes from 1 to 720 are taken, the app's own custom range") {
            AssistantRequests.sleepTimer(1, false, playing, chapters) shouldBe AppResult.Success(SleepTimerMode.Duration(1))
            AssistantRequests.sleepTimer(720, null, playing, chapters) shouldBe
                AppResult.Success(SleepTimerMode.Duration(720))
        }

        test("minutes outside 1 to 720 are refused, not clamped") {
            [0, 721, -5].forAll { minutes ->
                AssistantRequests.sleepTimer(minutes, null, playing, chapters).refusal() shouldBe
                    ValidationError(message = "The minutes must be from 1 to 720.", field = "minutes")
            }
        }

        test("both minutes and the end of the chapter, or neither, is refused") {
            AssistantRequests.sleepTimer(30, true, playing, chapters).refusal().shouldBeInstanceOf<ValidationError>()
            AssistantRequests.sleepTimer(null, null, playing, chapters).refusal().shouldBeInstanceOf<ValidationError>()
            AssistantRequests.sleepTimer(null, false, playing, chapters).refusal().shouldBeInstanceOf<ValidationError>()
        }

        test("the end of the chapter is refused on a book with no chapters, where it would never come; minutes are not") {
            AssistantRequests.sleepTimer(null, true, playing, []).refusal().shouldBeInstanceOf<PlaybackError.NoChapters>()
            AssistantRequests.sleepTimer(30, null, playing, []) shouldBe AppResult.Success(SleepTimerMode.Duration(30))
        }

        test("with nothing loaded there is no timer to set") {
            AssistantRequests.sleepTimer(30, null, null, chapters).refusal().shouldBeInstanceOf<PlaybackError.NothingLoaded>()
        }

        // ── speed ────────────────────────────────────────────────────────────────────────────────────

        test("a speed in range is the loaded book's new speed") {
            AssistantRequests.playbackSpeed(1.5f, playing) shouldBe
                AppResult.Success(ValidatedSpeed(bookId = BookId("b1"), speed = 1.5f))
        }

        test("the range's ends, 0.5 and 3.0, are taken") {
            AssistantRequests.playbackSpeed(0.5f, playing).shouldBeInstanceOf<AppResult.Success<ValidatedSpeed>>()
            AssistantRequests.playbackSpeed(3.0f, playing).shouldBeInstanceOf<AppResult.Success<ValidatedSpeed>>()
        }

        test("the refusal's words name the app's own speed range") {
            PLAYBACK_SPEED_MIN shouldBe 0.5f
            PLAYBACK_SPEED_MAX shouldBe 3.0f
        }

        test("the refusal's range is written from the player's own bounds, as every surface spells a speed") {
            speedOutOfRange(0.25f, 4f) shouldBe
                ValidationError(message = "The speed must be from 0.25 to 4.0.", field = "speed")
        }

        test("a speed outside 0.5 to 3.0, not a number, or infinite is refused, never clamped") {
            [0.49f, 3.01f, 0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY].forAll { speed ->
                AssistantRequests.playbackSpeed(speed, playing).refusal() shouldBe
                    ValidationError(message = "The speed must be from 0.5 to 3.0.", field = "speed")
            }
        }

        test("a book not started since the app opened has no speed to change yet, and nothing loaded has none at all") {
            AssistantRequests.playbackSpeed(1.5f, restored).refusal().shouldBeInstanceOf<PlaybackError.NotStarted>()
            AssistantRequests.playbackSpeed(1.5f, null).refusal().shouldBeInstanceOf<PlaybackError.NothingLoaded>()
        }

        // ── chapter ──────────────────────────────────────────────────────────────────────────────────

        test("chapter numbers count from 1, so chapter 1 is the first") {
            AssistantRequests.chapter(1, playing, chapters, positionMs = 0L) shouldBe
                AppResult.Success(
                    ValidatedChapter(bookId = BookId("b1"), number = 1, chapter = chapters[0], chapterCount = 3),
                )
        }

        test("the last chapter is the chapter count") {
            val last =
                AssistantRequests.chapter(3, playing, chapters, positionMs = 0L).shouldBeInstanceOf<AppResult.Success<ValidatedChapter>>()
            last.data.chapter shouldBe chapters[2]
            last.data.number shouldBe 3
        }

        test("a chapter number below 1 or past the last is refused") {
            [0, 4, -1].forAll { number ->
                AssistantRequests.chapter(number, playing, chapters, positionMs = 0L).refusal() shouldBe
                    ValidationError(message = "The chapter number must be from 1 to 3.", field = "chapterNumber")
            }
        }

        test("the number is the one the app shows: a chapter shown as its part's header is passed over") {
            val marked = [chapter("Credits"), partOpener("Part One"), chapter("Harbour"), chapter("Tide")]

            val third = AssistantRequests.chapter(3, playing, marked, positionMs = 0L)
            third shouldBe
                AppResult.Success(ValidatedChapter(BookId("b1"), number = 3, chapter = marked[3], chapterCount = 3))
            AssistantRequests.chapter(4, playing, marked, positionMs = 0L).refusal() shouldBe
                ValidationError(message = "The chapter number must be from 1 to 3.", field = "chapterNumber")
        }

        test("in several books in one, it is the chapter of the book the playhead is in") {
            val books =
                [
                    chapter("Harbour").copy(bookTitle = "The First Tale"),
                    chapter("Tide").copy(startTime = 100L),
                    chapter("Shore").copy(startTime = 200L, bookTitle = "The Second Tale"),
                ]

            fun first(positionMs: Long) =
                AssistantRequests
                    .chapter(1, playing, books, positionMs)
                    .shouldBeInstanceOf<AppResult.Success<ValidatedChapter>>()
                    .data

            first(positionMs = 150L).chapter shouldBe books[0]
            first(positionMs = 150L).chapterCount shouldBe 2
            first(positionMs = 250L).chapter shouldBe books[2]
        }

        test("a book whose every chapter is shown as a part's header has no numbered chapter to go to") {
            AssistantRequests
                .chapter(1, playing, [partOpener("Part One"), partOpener("Part Two")], positionMs = 0L)
                .refusal()
                .shouldBeInstanceOf<PlaybackError.NoChapters>()
        }

        test("a book with no chapters, or nothing loaded, has no chapter to go to") {
            AssistantRequests.chapter(1, playing, [], positionMs = 0L).refusal().shouldBeInstanceOf<PlaybackError.NoChapters>()
            AssistantRequests.chapter(1, null, [], positionMs = 0L).refusal().shouldBeInstanceOf<PlaybackError.NothingLoaded>()
        }

        test("a finished book, restored or held, has no chapter to move to: moving its playhead would play it again") {
            val finishedRestored = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Finished, isEngineBound = false)
            val finishedHeld = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Finished, isEngineBound = true)

            [finishedRestored, finishedHeld].forAll { finished ->
                AssistantRequests.chapter(2, finished, chapters, positionMs = 0L).refusal().shouldBeInstanceOf<PlaybackError.BookFinished>()
            }
        }

        // ── continue listening, search and ids ───────────────────────────────────────────────────────

        test("no limit lists 5, and a limit from 1 to 20 is taken") {
            AssistantRequests.continueListeningLimit(null) shouldBe AppResult.Success(5)
            AssistantRequests.continueListeningLimit(1) shouldBe AppResult.Success(1)
            AssistantRequests.continueListeningLimit(20) shouldBe AppResult.Success(20)
        }

        test("a limit outside 1 to 20 is refused") {
            [0, 21, -3].forAll { limit ->
                AssistantRequests.continueListeningLimit(limit).refusal() shouldBe
                    ValidationError(message = "The limit must be from 1 to 20.", field = "limit")
            }
        }

        test("a search is for its words, trimmed, and a blank one is refused") {
            AssistantRequests.searchQuery("  dune  ") shouldBe AppResult.Success("dune")
            AssistantRequests.searchQuery("   ").refusal().shouldBeInstanceOf<ValidationError>()
        }

        test("an id names its book or shelf, and a blank one is refused") {
            AssistantRequests.bookId("b1") shouldBe AppResult.Success(BookId("b1"))
            AssistantRequests.shelfId("s1") shouldBe AppResult.Success(ShelfId("s1"))
            AssistantRequests.bookId(" ").refusal().shouldBeInstanceOf<ValidationError>()
            AssistantRequests.shelfId("").refusal().shouldBeInstanceOf<ValidationError>()
        }

        test("every refusal says why in a sentence a person can read") {
            [
                AssistantRequests.sleepTimer(0, null, playing, chapters),
                AssistantRequests.playbackSpeed(9f, playing),
                AssistantRequests.playbackSpeed(1f, restored),
                AssistantRequests.chapter(1, null, [], positionMs = 0L),
                AssistantRequests.chapter(1, playing, [], positionMs = 0L),
                AssistantRequests.searchQuery(""),
            ].forAll { it.refusal().message.endsWith(".") shouldBe true }
        }
    })

private fun AppResult<*>.refusal(): AppError = shouldBeInstanceOf<AppResult.Failure>().error

private fun chapter(title: String): Chapter = Chapter(id = title, title = title, duration = 60_000L, startTime = 0L)

/** A chapter with the name of the part it opens. */
private fun partOpener(title: String): Chapter = chapter(title).copy(partTitle = title)
