package com.calypsan.listenup.client.presentation.player

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.usecase.readingorder.ObserveFollowedReadingUseCase
import com.calypsan.listenup.client.domain.usecase.readingorder.PartEndingUseCase
import com.calypsan.listenup.client.playback.JumpRig
import com.calypsan.listenup.client.playback.MIN
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.STORY_ENDS
import com.calypsan.listenup.client.playback.STORY_STARTS
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.TALES_MS
import com.calypsan.listenup.client.playback.WhatPlays
import com.calypsan.listenup.client.playback.bothStories
import com.calypsan.listenup.client.playback.chaptersOfTales
import com.calypsan.listenup.client.playback.firstStory
import com.calypsan.listenup.client.playback.heardBefore
import com.calypsan.listenup.client.playback.hears
import com.calypsan.listenup.client.playback.jumpSpec
import com.calypsan.listenup.client.playback.lastStory
import com.calypsan.listenup.client.playback.onRecord
import com.calypsan.listenup.client.playback.playWholeBook
import com.calypsan.listenup.client.playback.realPartsOnRecord
import com.calypsan.listenup.client.playback.story
import com.calypsan.listenup.client.playback.tales
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import com.calypsan.listenup.client.test.db.realBookRepository
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.test.db.realSeriesRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeListeningHistoryPlaces
import com.calypsan.listenup.client.test.fake.UP_TO_DATE_SERVER
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val HALF_WAY = 30 * MIN
private val afterTales = BookId("book-c")
private val anotherBook = BookId("book-a")
private val coda = ReadingOrderEntryId("coda")

