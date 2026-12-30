package com.calypsan.listenup.client.presentation.home

import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.Reachability
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private const val NOW = 1_800_000_000_000L
private const val HOUR = 3_600_000L

class HomeSlotRulesTest :
    FunSpec({
        context("precedence (spec §2.2)") {
            test("nothing loaded and a book in progress: no slot, Continue listening lists them (no Resume hero)") {
                slotKindFor(inputs(cl = [ready("a"), ready("b")], hasHistory = true)) shouldBe SlotKind.Absent
            }

            test("nothing loaded, nothing in progress, but history: NothingInProgress") {
                slotKindFor(inputs(hasHistory = true)) shouldBe SlotKind.NothingInProgress
            }

            test("nothing loaded and no history at all: NewListener") {
                slotKindFor(inputs()) shouldBe SlotKind.NewListener
            }

            test("a loaded book: Absent, though others are in progress") {
                slotKindFor(inputs(loaded = loaded("a"), cl = [ready("a"), ready("b")], hasHistory = true)) shouldBe
                    SlotKind.Absent
            }

            test("a just-finished book wins over a loaded book") {
                slotKindFor(inputs(loaded = loaded("x"), justFinished = "done", hasHistory = true)) shouldBe
                    SlotKind.JustFinished("done")
            }

            test("a just-finished book wins over books in progress") {
                slotKindFor(inputs(cl = [ready("a")], justFinished = "done", hasHistory = true)) shouldBe
                    SlotKind.JustFinished("done")
            }

            test("a loaded finished book with nothing else in progress: Absent") {
                slotKindFor(inputs(loaded = loaded("a", isFinished = true), hasHistory = true)) shouldBe SlotKind.Absent
            }

            test("first sync with nothing loaded and nothing yet: FirstSync, ahead of a just-finished card") {
                slotKindFor(inputs(justFinished = "done", building = true)) shouldBe SlotKind.FirstSync
            }

            test("first sync whose most recent book is still arriving: FirstSync") {
                slotKindFor(inputs(cl = [loading("a"), ready("b")], building = true, hasHistory = true)) shouldBe
                    SlotKind.FirstSync
            }

            test("first sync once a ready book leads: no slot, the list shows it") {
                slotKindFor(inputs(cl = [ready("a")], building = true, hasHistory = true)) shouldBe SlotKind.Absent
            }

            test("first sync with a book loaded: Absent, not FirstSync") {
                slotKindFor(inputs(loaded = loaded("a"), building = true)) shouldBe SlotKind.Absent
            }

            test("after first sync a leading book still arriving is no reason for a slot: a ready one is in progress") {
                slotKindFor(inputs(cl = [loading("a"), ready("b")], hasHistory = true)) shouldBe SlotKind.Absent
            }
        }

        context("the just-finished pick (spec §2.2 row 2)") {
            test("71 hours after the finish it shows; 73 hours after, it does not") {
                justFinishedBookId([finished("a", hoursAgo = 71)], emptySet(), emptyMap(), null, NOW) shouldBe "a"
                justFinishedBookId([finished("a", hoursAgo = 73)], emptySet(), emptyMap(), null, NOW).shouldBeNull()
            }

            test("a dismissal at or after the finish hides it; one from an earlier read does not") {
                val finishedAt = NOW - 2 * HOUR
                justFinishedBookId([finished("a", 2, dismissedAtMs = finishedAt)], emptySet(), emptyMap(), null, NOW)
                    .shouldBeNull()
                justFinishedBookId([finished("a", 2, dismissedAtMs = finishedAt - 1)], emptySet(), emptyMap(), null, NOW) shouldBe
                    "a"
            }

            test("a dismissal made here this visit hides it before Room says so") {
                justFinishedBookId([finished("a", 2)], emptySet(), mapOf("a" to NOW - 2 * HOUR), null, NOW).shouldBeNull()
            }

            test("a dismissal made here for an earlier finish does not hide a re-read") {
                justFinishedBookId([finished("a", 2)], emptySet(), mapOf("a" to NOW - 100 * HOUR), null, NOW) shouldBe "a"
            }

            test("another book played after the finish means the reader moved on; one played before does not") {
                val after = position("b", lastPlayedAtMs = NOW - 1 * HOUR)
                val before = position("b", lastPlayedAtMs = NOW - 3 * HOUR)
                justFinishedBookId([finished("a", 2), after], emptySet(), emptyMap(), null, NOW).shouldBeNull()
                justFinishedBookId([finished("a", 2), before], emptySet(), emptyMap(), null, NOW) shouldBe "a"
            }

            test("a book this visit watched being loaded after the finish means the reader moved on (C10)") {
                justFinishedBookId([finished("a", 2)], emptySet(), emptyMap(), FreshLoad("b", NOW), NOW).shouldBeNull()
            }

            test("loading the finished book itself, or a load from before the finish, is not moving on") {
                justFinishedBookId([finished("a", 2)], emptySet(), emptyMap(), FreshLoad("a", NOW), NOW) shouldBe "a"
                justFinishedBookId([finished("a", 2)], emptySet(), emptyMap(), FreshLoad("b", NOW - 3 * HOUR), NOW) shouldBe
                    "a"
            }

            test("a legacy row with no lastPlayedAt never counts as moving on") {
                val legacy = position("b", lastPlayedAtMs = null).copy(updatedAtMs = NOW)
                justFinishedBookId([finished("a", 2), legacy], emptySet(), emptyMap(), null, NOW) shouldBe "a"
            }

            test("a held book never gets a card") {
                justFinishedBookId([finished("a", 2)], setOf("a"), emptyMap(), null, NOW).shouldBeNull()
            }

            test("the newest finish wins") {
                justFinishedBookId([finished("old", 30), finished("new", 5)], emptySet(), emptyMap(), null, NOW) shouldBe "new"
            }
        }

        context("the latch (spec §2.1)") {
            val point = DecisionPoint(runs = 0, loaded = LoadedKey.NothingLoaded)

            test("the first decision takes the fresh kind") {
                latch(null, point, SlotKind.JustFinished("a")) shouldBe LatchedSlot(point, SlotKind.JustFinished("a"))
            }

            test("a position tick, a sync landing or the 72-hour expiry does not change the kind") {
                val held = LatchedSlot(point, SlotKind.JustFinished("a"))
                latch(held, point, SlotKind.Absent) shouldBe held
                latch(held, point, SlotKind.NothingInProgress) shouldBe held
            }

            test("a refresh or a dismissal (a new run) re-decides") {
                val held = LatchedSlot(point, SlotKind.JustFinished("a"))
                val next = point.copy(runs = 1)
                latch(held, next, SlotKind.Absent) shouldBe LatchedSlot(next, SlotKind.Absent)
            }

            test("a loaded-book change re-decides") {
                val held = LatchedSlot(point, SlotKind.JustFinished("a"))
                val next = point.copy(loaded = LoadedKey.Loaded("a", isFinished = false))
                latch(held, next, SlotKind.Absent) shouldBe LatchedSlot(next, SlotKind.Absent)
            }

            test("play and pause are not loaded-book changes (P-R6)") {
                LoadedBook.Loaded("a", isPlaying = true, isFinished = false).toKey() shouldBe
                    LoadedBook.Loaded("a", isPlaying = false, isFinished = false).toKey()
            }

            test("finishing the loaded book is a loaded-book change") {
                (
                    LoadedBook.Loaded("a", isPlaying = false, isFinished = true).toKey() ==
                        LoadedBook.Loaded("a", isPlaying = false, isFinished = false).toKey()
                ) shouldBe false
            }

            test("a FirstSync skeleton resolves in place (rule 4)") {
                val held = LatchedSlot(point, SlotKind.FirstSync)
                latch(held, point, SlotKind.JustFinished("a")) shouldBe LatchedSlot(point, SlotKind.JustFinished("a"))
            }

            test("any playback position ends the welcome: a new listener resolves in place when history arrives") {
                val held = LatchedSlot(point, SlotKind.NewListener)
                latch(held, point, SlotKind.JustFinished("a")) shouldBe LatchedSlot(point, SlotKind.JustFinished("a"))
                latch(held, point, SlotKind.NothingInProgress) shouldBe LatchedSlot(point, SlotKind.NothingInProgress)
            }

            test("a decision made while the leading book was still arriving resolves in place too") {
                val held = LatchedSlot(point, SlotKind.NothingInProgress, isProvisional = true)
                latch(held, point, SlotKind.JustFinished("a")) shouldBe LatchedSlot(point, SlotKind.JustFinished("a"))
            }

            test("a decision is provisional only while the leading book is still arriving") {
                latch(previous = null, point = point, fresh = SlotKind.NothingInProgress, isProvisional = true).isProvisional shouldBe true
                isStillArriving([loading("a"), ready("b")]) shouldBe true
                isStillArriving([ready("a"), loading("b")]) shouldBe false
                isStillArriving([]) shouldBe false
            }
        }

        context("the loaded view") {
            test("restoring has no view") {
                nextLoadedView(null, LoadedKey.Restoring, NOW).shouldBeNull()
            }

            test("the first resolved value is a restore, never a fresh load") {
                nextLoadedView(null, LoadedKey.Loaded("a", false), NOW) shouldBe LoadedView(LoadedKey.Loaded("a", false), null)
            }

            test("loading a different book later is a fresh load, now") {
                val before = LoadedView(LoadedKey.NothingLoaded, null)
                nextLoadedView(before, LoadedKey.Loaded("b", false), NOW) shouldBe
                    LoadedView(LoadedKey.Loaded("b", false), FreshLoad("b", NOW))
            }

            test("finishing the same book keeps its fresh load") {
                val before = LoadedView(LoadedKey.Loaded("b", false), FreshLoad("b", NOW - HOUR))
                nextLoadedView(before, LoadedKey.Loaded("b", true), NOW) shouldBe
                    LoadedView(LoadedKey.Loaded("b", true), FreshLoad("b", NOW - HOUR))
            }

            test("closing the book drops the fresh load") {
                val before = LoadedView(LoadedKey.Loaded("b", false), FreshLoad("b", NOW))
                nextLoadedView(before, LoadedKey.NothingLoaded, NOW) shouldBe LoadedView(LoadedKey.NothingLoaded, null)
            }
        }

        context("Continue listening") {
            val cl = [ready("a"), ready("b"), ready("c")]

            test("puts the loaded book first and keeps the rest in their order") {
                continueListeningOf(cl, loaded("b")).map { it.bookId } shouldBe ["b", "a", "c"]
            }

            test("a loaded book that is already first stays first") {
                continueListeningOf(cl, loaded("a")).map { it.bookId } shouldBe ["a", "b", "c"]
            }

            test("a loaded book that is not in progress is not added") {
                continueListeningOf(cl, loaded("done")).map { it.bookId } shouldBe ["a", "b", "c"]
            }

            test("with nothing loaded it is every book in progress, most recent first") {
                continueListeningOf(cl, LoadedKey.NothingLoaded).map { it.bookId } shouldBe ["a", "b", "c"]
            }

            test("one book in progress is the whole list, loaded or not") {
                continueListeningOf([ready("a")], loaded("a")).map { it.bookId } shouldBe ["a"]
                continueListeningOf([ready("a")], LoadedKey.NothingLoaded).map { it.bookId } shouldBe ["a"]
            }
        }

        context("the series candidate (spec §2.3)") {
            test("walks finished books newest finish first, capped") {
                val walk = finishedNewestFirst([finished("old", 300), finished("new", 30), position("p")])
                walk shouldBe ["new", "old"]
                finishedNewestFirst((1..30).map { finished("f$it", it.toLong()) }).size shouldBe SERIES_CANDIDATE_WALK
            }

            test("takes the first next book that is neither started nor finished") {
                val started = next("started")
                val done = next("done")
                val fresh = next("fresh")
                val positions =
                    mapOf(
                        "started" to position("started", positionMs = 500L),
                        "done" to finished("done", 900),
                        "fresh" to position("fresh", positionMs = 0L),
                    )
                seriesCandidateOf([null, started, done, fresh], positions) shouldBe fresh
            }

            test("a story of a book that was left elsewhere, or is finished, is still to come") {
                val story = nextStory("tales", entryId = "glass")
                val leftInAnother = position("tales", positionMs = 500L).copy(readingOrderEntryId = "lantern")
                val asABook = position("tales", positionMs = 500L)
                [leftInAnother, asABook, finished("tales", 900)].forEach { place ->
                    seriesCandidateOf([story], mapOf("tales" to place)) shouldBe story
                }
            }

            test("a story that was left partway is not something to begin") {
                val place = position("tales", positionMs = 500L).copy(readingOrderEntryId = "glass")
                val other = next("fresh")
                seriesCandidateOf([nextStory("tales", entryId = "glass"), other], mapOf("tales" to place)) shouldBe other
            }

            test("a whole book of an order is not started by one of its stories, but is finished when it is marked so") {
                val whole = next("tales").copy(order = NextInOrder("Harbour order", 3))
                val inAStory = position("tales", positionMs = 500L).copy(readingOrderEntryId = "glass")
                seriesCandidateOf([whole], mapOf("tales" to inAStory)) shouldBe whole
                seriesCandidateOf([whole], mapOf("tales" to inAStory.copy(isFinished = true))).shouldBeNull()
            }

            test("the next of a series is started by any place in it, as ever") {
                val inAStory = position("tales", positionMs = 500L).copy(readingOrderEntryId = "glass")
                seriesCandidateOf([next("tales")], mapOf("tales" to inAStory)).shouldBeNull()
            }

            test("is null when every series is caught up") {
                seriesCandidateOf([null, null], emptyMap()).shouldBeNull()
            }
        }

        context("small pure helpers") {
            test("also finished: two names, the rest counted; a nameless finisher is counted, never shown") {
                alsoFinishedOf(["Maya", "", "Tom", "Ana"]) shouldBe AlsoFinished(names = ["Maya", "Tom"], othersCount = 2)
                alsoFinishedOf([]) shouldBe AlsoFinished(names = [], othersCount = 0)
            }

            test("time-of-day bands are 5–11, 12–16, 17–20, and night") {
                [4, 5, 11, 12, 16, 17, 20, 21].map(::timeOfDayAt) shouldBe
                    [
                        TimeOfDay.Night,
                        TimeOfDay.Morning,
                        TimeOfDay.Morning,
                        TimeOfDay.Afternoon,
                        TimeOfDay.Afternoon,
                        TimeOfDay.Evening,
                        TimeOfDay.Evening,
                        TimeOfDay.Night,
                    ]
            }

            context("connectivity") {
                var gateAsked = 0

                fun gate(denied: Boolean): suspend () -> Boolean =
                    {
                        gateAsked++
                        denied
                    }

                beforeEach { gateAsked = 0 }

                test("an unreachable server whose host the local-network gate denies is LocalNetworkBlocked") {
                    connectivityOf(true, Reachability.Unreachable, gate(denied = true)) shouldBe
                        HomeConnectivity.LocalNetworkBlocked
                }

                test("an unreachable server the gate does not deny is ServerUnreachable") {
                    connectivityOf(true, Reachability.Unreachable, gate(denied = false)) shouldBe
                        HomeConnectivity.ServerUnreachable
                }

                test("the device being offline wins, and the gate is not asked") {
                    connectivityOf(false, Reachability.Unreachable, gate(denied = true)) shouldBe HomeConnectivity.Offline
                    gateAsked shouldBe 0
                }

                test("a reachable server is Online, and the gate is not asked") {
                    connectivityOf(true, Reachability.Reachable, gate(denied = true)) shouldBe HomeConnectivity.Online
                    gateAsked shouldBe 0
                }

                test("an unknown reachability reads as Online, and the gate is not asked") {
                    connectivityOf(true, Reachability.Unknown, gate(denied = true)) shouldBe HomeConnectivity.Online
                    gateAsked shouldBe 0
                }
            }

            test("first name is the first word of the display name, or null") {
                firstNameOf("Simon Hull") shouldBe "Simon"
                firstNameOf("  ").shouldBeNull()
                firstNameOf(null).shouldBeNull()
            }
        }
    })

