package com.calypsan.listenup.client.presentation.chaptereditor

import app.cash.turbine.ReceiveTurbine
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.close
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineFileBoundary
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest

private const val BOOK_ID = "book-1"
private const val BOOK_MS = 1_200_000L

/**
 * [ChapterEditorViewModel] — the draft-over-mirror projection every client drives.
 *
 * The state is a projection rather than an accumulation, and the tests that matter are the ones
 * about what happens when the two disagree: a sync frame arriving mid-edit must update what the
 * draft is *compared against* without touching the draft itself, and a failed save must cost the
 * user nothing. Those are the cases a hand-managed dirty flag gets wrong.
 */
class ChapterEditorViewModelTest :
    FunSpec({

        // viewModelScope runs on Dispatchers.Main; without this the save coroutine never starts
        // and the failure looks like a state bug rather than an unset dispatcher.
        val testDispatcher = StandardTestDispatcher()

        beforeTest { Dispatchers.setMain(testDispatcher) }

        afterTest { Dispatchers.resetMain() }

        fun bookDetail(): BookDetail =
            BookDetail(
                id = BookId(BOOK_ID),
                libraryId = LibraryId("lib"),
                folderId = FolderId("folder"),
                title = "Wind and Truth",
                authors = [],
                narrators = [],
                duration = BOOK_MS,
                coverPath = null,
                addedAt = Timestamp(0L),
                updatedAt = Timestamp(0L),
            )

        fun chapters(vararg starts: Long): List<Chapter> =
            starts
                .mapIndexed { i, s ->
                    Chapter(id = "c$i", title = "Chapter $i", duration = 0L, startTime = s)
                }.withDerivedDurations(BOOK_MS)

        val loadedTimeline = MutableStateFlow<PlaybackTimeline?>(null)

        beforeTest { loadedTimeline.value = null }

        fun segment(
            name: String,
            startMs: Long,
        ) = PlaybackTimeline.FileSegment(
            audioFileId = "af-$name",
            filename = name,
            format = "mp3",
            startOffsetMs = startMs,
            durationMs = 600_000L,
            size = 1L,
            streamingUrl = "https://example.test/$name",
            localPath = null,
            mediaItemIndex = 0,
        )

        fun timelineFor(
            bookId: String,
            files: List<PlaybackTimeline.FileSegment> = [],
        ): PlaybackTimeline = PlaybackTimeline(bookId = BookId(bookId), totalDurationMs = BOOK_MS, files = files)

        fun rig(
            initial: List<Chapter> = chapters(0L, 300_000L, 900_000L),
            saveResult: AppResult<Unit> = AppResult.Success(Unit),
            session: PlayerSession = PlayerSessionRig(TestScope()).session,
            availabilities: FakeFeatureAvailabilities = FakeFeatureAvailabilities(),
            errorBus: ErrorBus = ErrorBus(),
        ): Triple<ChapterEditorViewModel, MutableStateFlow<List<Chapter>>, MutableList<List<ChapterInput>>> {
            val mirror = MutableStateFlow(initial)
            val saved = mutableListOf<List<ChapterInput>>()

            val books = mock<BookRepository>(MockMode.autoUnit)
            every { books.observeChapters(BOOK_ID) } returns mirror
            every { books.observeBookDetail(BOOK_ID) } returns MutableStateFlow(bookDetail())

            val edits = mock<BookEditRepository>(MockMode.autoUnit)
            everySuspend { edits.setBookChapters(any(), any()) } calls { [_: BookId, c: List<ChapterInput>] ->
                saved += c
                saveResult
            }

            val engine = mock<PlayerEngine>(MockMode.autoUnit)
            every { engine.timeline } returns loadedTimeline

            val vm =
                ChapterEditorViewModel(
                    bookId = BOOK_ID,
                    bookRepository = books,
                    bookEditRepository = edits,
                    errorBus = errorBus,
                    engine = engine,
                    playerSession = session,
                    availabilities = availabilities,
                )
            return Triple(vm, mirror, saved)
        }

        test("state follows the local mirror until the first edit") {
            val [vm, mirror, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem() shouldBe ChapterEditorUiState.Loading
                    val ready = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    ready.chapters.size shouldBe 3
                    ready.isDirty shouldBe false

                    mirror.value = chapters(0L, 400_000L, 900_000L)

                    withClue("with no draft open, an incoming change is simply the new truth") {
                        awaitItem()
                            .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                            .chapters[1]
                            .startTime shouldBe 400_000L
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the book's own duration is used, not the last chapter's end") {
            // These differ whenever a chapter set does not reach the end of the audio. Deriving the
            // duration from the chapters would quietly shorten the book every time that happened,
            // and every clamp downstream would inherit the error.
            val [vm, _, _] = rig(initial = chapters(0L, 100_000L))
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .bookDurationMs shouldBe BOOK_MS
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("an edit forks a draft and marks it dirty") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.retitle("c1", "Renamed")

                    val edited = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    edited.chapters[1].title shouldBe "Renamed"
                    edited.isDirty shouldBe true
                    edited.canUndo shouldBe true
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("A SYNC FRAME MID-EDIT NEVER OVERWRITES THE DRAFT — it reports the disagreement") {
            val [vm, mirror, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c1", "Mine")
                    awaitItem()

                    mirror.value = chapters(0L, 555_000L, 900_000L)

                    val after = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    withClue("the user's work survives untouched") {
                        after.chapters[1].title shouldBe "Mine"
                        after.chapters[1].startTime shouldBe 300_000L
                    }
                    withClue("and they are told, rather than finding out by losing something") {
                        after.changedElsewhere shouldBe true
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("changedElsewhere clears itself when the draft is dropped — it is derived, not latched") {
            val [vm, mirror, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c1", "Mine")
                    awaitItem()
                    mirror.value = chapters(0L, 555_000L, 900_000L)
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().changedElsewhere shouldBe true

                    vm.resetToSource()

                    val after = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    after.changedElsewhere shouldBe false
                    after.isDirty shouldBe false
                    withClue("resetting adopts what the mirror now holds, not the stale fork point") {
                        after.chapters[1].startTime shouldBe 555_000L
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("undo steps back one edit at a time") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c1", "First")
                    awaitItem()
                    vm.retitle("c1", "Second")
                    awaitItem()

                    vm.undo()

                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[1].title shouldBe "First"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("an edit that cannot apply spends no undo frame") {
            // A nudge clamped at a neighbour is not an edit. Recording one would bury the user's
            // real change under a dead step and make the undo button lie about what it does.
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c1", "Real edit")
                    awaitItem()

                    vm.retitle("c1", "   ")

                    withClue("a blank title is refused, so state does not move at all") {
                        expectNoEvents()
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("saving sends the working set and drops the draft") {
            val [vm, _, saved] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c1", "Saved title")
                    awaitItem()

                    vm.save()

                    // isSaving true, then the post-save state.
                    var last = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    while (last.isSaving) last = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()

                    saved.single().single { it.id == "c1" }.title shouldBe "Saved title"
                    withClue("the draft is dropped: the repository already wrote it to Room") {
                        last.isDirty shouldBe false
                        last.canUndo shouldBe false
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("A FAILED SAVE COSTS THE USER NOTHING") {
            val [vm, _, _] = rig(saveResult = AppResult.Failure(BookError.InvalidInput(debugInfo = "nope")))
            runTest {
                // Asserted on the settled state rather than by awaiting an emission, because the
                // point of this test is that NOTHING changes — and a StateFlow does not re-emit an
                // identical value. Awaiting here would hang, and the hang would be the correct
                // behaviour wearing a failure's clothes.
                backgroundScope.launch { vm.state.collect {} }
                advanceUntilIdle()
                vm.retitle("c1", "Precious")
                advanceUntilIdle()

                vm.save()
                advanceUntilIdle()

                val settled = vm.state.value.shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                withClue("the edit is still there, still dirty, still undoable") {
                    settled.chapters[1].title shouldBe "Precious"
                    settled.isDirty shouldBe true
                    settled.canUndo shouldBe true
                }
                withClue("and the editor is no longer pretending to save") {
                    settled.isSaving shouldBe false
                }
            }
        }

        test("a failed save is announced once, as an event") {
            val [vm, _, _] = rig(saveResult = AppResult.Failure(BookError.InvalidInput(debugInfo = "nope")))
            runTest {
                backgroundScope.launch { vm.state.collect {} }
                advanceUntilIdle()

                vm.events.test {
                    vm.save()
                    advanceUntilIdle()
                    awaitItem().shouldBeInstanceOf<ChapterEditorEvent.SaveFailed>().error.shouldNotBeNull()
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("AN INVALID SET IS REFUSED LOCALLY AND NEVER REACHES THE WIRE") {
            // The realistic route here is a drift apply with mis-set anchors rewriting every
            // boundary at once. Without this check the set would be mapped onto ChapterInput,
            // whose `init` throws — inside the save coroutine, surfacing as a save that vanished.
            val [vm, _, saved] = rig()
            runTest {
                backgroundScope.launch { vm.state.collect {} }
                advanceUntilIdle()

                vm.replaceAll(
                    [
                        Chapter(id = "c0", title = "Fine", duration = 0L, startTime = 900_000L),
                        Chapter(id = "c1", title = "Out of order", duration = 0L, startTime = 300_000L),
                    ],
                )
                advanceUntilIdle()

                vm.events.test {
                    vm.save()
                    advanceUntilIdle()
                    awaitItem().shouldBeInstanceOf<ChapterEditorEvent.Invalid>().problems.shouldNotBeEmpty()
                    cancelAndIgnoreRemainingEvents()
                }

                withClue("nothing left the device") { saved.shouldBeEmpty() }
                withClue("and the user's work is still there to fix") {
                    vm.state.value
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .isDirty shouldBe true
                }
            }
        }

        test("a valid set still saves — the guard refuses the broken, not the ordinary") {
            val [vm, _, saved] = rig()
            runTest {
                backgroundScope.launch { vm.state.collect {} }
                advanceUntilIdle()
                vm.retitle("c1", "Perfectly fine")
                advanceUntilIdle()

                vm.save()
                advanceUntilIdle()

                saved.single().single { it.id == "c1" }.title shouldBe "Perfectly fine"
            }
        }

        test("a book with no chapters is the empty state, and still opens") {
            val [vm, _, _] = rig(initial = [])
            runTest {
                vm.state.test {
                    awaitItem()
                    val ready = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    withClue("never a dead end — the editor opens so the first boundary can be added") {
                        ready.isEmpty shouldBe true
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("close is idempotent, because three platforms all call it their own way") {
            val [vm, _, _] = rig()
            vm.close()
            vm.close()
        }

        // The row overflow's "Insert below" (spec §7.4): a new boundary halfway through this
        // chapter, so the split is visible in the list and can be refined from there.
        test("insert below splits the chapter at the middle of its span") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.insertBelow("c1", title = "New chapter")

                    val edited = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    edited.chapters.map { it.startTime } shouldBe [0L, 300_000L, 600_000L, 900_000L]
                    edited.chapters[2].title shouldBe "New chapter"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("insert below the last chapter splits what remains of the book") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.insertBelow("c2", title = "New chapter")

                    awaitItem()
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .chapters
                        .map { it.startTime } shouldBe [0L, 300_000L, 900_000L, 1_050_000L]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // "Play from here" (spec §7.4) is how the playhead reaches a boundary so snap-to-playhead
        // can take it — the precision instrument is useless if the listener cannot get there.
        test("play from here plays this book from the chapter's start, through the session") {
            runTest {
                val player = PlayerSessionRig(this)
                try {
                    player.withBook(BOOK_ID, durationMs = BOOK_MS)
                    runCurrent()
                    player.session.playBook(BookId(BOOK_ID), 0)
                    runCurrent()
                    val [vm, _, _] = rig(session = player.session)
                    vm.state.test {
                        awaitItem()
                        awaitItem()

                        vm.playFrom("c1")
                        runCurrent()

                        player.engine.calls.last() shouldBe "play"
                        player.engine.calls shouldContain "seekTo:300000"
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    player.close()
                }
            }
        }

        test("play from here never takes over another book that is playing") {
            runTest {
                val player = PlayerSessionRig(this)
                try {
                    player.withBook("some-other-book", durationMs = BOOK_MS)
                    runCurrent()
                    player.session.playBook(BookId("some-other-book"), 0)
                    runCurrent()
                    val callsBefore = player.engine.calls.toList()
                    val [vm, _, _] = rig(session = player.session)
                    vm.state.test {
                        awaitItem()
                        awaitItem()

                        vm.playFrom("c1")
                        runCurrent()

                        player.engine.calls shouldBe callsBefore
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    player.close()
                }
            }
        }

        // The lane's faint dividers (spec §7.3): where one audio file ends and the next begins.
        // Read from the player, so only while this book is the one loaded — another book's files
        // would draw boundaries that belong to different audio entirely.
        test("audio-file boundaries are offered while this book is the one loaded, and only then") {
            loadedTimeline.value = timelineFor(BOOK_ID, [segment("CD1/01.mp3", 0L), segment("CD2/01.mp3", 600_000L)])
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().fileBoundaries shouldBe
                        [TimelineFileBoundary("CD1/01.mp3", 0L), TimelineFileBoundary("CD2/01.mp3", 600_000L)]

                    loadedTimeline.value = timelineFor("another-book", [segment("x.mp3", 0L)])
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().fileBoundaries shouldBe []
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("locking a boundary pins it, and locking it again lets it go") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().lockedChapterIds.shouldBeEmpty()

                    vm.toggleLock("c1")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().lockedChapterIds shouldBe setOf("c1")

                    vm.toggleLock("c1")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().lockedChapterIds.shouldBeEmpty()
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a lock outlives an edit, because it is a decision about the boundary, not about the draft") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.toggleLock("c1")
                    awaitItem()

                    vm.retitle("c2", "Renamed")
                    val edited = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    withClue("editing a different chapter must not quietly release the pin") {
                        edited.lockedChapterIds shouldBe setOf("c1")
                    }

                    vm.undo()
                    withClue("undo steps back an edit; it does not un-decide a lock") {
                        awaitItem()
                            .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                            .lockedChapterIds shouldBe setOf("c1")
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a lock on a chapter that no longer exists is dropped, not carried") {
            // Derived by intersection rather than removed by hand, so there is no path where a
            // stale id survives — it would reach previewDrift naming a boundary that isn't there,
            // and quietly exempt nothing while claiming to exempt something.
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.toggleLock("c2")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().lockedChapterIds shouldBe setOf("c2")

                    vm.remove("c2")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().lockedChapterIds.shouldBeEmpty()
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        // ── markers ───────────────────────────────────────────────────────────────

        fun titled(vararg titles: String): List<Chapter> =
            titles
                .mapIndexed { i, title ->
                    Chapter(id = "c$i", title = title, duration = 0L, startTime = i * 100_000L)
                }.withDerivedDurations(BOOK_MS)

        test("starting a part is an undoable edit that reaches the wire on save") {
            val [vm, _, saved] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.startMarker("c1", ChapterMarkerTier.Part, "Part One")

                    val edited = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    edited.chapters[1].partTitle shouldBe "Part One"
                    edited.isDirty shouldBe true

                    vm.save()
                    testDispatcher.scheduler.advanceUntilIdle()
                    saved.single()[1].partTitle shouldBe "Part One"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("startMarker, saveMarker and removeMarker each act on their tier") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.startMarker("c0", ChapterMarkerTier.Book, "Book One")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[0].bookTitle shouldBe
                        "Book One"

                    vm.saveMarker("c0", ChapterMarkerTier.Book, "Book Two", toChapterId = "c0")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[0].bookTitle shouldBe
                        "Book Two"

                    vm.saveMarker("c0", ChapterMarkerTier.Book, "Book Two", toChapterId = "c2")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[2].bookTitle shouldBe
                        "Book Two"

                    vm.removeMarker("c2", ChapterMarkerTier.Book)
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[2].bookTitle shouldBe null
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("renaming a part leaves a book marker on the same chapter alone") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.startMarker("c1", ChapterMarkerTier.Book, "Book One")
                    awaitItem()
                    vm.startMarker("c1", ChapterMarkerTier.Part, "Part One")
                    awaitItem()

                    vm.saveMarker("c1", ChapterMarkerTier.Part, "Part Two", toChapterId = "c1")

                    val chapter = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[1]
                    chapter.partTitle shouldBe "Part Two"
                    chapter.bookTitle shouldBe "Book One"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the sheet's Save renames and moves as ONE undo step") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.startMarker("c0", ChapterMarkerTier.Part, "Part One")
                    awaitItem()

                    vm.saveMarker("c0", ChapterMarkerTier.Part, "Part Two", "c1")

                    val saved = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    saved.chapters.map { it.partTitle } shouldBe [null, "Part Two", null]

                    vm.undo()

                    val undone = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    undone.chapters.map { it.partTitle } shouldBe ["Part One", null, null]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("renaming a marker to blank is refused, not treated as removing it") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.startMarker("c1", ChapterMarkerTier.Part, "Part One")
                    awaitItem()

                    vm.saveMarker("c1", ChapterMarkerTier.Part, "   ", toChapterId = "c1")
                    vm.undo()

                    withClue("the refused save pushed no frame, so one undo reaches the start marker") {
                        awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[1].partTitle shouldBe null
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a save on a chapter with no such marker invents none, and forks no draft") {
            val [vm, mirror, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.saveMarker("c1", ChapterMarkerTier.Part, "Part One", toChapterId = "c1")
                    mirror.value = chapters(0L, 400_000L, 900_000L)

                    val after = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    after.chapters[1].partTitle shouldBe null
                    after.chapters[1].startTime shouldBe 400_000L
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("AN EDIT THAT CHANGES NOTHING FORKS NO DRAFT — the editor keeps following the mirror") {
            val [vm, mirror, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.retitle("c1", "Chapter 1")
                    mirror.value = chapters(0L, 400_000L, 900_000L)

                    val after = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    withClue("nothing was edited, so an incoming change is simply the new truth") {
                        after.chapters[1].startTime shouldBe 400_000L
                    }
                    withClue("and nothing is claimed to have changed behind the reader's back") {
                        after.changedElsewhere shouldBe false
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("undoing a delete brings back the marker on its own chapter, and off the next one") {
            val [vm, _, _] = rig()
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.startMarker("c1", ChapterMarkerTier.Part, "Part One")
                    awaitItem()

                    vm.remove("c1")
                    awaitItem()
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .chapters
                        .map { it.partTitle } shouldBe [null, "Part One"]

                    vm.undo()

                    awaitItem()
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .chapters
                        .map { it.partTitle } shouldBe [null, "Part One", null]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a book with two Part chapters is offered the suggestion, naming them") {
            val [vm, _, _] = rig(initial = titled("Credits", "Part I", "One", "Part II"))
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                        .shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                        .partSuggestion
                        .shouldNotBeNull()
                        .titles shouldBe ["Part I", "Part II"]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the suggestion is never applied on its own — nothing changes until it is accepted") {
            val [vm, _, _] = rig(initial = titled("Part I", "Part II"))
            runTest {
                vm.state.test {
                    awaitItem()
                    val offered = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    offered.isDirty shouldBe false
                    offered.chapters.map { it.partTitle } shouldBe [null, null]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("Use as parts marks every match as ONE undo step, and undoing brings the offer back") {
            val [vm, _, _] = rig(initial = titled("Credits", "Part I", "One", "Part II"))
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.acceptPartSuggestion()

                    val accepted = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    accepted.chapters.map { it.partTitle } shouldBe [null, "Part I", null, "Part II"]
                    withClue("the book now has markers, so there is nothing left to offer") {
                        accepted.partSuggestion shouldBe null
                    }

                    vm.undo()

                    val undone = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    undone.chapters.map { it.partTitle } shouldBe [null, null, null, null]
                    undone.canUndo shouldBe false
                    undone.partSuggestion.shouldNotBeNull()
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("Not now hides the suggestion for this session, and is not an edit") {
            val [vm, _, _] = rig(initial = titled("Part I", "Part II"))
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.dismissPartSuggestion()

                    val dismissed = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    dismissed.partSuggestion shouldBe null
                    dismissed.isDirty shouldBe false
                    dismissed.canUndo shouldBe false

                    vm.retitle("c0", "Credits")
                    withClue("an edit does not bring back what was dismissed") {
                        awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().partSuggestion shouldBe null
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            }
            withClue("a new session starts with the offer open: Not now was never stored") {
                val [fresh, _, _] = rig(initial = titled("Part I", "Part II"))
                runTest {
                    fresh.state.test {
                        awaitItem()
                        awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().partSuggestion.shouldNotBeNull()
                        cancelAndIgnoreRemainingEvents()
                    }
                }
            }
        }

        test("the default marker name reads the book being edited") {
            val [vm, _, _] = rig(initial = titled("Part I", "One"))
            runTest {
                vm.state.test {
                    awaitItem()
                    val editing = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()

                    editing.defaultMarkerTitle("c0", ChapterMarkerTier.Part, "Part") shouldBe "Part I"
                    editing.defaultMarkerTitle("c1", ChapterMarkerTier.Part, "Part") shouldBe "Part 1"
                    editing.defaultMarkerTitle("c1", ChapterMarkerTier.Book, "Book") shouldBe "Book 1"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the outline has a chapter named for its part on the part's header, and the chapters still have it") {
            val [vm, _, _] = rig(initial = titled("Part I", "One"))
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.startMarker("c0", ChapterMarkerTier.Part, "Part I")

                    val editing = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    editing.outline
                        .filterIsInstance<ChapterOutlineRow.PartHeader>()
                        .mapNotNull { it.mergedTrack }
                        .map { it.chapter.id } shouldBe ["c0"]
                    editing.outline
                        .filterIsInstance<ChapterOutlineRow.ChapterRow>()
                        .map { it.chapter.id } shouldBe ["c1"]
                    editing.chapters.map { it.id } shouldBe ["c0", "c1"]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("on a server without part and book titles no marker can be changed, and none is suggested") {
            val availabilities = FakeFeatureAvailabilities()
            availabilities[ServerFeature.CHAPTER_HEADINGS] = FeatureAvailability.ServerUnknown
            val titled =
                chapters(0L, 300_000L, 900_000L).mapIndexed { index, chapter ->
                    if (index == 1) chapter.copy(title = "Part Two", partTitle = "Part Two") else chapter
                }
            val [vm, _, _] = rig(initial = titled, availabilities = availabilities)
            runTest {
                vm.state.test {
                    awaitItem()
                    val before = awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()
                    before.headings shouldBe FeatureAvailability.ServerUnknown
                    before.partSuggestion shouldBe null

                    vm.startMarker("c0", ChapterMarkerTier.Part, "Part One")
                    vm.saveMarker("c1", ChapterMarkerTier.Part, "Renamed", toChapterId = "c2")
                    vm.removeMarker("c1", ChapterMarkerTier.Part)
                    vm.acceptPartSuggestion()
                    expectNoEvents()

                    availabilities[ServerFeature.CHAPTER_HEADINGS] = FeatureAvailability.Available
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().headings.isAvailable shouldBe true
                    vm.startMarker("c0", ChapterMarkerTier.Part, "Part One")
                    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>().chapters[0].partTitle shouldBe "Part One"
                }
            }
        }

        test("saving on a server that keeps no part and book titles says they weren't saved") {
            val availabilities = FakeFeatureAvailabilities()
            val errorBus = ErrorBus()
            val titled = chapters(0L, 300_000L, 900_000L).mapIndexed { i, c -> if (i == 0) c.copy(partTitle = "Part I") else c }
            val [vm, _, _] = rig(initial = titled, availabilities = availabilities, errorBus = errorBus)
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    availabilities[ServerFeature.CHAPTER_HEADINGS] =
                        FeatureAvailability.NeedsNewerServer("0.9.2", serverVersion = "0.9.1", isAdmin = false)
                    awaitItem()
                    errorBus.errors.test {
                        vm.save()
                        awaitItem().shouldBeInstanceOf<TransportError.ChapterTitlesNotKept>()
                    }
                    vm.events.test { awaitItem() shouldBe ChapterEditorEvent.Saved }
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("saving says nothing more when there are no titles to lose, or the server keeps them") {
            val old = FakeFeatureAvailabilities()
            old[ServerFeature.CHAPTER_HEADINGS] =
                FeatureAvailability.NeedsNewerServer("0.9.2", serverVersion = "0.9.1", isAdmin = false)
            val plain = chapters(0L, 300_000L)
            [plain to old, plain.map { it.copy(partTitle = "Part I") } to FakeFeatureAvailabilities()]
                .forEach { [chapters, availabilities] ->
                    val errorBus = ErrorBus()
                    val [vm, _, _] = rig(initial = chapters, availabilities = availabilities, errorBus = errorBus)
                    runTest {
                        vm.state.test {
                            awaitItem()
                            awaitItem()
                            errorBus.errors.test {
                                vm.save()
                                vm.events.test { awaitItem() shouldBe ChapterEditorEvent.Saved }
                                expectNoEvents()
                            }
                            cancelAndIgnoreRemainingEvents()
                        }
                    }
                }
        }

        test("a choice for the track below a part is one undo step, and is sent on save") {
            val [vm, _, saved] = rig(initial = harbours())
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()

                    vm.turnTrackBelow("c0")
                    awaitEditing().trackBelow("c0") shouldBe
                        TrackBelow(PartOpening.SEPARATE, isMerged = false, namesMatch = true)
                    vm.undo()
                    awaitEditing().trackBelow("c0") shouldBe
                        TrackBelow(PartOpening.AUTOMATIC, isMerged = true, namesMatch = true)
                    vm.chooseTrackBelow("c1", PartOpening.MERGED)
                    awaitEditing().trackBelow("c1") shouldBe
                        TrackBelow(PartOpening.MERGED, isMerged = true, namesMatch = false)
                    vm.save()
                    advanceUntilIdle()
                    cancelAndIgnoreRemainingEvents()
                }
            }
            withClue("the part nobody touched here says nothing, so it can't undo what another device chose for it") {
                saved.single().map { it.partOpening } shouldBe [null, PartOpening.MERGED]
            }
        }

        test("AN EDIT NEVER SENDS A CHOICE IT DIDN'T MAKE, and does send the way back to Automatic") {
            val merged = harbours().map { it.copy(partOpening = PartOpening.MERGED) }
            val [vm, _, saved] = rig(initial = merged)
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitItem()
                    vm.retitle("c0", "The Harbour")
                    awaitItem()
                    vm.chooseTrackBelow("c1", PartOpening.AUTOMATIC)
                    awaitItem()
                    vm.save()
                    advanceUntilIdle()
                    cancelAndIgnoreRemainingEvents()
                }
            }
            saved.single().map { it.partOpening } shouldBe [null, PartOpening.AUTOMATIC]
        }

        test("Edit part's Save sets name, place and choice as ONE undo step, the choice on the track it starts at now") {
            val [vm, _, _] = rig(initial = chapters(0L, 300_000L).map { it.copy(partTitle = "Part One".takeIf { _ -> it.id == "c0" }) })
            runTest {
                vm.state.test {
                    awaitItem()
                    val before = awaitEditing().chapters

                    vm.saveMarker("c0", ChapterMarkerTier.Part, "Part 1", toChapterId = "c1", trackBelow = PartOpening.MERGED)

                    val after = awaitEditing()
                    after.chapters.map { it.partTitle } shouldBe [null, "Part 1"]
                    after.chapters.map { it.partOpening } shouldBe [PartOpening.AUTOMATIC, PartOpening.MERGED]
                    vm.undo()
                    awaitEditing().chapters shouldBe before
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a marker that can't move onto another part's track leaves that part's choice alone") {
            val [vm, _, _] = rig(initial = chapters(0L, 300_000L).map { it.copy(partTitle = "Part ${it.id}") })
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitEditing()

                    vm.saveMarker("c0", ChapterMarkerTier.Part, "Part 1", toChapterId = "c1", trackBelow = PartOpening.MERGED)

                    val after = awaitEditing().chapters
                    after.map { it.partTitle } shouldBe ["Part 1", "Part c1"]
                    after.map { it.partOpening } shouldBe [PartOpening.AUTOMATIC, PartOpening.AUTOMATIC]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("on a server that can't keep a choice nothing can be chosen, and the part can still be edited") {
            val old = FakeFeatureAvailabilities()
            val needsNewer = FeatureAvailability.NeedsNewerServer(null, serverVersion = "0.9.21", isAdmin = true)
            old[ServerFeature.PART_OPENING] = needsNewer
            val [vm, _, _] = rig(initial = harbours(), availabilities = old)
            runTest {
                vm.state.test {
                    awaitItem()
                    awaitEditing().partOpenings shouldBe needsNewer

                    vm.turnTrackBelow("c0")
                    vm.chooseTrackBelow("c1", PartOpening.MERGED)
                    expectNoEvents()
                    vm.saveMarker("c0", ChapterMarkerTier.Part, "Part 1", toChapterId = "c0", trackBelow = PartOpening.MERGED)

                    val chapter = awaitEditing().chapters.first()
                    chapter.partTitle shouldBe "Part 1"
                    chapter.partOpening shouldBe PartOpening.AUTOMATIC
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("the sheet can ask what would become of a track before anything is saved") {
            val editing = ChapterEditorUiState.Editing(bookTitle = "The Long Orbit", chapters = harbours(), bookDurationMs = BOOK_MS)

            editing.trackBelowIf("c0", "Another name", PartOpening.AUTOMATIC) shouldBe
                TrackBelow(PartOpening.AUTOMATIC, isMerged = false, namesMatch = false)
            editing.trackBelowIf("c0", " part one ", PartOpening.AUTOMATIC) shouldBe
                TrackBelow(PartOpening.AUTOMATIC, isMerged = true, namesMatch = true)
            editing.trackBelow("nope") shouldBe null
        }
    })

private suspend fun ReceiveTurbine<ChapterEditorUiState>.awaitEditing(): ChapterEditorUiState.Editing =
    awaitItem().shouldBeInstanceOf<ChapterEditorUiState.Editing>()

/** Two parts: the first opens with a track of its own name, the second with a track called something else. */
private fun harbours(): List<Chapter> =
    [
        Chapter(id = "c0", title = "Part One", duration = 0L, startTime = 0L, partTitle = "Part One"),
        Chapter(id = "c1", title = "Lamplight", duration = 0L, startTime = 300_000L, partTitle = "Part Two"),
    ].withDerivedDurations(BOOK_MS)