/**
 * A story of a book in a reading order, through the real player over a real Room table. The book is "book-b": a preface,
 * "The Snow Queen" and "The Little Match Girl", which "Winter, in order" goes on from with "book-c".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayingPartViewModelTest :
    FunSpec({
        test("the story that plays is what there is to show, and nothing once it is the book") {
            storySpec {
                rig.hears(firstStory, to = HALF_WAY)
                val part = state().part.shouldNotBeNull()
                part.name shouldBe "The Snow Queen"
                part.leftMs(rig.session.session.positionMs.value) shouldBe STORY_ENDS - HALF_WAY

                rig.session.session.playWholeBook(tales)
                state().part.shouldBeNull()
            }
        }

        context("picking the story's book somewhere") {
            test("goes on with the story when that is loaded and paused") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    viewModel.play(tales)
                    settle()
                    state().part?.entryId shouldBe firstStory
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                    rig.session.session.positionMs.value shouldBe HALF_WAY
                }
            }

            test("goes on with the story after another book was played") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    rig.playing(anotherBook, 5 * MIN)
                    viewModel.play(tales)
                    settle()
                    state().part?.entryId shouldBe firstStory
                    rig.session.session.positionMs.value shouldBe HALF_WAY
                }
            }

            test("starts the story over once it has ended") {
                storySpec {
                    rig.hears(firstStory, to = STORY_ENDS)
                    viewModel.play(tales)
                    settle()
                    state().part?.entryId shouldBe firstStory
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                    rig.session.session.positionMs.value shouldBe STORY_STARTS
                }
            }

            test("tells of it once the player has let go of the book from before") {
                storySpec {
                    rig.playing(anotherBook, 5 * MIN)
                    var shows: BookId? = null
                    viewModel.play(tales) { shows = rig.session.session.currentBookId }
                    shows.shouldBeNull()
                    settle()
                    shows shouldBe tales
                }
            }

            test("plays the book when that is what was listened to") {
                storySpec {
                    rig.playing(tales, HALF_WAY)
                    rig.playing(anotherBook, 5 * MIN)
                    viewModel.play(tales)
                    settle()
                    state().part.shouldBeNull()
                    rig.session.session.positionMs.value shouldBe HALF_WAY
                }
            }

            test("starts the whole book over when that was marked as finished with the story paused midway") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    rig.positions.markComplete(tales)
                    settle()
                    viewModel.observePicked(tales).first().shouldBeNull()
                    viewModel.play(tales)
                    settle()
                    state().part.shouldBeNull()
                    rig.session.session.positionMs.value shouldBe 0L
                }
            }

            test("plays the book once that has been marked as finished") {
                storySpec {
                    rig.hears(firstStory, to = STORY_ENDS)
                    rig.positions.markComplete(tales)
                    settle()
                    viewModel.play(tales)
                    settle()
                    state().part.shouldBeNull()
                }
            }
        }

        test("the book's page can tell what picking it goes on with") {
            storySpec {
                viewModel.observePicked(tales).first().shouldBeNull()
                rig.hears(firstStory, to = HALF_WAY)
                rig.pause()
                viewModel.observePicked(tales).first() shouldBe PickedPart("The Snow Queen", STORY_ENDS - HALF_WAY)
                rig.playing(anotherBook, 5 * MIN)
                viewModel.observePicked(tales).first() shouldBe PickedPart("The Snow Queen", STORY_ENDS - HALF_WAY)
                viewModel.observePicked(anotherBook).first().shouldBeNull()
            }
        }

        context("a story that has ended starts over, and has nothing left to say of it") {
            [firstStory to STORY_ENDS, lastStory to TALES_MS].forEach { [story, end] ->
                test("when it ends ${if (end == TALES_MS) "with the book" else "inside the book"}") {
                    storySpec {
                        rig.hears(story, to = end)
                        viewModel.observePicked(tales).first()?.leftMs shouldBe 0L
                        rig.playing(anotherBook, 5 * MIN)
                        viewModel.observePicked(tales).first()?.leftMs shouldBe 0L
                        viewModel.play(tales)
                        settle()
                        rig.session.session.positionMs.value shouldBe if (story == firstStory) STORY_STARTS else STORY_ENDS
                        rig.heard(5 * MIN)
                        rig.pause()
                        viewModel.observePicked(tales).first()?.leftMs shouldBe
                            end - (if (story == firstStory) STORY_STARTS else STORY_ENDS) - 5 * MIN
                    }
                }
            }
        }

        test("a skip that an end of the story cuts short is known by that end") {
            storySpec {
                viewModel.endReachedBySkip(isForward = true).shouldBeNull()
                rig.hears(firstStory, to = HALF_WAY)
                viewModel.endReachedBySkip(isForward = true).shouldBeNull()
                viewModel.endReachedBySkip(isForward = false).shouldBeNull()
                rig.player.advancePosition(STORY_ENDS - 5_000L)
                settle()
                viewModel.endReachedBySkip(isForward = true) shouldBe PartEdge.End
                rig.player.advancePosition(STORY_STARTS + 5_000L)
                settle()
                viewModel.endReachedBySkip(isForward = false) shouldBe PartEdge.Start
            }
        }

        context("another book is played while the story is paused") {
            test("the story is gone from the screen while that book loads, and its chapters are that book's own") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    val leftAt = rig.place(tales).positionMs
                    rig.server.hold()
                    rig.session.session.playBook(anotherBook, null)
                    settle()

                    rig.session.session.playingPart.value
                        .shouldBeNull()
                    state() shouldBe PlayingPartUiState.WholeBook
                    viewModel.goToChapter(0)
                    settle()
                    rig.server.release()
                    settle()
                    rig.session.session.currentBookId shouldBe anotherBook
                    rig.place(tales).positionMs shouldBe leftAt
                }
            }

            test("and stays gone when that book can't be loaded") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    rig.server.fails = true
                    rig.session.session.playBook(anotherBook, null)
                    settle()

                    state() shouldBe PlayingPartUiState.WholeBook
                    viewModel.goToChapter(0)
                    settle()
                    rig.session.session.currentBookId shouldBe anotherBook
                }
            }

            test("a part of a book that is not the loaded one is neither shown nor acted on") {
                storySpec {
                    rig.playing(anotherBook, 5 * MIN)
                    rig.tracker.parts.choose(rig.onRecord(firstStory))
                    state() shouldBe PlayingPartUiState.WholeBook
                    viewModel.endReachedBySkip(isForward = false).shouldBeNull()
                    viewModel.listenAgain()
                    settle()
                    rig.session.session.currentBookId shouldBe anotherBook
                }
            }
        }

        context("a chapter outside the story") {
            test("plays as the book, with a way back to the second the story was left at") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    state().canComeBack shouldBe true
                    viewModel.goToChapter(2)
                    settle()
                    rig.heard(4_000L)
                    state().part.shouldBeNull()
                    state().left shouldBe PartLeft(tales, "The Snow Queen", chapterNumber = 2)

                    viewModel.returnToPart()
                    settle()
                    state().left.shouldBeNull()
                    state().part?.entryId shouldBe firstStory
                    rig.session.session.positionMs.value shouldBe HALF_WAY
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("starts to play even when the story was paused") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.pause()
                    viewModel.goToChapter(0)
                    settle()
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("offers the way back until a minute has been heard there") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    viewModel.goToChapter(2)
                    settle()
                    rig.heard(30_000L)
                    state().left.shouldNotBeNull()
                    rig.heard(31_000L)
                    state().left.shouldBeNull()
                }
            }

            test("offers no way back any more once another book plays") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    viewModel.goToChapter(2)
                    settle()
                    rig.heard(4_000L)
                    state().left.shouldNotBeNull()
                    rig.playing(anotherBook, 5 * MIN)
                    state().left.shouldBeNull()
                }
            }

            test("in a finished book has no way back when the server can't put a finish back") {
                storySpec {
                    rig.support.serverAbilities.value =
                        UP_TO_DATE_SERVER.copy(
                            features = UP_TO_DATE_SERVER.features - ServerFeature.UNDO_RELISTEN.wireKey,
                        )
                    rig.positions.markComplete(tales)
                    rig.hears(firstStory, to = HALF_WAY)
                    state().canComeBack shouldBe false
                    viewModel.goToChapter(2)
                    settle()
                    rig.heard(4_000L)
                    state().left.shouldBeNull()
                }
            }
        }

        test("a chapter of the story keeps it, from the player's list and from the book's own page") {
            storySpec {
                rig.hears(firstStory, to = HALF_WAY)
                viewModel.goToChapter(1)
                settle()
                state().part?.entryId shouldBe firstStory
                rig.session.session.positionMs.value shouldBe STORY_STARTS

                rig.pause()
                viewModel.playFrom(tales, STORY_STARTS)
                settle()
                state().part?.entryId shouldBe firstStory
                rig.session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        context("the end of a story") {
            test("names the next entry of the order, a story or a book, and plays it") {
                storySpec {
                    rig.hears(firstStory, to = STORY_ENDS)
                    val next = ending { it.next != null }.next.shouldNotBeNull()
                    next.partName shouldBe "The Little Match Girl"
                    next.orderName shouldBe "Winter, in order"
                    next.number shouldBe 2
                    next.total shouldBe 3
                    next.durationMs shouldBe TALES_MS - STORY_ENDS
                    orders.markPartFinished(firstStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    viewModel.playNext()
                    settle()
                    state().part?.entryId shouldBe lastStory
                    rig.session.session.positionMs.value shouldBe STORY_ENDS

                    rig.player.advancePosition(TALES_MS)
                    val book = ending { it.next?.partName == null }.next.shouldNotBeNull()
                    book.bookId shouldBe afterTales.value
                    book.durationMs shouldBe TALES_MS
                    viewModel.playNext()
                    settle()
                    rig.session.loaded.bookId shouldBe afterTales
                }
            }

            test("goes on with a story of another book inside the tap, and offers the way back to where that was left") {
                storySpec {
                    storyOfNextBook()
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.next?.partEntryId == coda }
                    viewModel.storyStarts.test {
                        viewModel.playNext()
                        rig.tracker.parts
                            .of(anotherBook)
                            ?.entryId shouldBe coda
                        settle()
                        val started = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                        started.left.shouldNotBeNull().bookMs shouldBe 90 * MIN

                        started.undo.undo()
                        settle()
                        rig.place(anotherBook).run { positionMs to readingOrderEntryId } shouldBe (90 * MIN to null)
                    }
                }
            }

            test("asked first, says which place a story of another book would lose, and plays nothing") {
                storySpec {
                    storyOfNextBook()
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.next?.partEntryId == coda }
                    viewModel.storyStarts.test {
                        viewModel.playNext(askFirst = true)
                        settle()
                        awaitItem().shouldBeInstanceOf<PartStarterEvent.WouldLosePlace>().lost.bookMs shouldBe 90 * MIN
                        rig.session.loaded.bookId shouldBe tales
                    }
                }
            }

            test("goes on with a whole book from where that was left, though it was in a story: no place is lost") {
                storySpec {
                    rig.savePlace(afterTales, 40 * MIN, entryId = ReadingOrderEntryId("elsewhere"))
                    orders.markPartFinished(lastStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.next?.bookId == afterTales.value }
                    viewModel.playNext()
                    settle()
                    rig.session.loaded.bookId shouldBe afterTales
                    rig.session.session.positionMs.value shouldBe 40 * MIN
                    state().part.shouldBeNull()
                }
            }

            test("says when the story was begun, days ago, and when the last of it was heard") {
                storySpec {
                    rig.heardBefore(0, 10 * MIN, at = 1_000L)
                    rig.savePlace(tales, 10 * MIN, entryId = firstStory, lastPlayedAt = 1_000L)
                    rig.hears(firstStory, to = STORY_ENDS)
                    // The last of it isn't stored yet: no date from days ago passes for today's.
                    ending { it.next != null }.listened.shouldBeNull()

                    rig.heardBefore(10 * MIN, STORY_ENDS, at = TODAY)
                    ending { it.listened != null }.listened shouldBe PartListened(startedAtMs = 1_000L, finishedAtMs = TODAY)
                }
            }

            test("no longer says when it was heard once the reader marks it as not finished") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.session.session.seekTo(STORY_ENDS)
                    settle()
                    rig.heardBefore(0, HALF_WAY, at = TODAY)
                    ending { it.listened != null }

                    orders.markPartNotFinished(firstStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    ending { it.listened == null }.part.entryId shouldBe firstStory
                }
            }

            test("without a followed order offers the rest of the book, which plays on") {
                storySpec(isFollowed = false) {
                    rig.hears(firstStory, to = STORY_ENDS)
                    val ended = ending { true }
                    ended.next.shouldBeNull()
                    ended.completedOrder.shouldBeNull()
                    ended.book shouldBe PartEndedBook.KeepPlaying
                    viewModel.keepPlayingTheBook()
                    settle()
                    state().part.shouldBeNull()
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("says so when it was the last one in the order") {
                storySpec {
                    rig.positions.markComplete(afterTales)
                    orders.markPartFinished(firstStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    rig.hears(lastStory, to = TALES_MS)
                    val ended = ending { it.completedOrder != null }
                    ended.completedOrder shouldBe "Winter, in order"
                    ended.next.shouldBeNull()
                }
            }

            test("can be heard again from its start") {
                storySpec {
                    rig.hears(firstStory, to = STORY_ENDS)
                    viewModel.listenAgain()
                    settle()
                    state().part?.entryId shouldBe firstStory
                    rig.session.session.positionMs.value shouldBe STORY_STARTS
                    state().ending.shouldBeNull()
                }
            }

            test("whose next one has just gone from the order plays nothing they didn't choose") {
                storySpec {
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.next?.partEntryId == lastStory }
                    gone.value = setOf(lastStory)
                    settle()
                    viewModel.playNext()
                    settle()
                    rig.session.loaded.phase shouldBe PlayerPhase.Finished
                    state().part?.entryId shouldBe firstStory
                }
            }

            test("offers what comes after the book while that is marked, when the order has the book itself as well") {
                storySpec {
                    wholeBookToo()
                    everyStoryIsHeard()
                    ending { it.next?.bookId == tales.value }

                    viewModel.markBookFinished()
                    ending { it.next?.bookId == afterTales.value }.book shouldBe PartEndedBook.MarkedFinished
                    viewModel.undoMarkBookFinished()
                    ending { it.next?.bookId == tales.value }.book shouldBe PartEndedBook.MarkFinished

                    viewModel.markBookFinished()
                    ending { it.next?.bookId == afterTales.value }
                    viewModel.playNext()
                    settle()
                    rig.session.session.currentBookId shouldBe afterTales
                    rig.place(tales).isFinished shouldBe true
                    finishes() shouldBe 1
                }
            }

            test("says that the order is complete while the book is marked, when that was the last thing left in it") {
                storySpec {
                    wholeBookToo()
                    rig.db.readingOrderBookDao().upsert(nextBook().copy(deletedAt = 1))
                    everyStoryIsHeard()
                    ending { it.next?.bookId == tales.value }.completedOrder.shouldBeNull()

                    viewModel.markBookFinished()
                    ending { it.next == null }.completedOrder shouldBe "Winter, in order"
                    viewModel.leaveEnding()
                    settle()
                    ending { it.book != PartEndedBook.MarkedFinished }.next.shouldBeNull()
                }
            }

            test("doesn't ask while a short story of the book is still to be heard, but after that one") {
                storySpec {
                    rig.story(lastStory, startMs = STORY_ENDS, endMs = 108 * MIN, name = "The Little Match Girl", position = 1)
                    rig.story(coda, startMs = 108 * MIN, endMs = 117 * MIN, name = "The Coda", position = 2)
                    orders.markPartFinished(firstStory).shouldBeInstanceOf<AppResult.Success<*>>()

                    rig.hears(lastStory, to = 108 * MIN)
                    ending { it.next?.partEntryId == coda }.book shouldBe PartEndedBook.KeepPlaying
                    viewModel.playNext()
                    settle()
                    rig.place(tales).partsQuestionAt.shouldBeNull()

                    rig.hears(coda, to = 117 * MIN)
                    ending { it.book == PartEndedBook.MarkFinished }
                }
            }

            test("doesn't ask again once the page was left") {
                storySpec {
                    orders.markPartFinished(lastStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.book == PartEndedBook.MarkFinished }
                    viewModel.leaveEnding()
                    settle()
                    ending { it.book == PartEndedBook.KeepPlaying }
                    rig.place(tales).partsQuestionAt.shouldNotBeNull()
                }
            }

            test("doesn't ask again either once it was left by another Play") {
                storySpec {
                    orders.markPartFinished(lastStory).shouldBeInstanceOf<AppResult.Success<*>>()
                    rig.hears(firstStory, to = STORY_ENDS)
                    ending { it.book == PartEndedBook.MarkFinished }
                    rig.session.session.playPause()
                    settle()
                    state().ending.shouldBeNull()
                    rig.place(tales).partsQuestionAt.shouldNotBeNull()
                }
            }
        }

        context("marking the book as finished, once every part was heard") {
            test("is only kept while the page shows, so that Undo has nothing to take back") {
                storySpec {
                    everyStoryIsHeard()
                    val before = rig.saves.toList()

                    viewModel.markBookFinished()
                    ending { it.book == PartEndedBook.MarkedFinished }
                    rig.place(tales).isFinished shouldBe false
                    rig.place(tales).partsQuestionAt.shouldBeNull()

                    viewModel.undoMarkBookFinished()
                    ending { it.book == PartEndedBook.MarkFinished }
                    rig.saves shouldBe before
                }
            }

            waysOut.forEach { [way, leave] ->
                test("is saved once when the page is left by $way") {
                    storySpec {
                        everyStoryIsHeard()
                        viewModel.markBookFinished()
                        settle()
                        val before = rig.saves.size
                        leave()
                        settle()
                        // What else leaves the page may come after.
                        viewModel.leaveEnding()
                        viewModel.keepMark()
                        settle()
                        finishes() shouldBe 1
                        // Ahead of whatever plays next, which has places of its own to save.
                        rig.saves[before].shouldBeInstanceOf<PlaybackUpdate.FinishedByParts>()
                        rig.place(tales).partsQuestionAt.shouldNotBeNull()
                    }
                }
            }

            [
                "Listen again" to { story: StoryRig -> story.viewModel.listenAgain() },
                "a headset's Play" to { story: StoryRig -> story.rig.headsetPlays() },
            ].forEach { [way, plays] ->
                test("comes before the place of the story that $way starts over") {
                    storySpec {
                        everyStoryIsHeard()
                        viewModel.markBookFinished()
                        settle()
                        plays(this)
                        settle()
                        rig.heard(5 * MIN)
                        rig.pause()
                        val saved = rig.saves.map { it::class }
                        saved.indexOf(PlaybackUpdate.FinishedByParts::class) shouldBeLessThan
                            saved.lastIndexOf(PlaybackUpdate.PlaybackStarted::class)
                        rig.place(tales).readingOrderEntryId shouldBe firstStory.value
                        rig.place(tales).positionMs shouldBe STORY_STARTS + 5 * MIN
                        rig.place(tales).isFinished shouldBe true
                    }
                }
            }

            test("keeps what plays next waiting until it is saved") {
                storySpec {
                    everyStoryIsHeard()
                    val landed = CompletableDeferred<Unit>()
                    rig.tracker.heldFinish.hold(tales) {
                        landed.await()
                        val finish = PlaybackUpdate.FinishedByParts(System.currentTimeMillis())
                        rig.positions.savePlaybackState(tales, finish).shouldBeInstanceOf<AppResult.Success<*>>()
                    }
                    rig.session.session.playBook(anotherBook, null)
                    settle()
                    rig.session.loaded.phase shouldNotBe PlayerPhase.Playing
                    landed.complete(Unit)
                    settle()
                    rig.session.loaded.phase shouldBe PlayerPhase.Playing
                    finishes() shouldBe 1
                }
            }

            test("can't be taken back any more once the television was switched off, and isn't asked again") {
                storySpec {
                    everyStoryIsHeard()
                    viewModel.markBookFinished()
                    settle()
                    viewModel.keepMark()
                    ending { it.book == PartEndedBook.KeepPlaying }
                    viewModel.undoMarkBookFinished()
                    settle()
                    rig.place(tales).isFinished shouldBe true
                    finishes() shouldBe 1
                }
            }

            test("a question without an answer stays open when the television is switched off") {
                storySpec {
                    everyStoryIsHeard()
                    viewModel.keepMark()
                    settle()
                    ending { it.book == PartEndedBook.MarkFinished }
                    rig.place(tales).partsQuestionAt.shouldBeNull()
                }
            }

            test("says so when it can't be saved, and the question stays open") {
                storySpec {
                    val said = async(Dispatchers.Default) { rig.errorBus.errors.first() }
                    everyStoryIsHeard()
                    rig.refusesFinishes = true
                    viewModel.markBookFinished()
                    settle()
                    viewModel.leaveEnding()
                    settle()
                    withContext(Dispatchers.Default) { withTimeoutOrNull(10.seconds) { said.await() } }.shouldNotBeNull()
                    ending { it.book == PartEndedBook.MarkFinished }
                    rig.playing(anotherBook, 5 * MIN)
                    rig.place(tales).partsQuestionAt.shouldBeNull()
                    rig.place(tales).isFinished shouldBe false
                }
            }

            test("dates the finish when it was marked, not when the page is left") {
                storySpec {
                    everyStoryIsHeard()
                    val from = System.currentTimeMillis()
                    viewModel.markBookFinished()
                    val until = System.currentTimeMillis()
                    settle()
                    withContext(Dispatchers.Default) { delay(5) }
                    viewModel.leaveEnding()
                    settle()
                    rig.place(tales).finishedAt.shouldNotBeNull() shouldBeInRange from..until
                }
            }

            test("gives way to listening on a phone that came in since, and the television shows the book as open") {
                storySpec {
                    everyStoryIsHeard()
                    viewModel.markBookFinished()
                    settle()
                    val onPhone = rig.place(tales).copy(positionMs = 7, lastPlayedAt = System.currentTimeMillis() + 1_000)
                    rig.db.playbackPositionDao().save(onPhone)
                    viewModel.keepMark()
                    ending { it.book == PartEndedBook.KeepPlaying }
                    rig.place(tales) shouldBe onPhone
                }
            }

            test("is never saved for somebody else") {
                storySpec {
                    everyStoryIsHeard()
                    viewModel.markBookFinished()
                    settle()
                    rig.session.auth.authState.value = AuthState.Authenticated(UserId("u2"), SessionId("s2"))
                    viewModel.leaveEnding()
                    settle()
                    finishes() shouldBe 0
                }
            }
        }

        context("a sleep timer at the end of a story") {
            test("that was set to the end of the chapter has stopped it") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.session.session.setSleepTimer(SleepTimerMode.EndOfChapter)
                    settle()
                    rig.player.advancePosition(STORY_ENDS)
                    ending { true }.isTimerUp shouldBe true
                }
            }

            test("that had time left has not") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.session.session.setSleepTimer(SleepTimerMode.Duration(30))
                    settle()
                    rig.player.advancePosition(STORY_ENDS)
                    ending { true }.isTimerUp shouldBe false
                }
            }

            test("nor has one when the listener went to the end themselves") {
                storySpec {
                    rig.hears(firstStory, to = HALF_WAY)
                    rig.session.session.setSleepTimer(SleepTimerMode.EndOfChapter)
                    settle()
                    rig.session.session.nextChapter()
                    ending { true }.isTimerUp shouldBe false
                }
            }
        }
    })

/** Every way out of the page that says a story is over. */
private val waysOut: List<Pair<String, suspend StoryRig.() -> Unit>> =
    [
        "Home or Back" to { viewModel.leaveEnding() },
        "Play next" to { viewModel.playNext() },
        "Listen again" to { viewModel.listenAgain() },
        "another book" to { viewModel.play(anotherBook) },
        "a chapter of the book" to { viewModel.playFrom(tales, 0L) },
        "a voice command" to { rig.carPicks(anotherBook) },
        "a headset's Play" to { rig.headsetPlays() },
        "switching the television off" to { viewModel.keepMark() },
        "the app's end" to { ViewModelStore().run { put("player", viewModel).also { clear() } } },
    ]