private fun inputs(
    loaded: LoadedKey = LoadedKey.NothingLoaded,
    cl: List<ContinueListeningItem> = [],
    justFinished: String? = null,
    hasHistory: Boolean = false,
    building: Boolean = false,
) = SlotInputs(loaded, cl, justFinished, hasHistory, building)

private fun loaded(
    bookId: String,
    isFinished: Boolean = false,
) = LoadedKey.Loaded(bookId, isFinished)

private fun position(
    bookId: String,
    positionMs: Long = 1_000L,
    lastPlayedAtMs: Long? = NOW - 10 * HOUR,
    isFinished: Boolean = false,
    finishedAtMs: Long? = null,
    dismissedAtMs: Long? = null,
) = PlaybackPosition(
    bookId = bookId,
    positionMs = positionMs,
    playbackSpeed = 1.0f,
    hasCustomSpeed = false,
    volumeBoostDb = 0f,
    hasCustomBoost = false,
    measuredGainDb = null,
    updatedAtMs = lastPlayedAtMs ?: 0L,
    syncedAtMs = null,
    lastPlayedAtMs = lastPlayedAtMs,
    isFinished = isFinished,
    finishedAtMs = finishedAtMs,
    finishedCardDismissedAtMs = dismissedAtMs,
)

private fun finished(
    bookId: String,
    hoursAgo: Long,
    dismissedAtMs: Long? = null,
) = position(
    bookId = bookId,
    positionMs = 9_000L,
    lastPlayedAtMs = NOW - hoursAgo * HOUR,
    isFinished = true,
    finishedAtMs = NOW - hoursAgo * HOUR,
    dismissedAtMs = dismissedAtMs,
)

private fun book(id: String) =
    ContinueListeningBook(
        bookId = id,
        title = "Book $id",
        authorNames = "A. Writer",
        narratorNames = null,
        coverPath = null,
        coverHash = null,
        currentPositionMs = 1_000L,
        totalDurationMs = 2_000L,
        lastPlayedAtMs = NOW,
        isDownloaded = false,
    )

private fun ready(id: String) = ContinueListeningItem.Ready(id, book(id))

private fun loading(id: String) = ContinueListeningItem.Loading(id)

private fun nextStory(
    bookId: String,
    entryId: String,
) = next(bookId).copy(order = NextInOrder("Harbour order", 2), part = BookPart(entryId, "Story $entryId"))

private fun next(id: String) =
    NextInSeries(
        bookId = id,
        title = "Next $id",
        coverPath = null,
        coverHash = null,
        narratorNames = null,
        seriesName = "Saga",
        sequenceLabel = "2",
        durationMs = 1_000L,
    )
