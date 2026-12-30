package com.calypsan.listenup.client.presentation.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.seriesdetail.harbourLibrary
import com.calypsan.listenup.client.presentation.seriesdetail.harbourOrder
import com.calypsan.listenup.client.presentation.seriesdetail.harbourSeries
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Making a part of a book in the editor, from a run of its chapters, and changing it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingOrderEditorPartsTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        // ── Choosing the chapters ───────────────────────────────────────────────

        test("the first tap is where the part starts, the second where it ends") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.chooser.run {
                    bookTitle shouldBe "old-quay"
                    purpose shouldBe PartChooserPurpose.Add
                    marker shouldBe PartEnd.First
                    chapters.map { it.number to it.title } shouldContainExactly
                        [1 to "Preface", 2 to "The Ferry", 3 to "Chapter 1", 4 to "Chapter 2", 5 to "The Lamp"]
                    canFinish shouldBe false
                }

                editor.on(PartChooserEvent.PickChapter(1))
                editor.chooser.run {
                    first?.title shouldBe "The Ferry"
                    last.shouldBeNull()
                    marker shouldBe PartEnd.Last
                    name shouldBe "The Ferry"
                }

                editor.on(PartChooserEvent.PickChapter(3))
                editor.chooser.run {
                    last?.title shouldBe "Chapter 2"
                    chapters.filter { it.isInPart }.map { it.index } shouldContainExactly [1, 2, 3]
                    chapterCount shouldBe 3
                    durationMs shouldBe 3 * MINUTE
                    canFinish shouldBe true
                }
            }
        }

        test("one chapter is enough") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.PickChapter(4))

                editor.chooser.run {
                    chapterCount shouldBe 1
                    durationMs shouldBe MINUTE
                    canFinish shouldBe true
                }
                editor.on(PartChooserEvent.Done)

                editor.parts.single().run {
                    name shouldBe "The Lamp"
                    first.number shouldBe 5
                    last.number shouldBe 5
                }
            }
        }

        test("either end can be chosen again, and a tap before the first moves the first") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.PickChapter(2))
                editor.on(PartChooserEvent.PickChapter(3))

                editor.on(PartChooserEvent.PickChapter(1))
                editor.chooser.ends shouldBe (1 to 3)

                editor.on(PartChooserEvent.MoveMarker(PartEnd.First))
                editor.on(PartChooserEvent.PickChapter(4))
                editor.chooser.ends shouldBe (4 to null)
            }
        }

        test("the search finds a chapter by name or number, and a tap closes it") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))

                editor.on(PartChooserEvent.ChangeQuery("lamp "))
                editor.chooser.chapters.map { it.index } shouldContainExactly [4]
                editor.on(PartChooserEvent.ChangeQuery("2"))
                editor.chooser.chapters.map { it.title } shouldContainExactly ["The Ferry", "Chapter 2"]
                editor.on(PartChooserEvent.ChangeQuery("nothing like it"))
                editor.chooser.chapters.shouldBeEmpty()

                editor.on(PartChooserEvent.ChangeQuery("ferry"))
                editor.on(PartChooserEvent.PickChapter(1))
                editor.chooser.query shouldBe ""
                editor.chooser.chapters.size shouldBe 5
            }
        }

        test("a typed name stays when the chapters change; one left blank is the first chapter's") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.PickChapter(1))
                editor.on(PartChooserEvent.Rename("My ferry"))
                editor.on(PartChooserEvent.MoveMarker(PartEnd.First))
                editor.on(PartChooserEvent.PickChapter(2))
                editor.chooser.name shouldBe "My ferry"

                editor.on(PartChooserEvent.Rename("n".repeat(201)))
                editor.chooser.isNameTooLong shouldBe true
                editor.chooser.canFinish shouldBe false

                editor.on(PartChooserEvent.Rename(" "))
                editor.chooser.canFinish shouldBe true
                editor.on(PartChooserEvent.Done)
                editor.parts.single().name shouldBe "Chapter 1"
            }
        }

        test("chapters another part already has are named, and are fine") {
            runTest {
                val editor = openWithTales(ferry)
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.PickChapter(3))
                editor.on(PartChooserEvent.PickChapter(4))

                editor.chooser.overlaps shouldContainExactly [PartOverlapUi("The Ferry", ShownChapters(4, 4))]
                editor.chooser.canFinish shouldBe true

                editor.on(PartChooserEvent.OpenForRow("ferry"))
                editor.chooser.overlaps.shouldBeEmpty()
            }
        }

        // ── Adding ──────────────────────────────────────────────────────────────

        test("a part goes right behind the book it was made from, which stays, and Undo takes it out again") {
            runTest {
                val editor = openWithTales()

                editor.viewModel.partsAdded.test {
                    editor.addFerry()
                    val added = awaitItem()
                    added.names shouldContainExactly ["The Ferry"]
                    added.bookCount shouldBe 0
                    editor.titles shouldContainExactly
                        ["salt-road", "old-quay", "The Ferry", "fog-signals", "glass-boats"]
                    editor.viewModel.partChooser.value shouldBe PartChooserUiState.Closed

                    editor.viewModel.undoPartsAdded(added.undo)
                    editor.viewModel.undoPartsAdded(added.undo)
                    editor.testScope.advanceUntilIdle()
                    expectNoEvents()
                }
                editor.titles shouldContainExactly ["salt-road", "old-quay", "fog-signals", "glass-boats"]
            }
        }

        test("a part that can't be saved leaves the chooser as it was") {
            runTest {
                val editor = openWithTales()
                editor.failWith(TransportError.NetworkUnavailable())
                editor.addFerry()

                editor.chooser.isSaving shouldBe false
                editor.chooser.ends shouldBe (1 to 3)

                editor.failWith(null)
                editor.on(PartChooserEvent.Done)
                editor.parts.single().name shouldBe "The Ferry"
            }
        }

        test("a part of a book from the list goes in with the books chosen there, in the list's order, with one Undo") {
            runTest {
                val editor = openWithTales()
                editor.viewModel.toggleBook("tide-tables")
                editor.on(PartChooserEvent.OpenForBook("north-pier"))
                editor.chooser.purpose shouldBe PartChooserPurpose.Use
                editor.on(PartChooserEvent.PickChapter(1))
                editor.on(PartChooserEvent.PickChapter(3))
                editor.on(PartChooserEvent.Done)

                editor.picker.run {
                    selectedCount shouldBe 2
                    selectedParts shouldBe 1
                }
                editor.pickable("north-pier").run {
                    isSelected shouldBe true
                    partNames shouldContainExactly ["The Ferry"]
                }
                editor.titles.size shouldBe 4

                editor.viewModel.partsAdded.test {
                    editor.viewModel.addSelectedBooks()
                    val added = awaitItem()
                    added.names shouldContainExactly ["The Ferry"]
                    added.bookCount shouldBe 1
                    editor.testScope.advanceUntilIdle()
                    editor.titles.drop(4) shouldContainExactly ["The Ferry", "tide-tables"]
                    editor.picker.selectedCount shouldBe 0

                    editor.viewModel.undoPartsAdded(added.undo)
                    editor.testScope.advanceUntilIdle()
                }
                editor.titles.size shouldBe 4
            }
        }

        test("a part of a book that is in the order can be added from the list too, and Change opens it as it was") {
            runTest {
                val editor = openWithTales()
                editor.pickable("old-quay").run {
                    isSelectable shouldBe false
                    hasParts shouldBe true
                }
                editor.on(PartChooserEvent.OpenForBook("old-quay"))
                editor.on(PartChooserEvent.PickChapter(1))
                editor.on(PartChooserEvent.PickChapter(3))
                editor.on(PartChooserEvent.Done)

                editor.on(PartChooserEvent.OpenForBook("old-quay"))
                editor.chooser.ends shouldBe (1 to 3)
                editor.chooser.name shouldBe "The Ferry"
                editor.on(PartChooserEvent.Close)

                editor.viewModel.chooseWholeBook("north-pier")
                editor.viewModel.toggleBook("old-quay")
                advanceUntilIdle()
                editor.pickable("old-quay").isSelected shouldBe false
                editor.pickable("north-pier").isSelected shouldBe true
            }
        }

        // ── Whole stories ───────────────────────────────────────────────────────

        test("a book that looks like a collection offers its stories first, none of them chosen") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.stories.run {
                    stories.map { it.name to it.chapters } shouldContainExactly
                        ["The Ferry" to ShownChapters(1, 2), "Lucky Tom" to ShownChapters(3, 3), "The Lamp" to ShownChapters(4, 5)]
                    stories.map { it.durationMs } shouldContainExactly [20 * MINUTE, 40 * MINUTE, 50 * MINUTE]
                    chosenCount shouldBe 0
                    bookLeaves shouldBe false
                    canFinish shouldBe false
                }
            }
        }

        test("some stories go in behind their book, in the book's order") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.ToggleStory(2))
                editor.on(PartChooserEvent.ToggleStory(0))
                editor.stories.bookLeaves shouldBe false
                editor.on(PartChooserEvent.Done)

                editor.titles shouldContainExactly
                    ["salt-road", "old-quay", "The Ferry", "The Lamp", "fog-signals", "glass-boats"]
            }
        }

        test("all of them take the book's place, and one Undo brings the book back where it was") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.viewModel.partsAdded.test {
                    editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                    editor.on(PartChooserEvent.SelectAllStories(true))
                    editor.stories.bookLeaves shouldBe true
                    editor.on(PartChooserEvent.Done)

                    val added = awaitItem()
                    added.names.size shouldBe 3
                    editor.titles shouldContainExactly
                        ["salt-road", "The Ferry", "Lucky Tom", "The Lamp", "fog-signals", "glass-boats"]

                    editor.viewModel.undoPartsAdded(added.undo)
                    editor.testScope.advanceUntilIdle()
                }
                editor.titles shouldContainExactly ["salt-road", "old-quay", "fog-signals", "glass-boats"]
            }
        }

        test("Undo of a split finds the book's place again when what was above it has gone") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                val rest = editor.titles.drop(1)
                editor.viewModel.partsAdded.test {
                    editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                    editor.on(PartChooserEvent.SelectAllStories(true))
                    editor.on(PartChooserEvent.Done)
                    val added = awaitItem()
                    editor.viewModel.removeEntry("ultimate-0")
                    editor.testScope.advanceUntilIdle()
                    editor.viewModel.undoPartsAdded(added.undo)
                    editor.testScope.advanceUntilIdle()
                    editor.titles shouldContainExactly rest
                }
            }
        }

        test("Undo of a split goes behind a book above it that was removed before and is back") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                val before = editor.titles
                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-0")
                    editor.testScope.advanceUntilIdle()
                    val removed = awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>()
                    editor.viewModel.partsAdded.test {
                        editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                        editor.on(PartChooserEvent.SelectAllStories(true))
                        editor.on(PartChooserEvent.Done)
                        val added = awaitItem()
                        editor.viewModel.undoRemove(removed.undo)
                        editor.testScope.advanceUntilIdle()
                        editor.viewModel.undoPartsAdded(added.undo)
                        editor.testScope.advanceUntilIdle()
                    }
                }
                editor.titles shouldContainExactly before
            }
        }

        test("Undo of a split goes behind the stories that the book above it was split into since") {
            runTest {
                val editor = openWithTales(collection = winterTales, divides = setOf("salt-road", "old-quay"))
                editor.viewModel.partsAdded.test {
                    editor.splitWhole("ultimate-1")
                    val lower = awaitItem()
                    editor.splitWhole("ultimate-0")
                    val upper = awaitItem()
                    val stories = editor.titles.take(3)

                    editor.viewModel.undoPartsAdded(lower.undo)
                    editor.testScope.advanceUntilIdle()
                    editor.titles shouldContainExactly stories + listOf("old-quay", "fog-signals", "glass-boats")

                    editor.viewModel.undoPartsAdded(upper.undo)
                    editor.testScope.advanceUntilIdle()
                    editor.titles shouldContainExactly ["salt-road", "old-quay", "fog-signals", "glass-boats"]
                }
            }
        }

        test("a book removed from under the stories of a split goes back under the book, once the split is undone") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                val before = editor.titles
                editor.viewModel.partsAdded.test {
                    editor.splitWhole("ultimate-1")
                    val added = awaitItem()
                    editor.viewModel.events.test {
                        editor.viewModel.removeEntry("ultimate-2")
                        editor.testScope.advanceUntilIdle()
                        val removed = awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>()
                        editor.viewModel.undoPartsAdded(added.undo)
                        editor.testScope.advanceUntilIdle()
                        editor.viewModel.undoRemove(removed.undo)
                        editor.testScope.advanceUntilIdle()
                    }
                }
                editor.titles shouldContainExactly before
            }
        }

        test("the switch decides whether the book leaves, whatever is chosen after it") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.SelectAllStories(true))
                editor.on(PartChooserEvent.TakeBookOut(false))
                editor.on(PartChooserEvent.ToggleStory(0))
                editor.on(PartChooserEvent.ToggleStory(0))
                editor.stories.bookLeaves shouldBe false

                editor.on(PartChooserEvent.TakeBookOut(true))
                editor.on(PartChooserEvent.SelectAllStories(false))
                editor.on(PartChooserEvent.ToggleStory(1))
                editor.on(PartChooserEvent.Done)
                editor.titles shouldContainExactly ["salt-road", "Lucky Tom", "fog-signals", "glass-boats"]
            }
        }

        test("the chapters are one step away, and the stories are still there on the way back") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.ToggleStory(1))
                editor.on(PartChooserEvent.ChooseChapters)
                editor.chooser.hasStories shouldBe true
                editor.on(PartChooserEvent.PickChapter(1))
                editor.on(PartChooserEvent.ChooseStories)
                editor.stories.chosenCount shouldBe 1
                editor.on(PartChooserEvent.ChooseChapters)
                editor.on(PartChooserEvent.Done)

                editor.parts
                    .single()
                    .first.number shouldBe 2
            }
        }

        test("stories chosen in the list of books are chosen when it is opened again") {
            runTest {
                val editor = openWithTales(collection = winterTales)
                editor.on(PartChooserEvent.OpenForBook("north-pier"))
                editor.stories.bookLeaves.shouldBeNull()
                editor.on(PartChooserEvent.ToggleStory(0))
                editor.on(PartChooserEvent.ToggleStory(2))
                editor.on(PartChooserEvent.Done)
                editor.pickable("north-pier").partNames shouldContainExactly ["The Ferry", "The Lamp"]
                editor.picker.selectedParts shouldBe 2

                editor.on(PartChooserEvent.OpenForBook("north-pier"))
                editor.stories.stories
                    .filter { it.isChosen }
                    .map { it.index } shouldContainExactly [0, 2]

                editor.on(PartChooserEvent.ChooseChapters)
                editor.on(PartChooserEvent.PickChapter(1))
                editor.on(PartChooserEvent.Done)
                editor.on(PartChooserEvent.OpenForBook("north-pier"))
                editor.chooser.ends shouldBe (1 to 1)
            }
        }

        // ── Changing and removing ───────────────────────────────────────────────

        test("a part opens with its name and chapters, and is changed in its place") {
            runTest {
                val editor = openWithTales(ferry)
                editor.on(PartChooserEvent.OpenForRow("ferry"))
                editor.chooser.run {
                    purpose shouldBe PartChooserPurpose.Change
                    name shouldBe "The Ferry"
                    ends shouldBe (1 to 3)
                    hasLostChapters shouldBe false
                }

                editor.on(PartChooserEvent.Rename("The Crossing"))
                editor.on(PartChooserEvent.PickChapter(2))
                editor.on(PartChooserEvent.Done)

                editor.parts.single().run {
                    id.value shouldBe "ferry"
                    name shouldBe "The Crossing"
                    last.number shouldBe 3
                }
                editor.viewModel.partChooser.value shouldBe PartChooserUiState.Closed
            }
        }

        test("a part that lost its chapters asks for them again, and keeps its name") {
            runTest {
                val lost =
                    ferry.copy(
                        first = ReadingOrderPartChapter(number = 9, title = "Gone", startMs = 1),
                        hasLostChapters = true,
                    )
                val editor = openWithTales(lost)
                editor.ready.rows
                    .last()
                    .part
                    .shouldNotBeNull()
                    .hasLostChapters shouldBe true
                editor.on(PartChooserEvent.OpenForRow("ferry"))

                editor.chooser.run {
                    hasLostChapters shouldBe true
                    ends shouldBe (null to null)
                    marker shouldBe PartEnd.First
                    name shouldBe "The Ferry"
                    canFinish shouldBe false
                }
                editor.on(PartChooserEvent.PickChapter(1))
                editor.chooser.hasLostChapters shouldBe false
            }
        }

        test("a part that lost only its last chapter asks for that, and saves nothing until it is chosen") {
            runTest {
                val lost =
                    ferry.copy(
                        last = ReadingOrderPartChapter(number = 9, title = "Gone", startMs = 1),
                        hasLostChapters = true,
                    )
                val editor = openWithTales(lost)
                editor.on(PartChooserEvent.OpenForRow("ferry"))
                editor.chooser.run {
                    hasLostChapters shouldBe true
                    ends shouldBe (1 to null)
                    marker shouldBe PartEnd.Last
                    canFinish shouldBe false
                }

                editor.on(PartChooserEvent.Rename("The Crossing"))
                editor.on(PartChooserEvent.Done)
                editor.parts.single() shouldBe lost
                editor.on(PartChooserEvent.MoveMarker(PartEnd.First))
                editor.on(PartChooserEvent.PickChapter(2))
                editor.chooser.canFinish shouldBe false

                editor.on(PartChooserEvent.PickChapter(3))
                editor.chooser.run {
                    hasLostChapters shouldBe false
                    canFinish shouldBe true
                }
                editor.on(PartChooserEvent.Done)
                editor.parts.single().run {
                    name shouldBe "The Crossing"
                    [first.number, last.number] shouldBe [3, 4]
                }
            }
        }

        test("a part that lost only its first chapter keeps its last one when a new first is chosen") {
            runTest {
                val lost =
                    ferry.copy(
                        first = ReadingOrderPartChapter(number = 9, title = "Gone", startMs = 1),
                        hasLostChapters = true,
                    )
                val lastIndex = lost.last.number - 1
                val editor = openWithTales(lost)
                editor.on(PartChooserEvent.OpenForRow("ferry"))
                editor.on(PartChooserEvent.PickChapter(1))
                editor.chooser.ends shouldBe (1 to lastIndex)

                editor.on(PartChooserEvent.Close)
                editor.on(PartChooserEvent.OpenForRow("ferry"))
                editor.on(PartChooserEvent.PickChapter(lastIndex + 1))
                editor.chooser.ends shouldBe (lastIndex + 1 to null)
            }
        }

        test("a removed part comes back as the same entry, where it was") {
            runTest {
                val editor = openWithTales(ferry)
                editor.viewModel.events.test {
                    editor.viewModel.moveToTop("ferry")
                    editor.viewModel.moveDown("ferry")
                    advanceUntilIdle()
                    skipItems(2)
                    editor.viewModel.removeEntry("ferry")
                    val removed = awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>()
                    removed.title shouldBe "The Ferry"
                    editor.viewModel.undoRemove(removed.undo)
                    advanceUntilIdle()
                }

                editor.ready.rows.map { it.entryId } shouldContainExactly
                    ["ultimate-0", "ferry", "ultimate-1", "ultimate-2", "ultimate-3"]
            }
        }

        // ── What is offered ─────────────────────────────────────────────────────

        test("only a whole book with several chapters offers a part of it") {
            runTest {
                val editor = openWithTales(ferry)

                editor.ready.rows
                    .filter(editor.ready::offersPartOf)
                    .map { it.entryId } shouldContainExactly ["ultimate-1"]
            }
        }

        test("a server that takes no parts opens no chooser, and both lists say why") {
            runTest {
                val editor = openWithTales()
                val tooOld = FeatureAvailability.NeedsNewerServer(neededVersion = "2.0", serverVersion = "1.0", isAdmin = false)
                editor.availabilities[ServerFeature.READING_ORDER_PARTS] = tooOld
                advanceUntilIdle()

                editor.ready.partsSupport shouldBe tooOld
                editor.picker.partsSupport shouldBe tooOld
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.on(PartChooserEvent.OpenForBook("north-pier"))
                editor.viewModel.partChooser.value shouldBe PartChooserUiState.Closed
            }
        }

        test("the chooser closes when its row leaves the order on another device") {
            runTest {
                val editor = openWithTales()
                editor.on(PartChooserEvent.OpenForRow("ultimate-1"))
                editor.echo { order -> order.copy(entries = order.entries.filterNot { it.id.value == "ultimate-1" }) }
                advanceUntilIdle()

                editor.viewModel.partChooser.value shouldBe PartChooserUiState.Closed
            }
        }
    })