@OptIn(ExperimentalCoroutinesApi::class)
private class StoryRig(
    val rig: JumpRig,
    ordersScope: CoroutineScope,
) {
    private val auth = FakeAuthSession(userId = "u1")
    val orders = realReadingOrderRepository(rig.db, auth, ordersScope)

    /** Stories that have just gone from the order, before any screen has heard of it. */
    val gone = MutableStateFlow(emptySet<ReadingOrderEntryId>())
    private val onRecord = realPartsOnRecord(rig.db)
    private val partsOnRecord =
        object : PartsOnRecord by onRecord {
            override fun observeAll() = combine(onRecord.observeAll(), gone) { all, gone -> all - gone }

            override suspend fun find(entryId: ReadingOrderEntryId) = onRecord.find(entryId).takeUnless { entryId in gone.value }
        }
    val viewModel =
        PlayingPartViewModel(
            session = rig.session.session,
            placeJump = rig.jump,
            progressTracker = rig.tracker,
            partEnding =
                PartEndingUseCase(
                    readingOrders = orders,
                    observeFollowedReading =
                        ObserveFollowedReadingUseCase(
                            readingOrderRepository = orders,
                            seriesRepository = realSeriesRepository(rig.db),
                            loadedBookRepository = rig.session.loadedBooks,
                            scope = ordersScope,
                        ),
                    positions = rig.positions,
                ),
            partsOnRecord = partsOnRecord,
            history = FakeListeningHistoryPlaces,
            whatPlays = WhatPlays(rig.session.session, rig.positions, partsOnRecord),
            books = realBookRepository(rig.db),
            errorBus = rig.errorBus,
        )

    fun settle() = rig.testScope.runCurrent()

    fun state(): PlayingPartUiState {
        settle()
        return viewModel.uiState.value
    }

    /** What the end of the story shows, once it [isAsExpected]: the reading orders are read off the test's own clock. */
    suspend fun ending(isAsExpected: (PartEnded) -> Boolean): PartEnded =
        withClue({ "The end shows ${viewModel.uiState.value} of ${rig.session.loaded}" }) {
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(10.seconds) {
                    viewModel.uiState.mapNotNull { it.ending }.first(isAsExpected)
                }
            }.shouldNotBeNull()
        }

    /** How often a book was marked as finished. */
    fun finishes(): Int = rig.saves.count { it is PlaybackUpdate.FinishedByParts }

    /** The last ten minutes of [anotherBook] come next after the first story, and that book was left as a whole. */
    suspend fun storyOfNextBook() {
        HeldBookFixture.publish(rig.db, anotherBook.value)
        rig.db.bookSeriesDao().insert(BookSeriesCrossRef(anotherBook, SeriesId("winter-tales"), 3.0))
        rig.story(coda, startMs = 110 * MIN, endMs = TALES_MS, name = "The Coda", bookId = anotherBook, position = 2)
        rig.savePlace(anotherBook, 90 * MIN)
        orders.markPartFinished(lastStory).shouldBeInstanceOf<AppResult.Success<*>>()
        settle()
    }

    /** What the order goes on with after the stories: [afterTales], whole. */
    fun nextBook() =
        ReadingOrderBookEntity(
            readingOrderId = "winter",
            bookId = afterTales.value,
            syncId = "winter-c",
            position = 9,
            createdAt = 1,
        )

    /** The order has the stories' own book as well, between them and [afterTales]. */
    suspend fun wholeBookToo() {
        rig.db.readingOrderBookDao().upsert(nextBook().copy(bookId = tales.value, syncId = "winter-tales-whole", position = 5))
        settle()
    }

    /** The first story ends, the last one of the book that was left to hear. */
    suspend fun everyStoryIsHeard() {
        orders.markPartFinished(lastStory).shouldBeInstanceOf<AppResult.Success<*>>()
        rig.hears(firstStory, to = STORY_ENDS)
        ending { it.book == PartEndedBook.MarkFinished }
    }

    suspend fun winterInOrder(isFollowed: Boolean) {
        HeldBookFixture.seedSystemCollections(rig.db)
        rig.db.seriesDao().upsert(
            SeriesEntity(
                id = SeriesId("winter-tales"),
                name = "Winter Tales",
                description = null,
                createdAt = Timestamp(0),
                updatedAt = Timestamp(0),
            ),
        )
        [tales, afterTales].forEachIndexed { index, book ->
            HeldBookFixture.publish(rig.db, book.value)
            rig.db.bookSeriesDao().insert(BookSeriesCrossRef(book, SeriesId("winter-tales"), index + 1.0))
        }
        rig.db.readingOrderDao().upsert(
            ReadingOrderEntity(
                id = "winter",
                seriesId = "winter-tales",
                name = "Winter, in order",
                createdBy = "maker",
                revision = 1,
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        rig.db.readingOrderBookDao().upsert(nextBook())
        if (isFollowed) {
            orders
                .choose(SeriesId("winter-tales"), ReadingOrderChoice.UserMade(ReadingOrderId("winter")))
                .shouldBeInstanceOf<AppResult.Success<Unit>>()
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun storySpec(
    isFollowed: Boolean = true,
    block: suspend StoryRig.() -> Unit,
) = jumpSpec {
    val ordersScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    Dispatchers.setMain(StandardTestDispatcher(testScope.testScheduler))
    val stories = StoryRig(this, ordersScope)
    try {
        storiesInOrder()
        chaptersOfTales()
        startService()
        stories.winterInOrder(isFollowed)
        val watching = stories.viewModel.viewModelScope.launch { stories.viewModel.uiState.collect {} }
        stories.settle()
        stories.block()
        watching.cancel()
    } finally {
        stories.viewModel.viewModelScope.coroutineContext.job
            .cancelAndJoin()
        ordersScope.cancel()
        Dispatchers.resetMain()
    }
}

/** [bothStories] in the order they are told: the shared rig puts them at the same position. */
private suspend fun JumpRig.storiesInOrder() {
    bothStories()
    val dao = db.readingOrderPartDao()
    dao.liveForOrder("winter").forEach { story ->
        dao.upsert(story.copy(position = if (story.id == firstStory.value) 0 else 1))
    }
}

/** Later than the test's clock starts. */
private const val TODAY = 5_000_000L