private const val MINUTE = 60_000L

/** Too short to be taken for stories. "The Ferry" runs over the second to the fourth chapter, "The Lamp" is the fifth. */
private val tales: List<Chapter> =
    ["Preface", "The Ferry", "Chapter 1", "Chapter 2", "The Lamp"].mapIndexed { index, title ->
        Chapter(id = title, title = title, duration = MINUTE, startTime = index * MINUTE)
    }

/** Three stories, long enough not to be a novel's chapters. */
private val winterTales: List<Chapter> =
    [
        "The Ferry" to 0..10,
        "Chapter 2" to 10..20,
        "Lucky Tom" to 20..60,
        "The Lamp" to 60..100,
        "Chapter 2" to 100..110,
    ].mapIndexed { index, [title, minutes] ->
        Chapter(
            id = "$index",
            title = title,
            duration = (minutes.last - minutes.first) * MINUTE,
            startTime = minutes.first * MINUTE,
        )
    }

private val ferry =
    ReadingOrderEntry.Part(
        id = ReadingOrderEntryId("ferry"),
        bookId = BookId("old-quay"),
        name = "The Ferry",
        first = ReadingOrderPartChapter(number = 2, title = "The Ferry", startMs = MINUTE),
        last = ReadingOrderPartChapter(number = 4, title = "Chapter 2", startMs = 3 * MINUTE),
        endMs = 4 * MINUTE,
    )

/** The editor, with "old-quay", in the order, and "north-pier", which isn't, holding [tales]; [parts] are in the order. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.openWithTales(
    vararg parts: ReadingOrderEntry.Part,
    collection: List<Chapter> = tales,
    divides: Set<String> = setOf("old-quay", "north-pier"),
): OpenEditor {
    val order = harbourOrder.copy(entries = harbourOrder.entries + parts)
    val books = harbourLibrary.map { it.copy(duration = collection.sumOf(Chapter::duration)) }
    val editor =
        openEditor(
            readingOrders = ReadingOrders([order]),
            cosmere = books,
            series = harbourSeries,
            chapters = divides.associateWith { collection },
        )
    editor.orders.dividableBooks.value = divides.mapTo(HashSet(), ::BookId)
    backgroundScope.launch { editor.viewModel.partChooser.collect { } }
    advanceUntilIdle()
    return editor
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun OpenEditor.on(event: PartChooserEvent) {
    viewModel.onPartChooserEvent(event)
    testScope.advanceUntilIdle()
}

/** Puts all the stories of the book [entryId] in its place. */
private fun OpenEditor.splitWhole(entryId: String) {
    on(PartChooserEvent.OpenForRow(entryId))
    on(PartChooserEvent.SelectAllStories(true))
    on(PartChooserEvent.Done)
}

private fun OpenEditor.addFerry() {
    on(PartChooserEvent.OpenForRow("ultimate-1"))
    on(PartChooserEvent.PickChapter(1))
    on(PartChooserEvent.PickChapter(3))
    on(PartChooserEvent.Done)
}

private val OpenEditor.chooser get() = viewModel.partChooser.value.shouldBeInstanceOf<PartChooserUiState.Chapters>()

private val OpenEditor.stories get() = viewModel.partChooser.value.shouldBeInstanceOf<PartChooserUiState.Stories>()

private val PartChooserUiState.Chapters.ends: Pair<Int?, Int?> get() = first?.index to last?.index

private val OpenEditor.titles get() = ready.rows.map { it.title }

private val OpenEditor.parts get() =
    orders.readingOrders.value.orders
        .single()
        .entries
        .filterIsInstance<ReadingOrderEntry.Part>()

private fun OpenEditor.pickable(bookId: String) = picker.groups.flatMap { it.books }.first { it.book.id.value == bookId }
