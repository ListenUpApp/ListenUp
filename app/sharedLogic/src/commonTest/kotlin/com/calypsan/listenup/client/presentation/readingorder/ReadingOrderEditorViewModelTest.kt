package com.calypsan.listenup.client.presentation.readingorder

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.choice
import com.calypsan.listenup.client.presentation.seriesdetail.library
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.SeriesId
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Duration.Companion.seconds

/** Editing one reading order of the small Cosmere library: its name, its books and their sequence, and its end. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingOrderEditorViewModelTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        // ── What it shows ───────────────────────────────────────────────────────

        test("the order opens with its name, its series, and its books numbered and placed") {
            runTest {
                val editor = openEditor()

                editor.ready.name shouldBe "Ultimate Read Order"
                editor.ready.seriesName shouldBe "Cosmere"
                editor.ready.rows.map { Triple(it.entryId, it.number, it.book.id.value) } shouldContainExactly
                    [
                        Triple("ultimate-0", 1, "elantris"),
                        Triple("ultimate-1", 2, "final-empire"),
                        Triple("ultimate-2", 3, "secret-history"),
                        Triple("ultimate-3", 4, "alloy"),
                    ]
                editor.ready.rows.map { it.place } shouldContainExactly
                    [
                        BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
                        BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "1"),
                        BookPlaceUi("Mistborn", isAlsoIn = true, sequence = null),
                        BookPlaceUi("Mistborn Era 2", isAlsoIn = false, sequence = "1"),
                    ]
            }
        }

        test("books the reader can't see leave no gap in the numbers") {
            runTest {
                val editor = openEditor(held = setOf("final-empire"))

                editor.ready.rows.map { it.number to it.book.id.value } shouldContainExactly
                    [1 to "elantris", 2 to "secret-history", 3 to "alloy"]
            }
        }

        test("going offline shows, and changes still save") {
            runTest {
                val editor = openEditor()
                editor.ready.isOnline shouldBe true

                editor.network.onlineFlow.value = false
                editor.viewModel.moveToTop("ultimate-3")
                advanceUntilIdle()

                editor.ready.isOnline shouldBe false
                editor.stored.first() shouldBe "alloy"
            }
        }

        test("a server too old to edit an order's books is said so, and the name still saves") {
            runTest {
                val editor = openEditor()
                editor.ready.editing shouldBe FeatureAvailability.Available

                val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", "0.9.10", isAdmin = false)
                editor.availabilities[ServerFeature.EDIT_READING_ORDER] = tooOld
                advanceUntilIdle()
                editor.ready.editing shouldBe tooOld

                editor.viewModel.commitName("Publication order")
                advanceUntilIdle()
                editor.ready.name shouldBe "Publication order"
            }
        }

        // ── Gone ────────────────────────────────────────────────────────────────

        test("an order deleted on another device is gone") {
            runTest {
                val editor = openEditor()
                editor.ready

                editor.orders.readingOrders.value = ReadingOrders()
                advanceUntilIdle()

                editor.viewModel.state.value shouldBe ReadingOrderEditorUiState.Gone
            }
        }

        test("a maker who loses the permission can no longer edit") {
            runTest {
                val editor = openEditor()
                editor.ready

                editor.access.granted.value = emptySet()
                advanceUntilIdle()
                editor.viewModel.state.value shouldBe ReadingOrderEditorUiState.Gone

                editor.viewModel.moveToTop("ultimate-3")
                editor.viewModel.commitName("Mine now")
                advanceUntilIdle()
                editor.writes.reorders.shouldBeEmpty()
                editor.orders.readingOrders.value.orders
                    .single()
                    .name shouldBe "Ultimate Read Order"
            }
        }

        test("someone else's order can't be edited, unless the reader is an admin") {
            runTest {
                openEditor(readerId = "other").viewModel.state.value shouldBe ReadingOrderEditorUiState.Gone
                openEditor(readerId = "other", isAdmin = true).ready.name shouldBe "Ultimate Read Order"
            }
        }

        // ── Name ────────────────────────────────────────────────────────────────

        test("a name saves when it is committed") {
            runTest {
                val editor = openEditor()

                editor.viewModel.commitName("  Reading with Vin ")
                advanceUntilIdle()

                editor.ready.name shouldBe "Reading with Vin"
                editor.ready.nameError.shouldBeNull()
            }
        }

        test("a refused name shows why, keeps the saved one, and clears once it is typed in again") {
            runTest {
                val editor = openEditor()
                val invalid = ReadingOrderError.InvalidName()
                editor.failWith(invalid)

                editor.errorBus.errors.test {
                    editor.viewModel.commitName("")
                    advanceUntilIdle()
                    expectNoEvents()
                }
                editor.ready.nameError shouldBe invalid
                editor.ready.name shouldBe "Ultimate Read Order"

                editor.viewModel.clearNameError()
                advanceUntilIdle()
                editor.ready.nameError.shouldBeNull()
            }
        }

        test("going back to the saved name clears the error") {
            runTest {
                val editor = openEditor()
                editor.failWith(ReadingOrderError.NameAlreadyExists())
                editor.viewModel.commitName("Taken")
                advanceUntilIdle()
                editor.ready.nameError shouldBe ReadingOrderError.NameAlreadyExists()

                editor.failWith(null)
                editor.viewModel.commitName("Ultimate Read Order")
                advanceUntilIdle()

                editor.ready.nameError.shouldBeNull()
            }
        }

        test("a name that can't be saved for another reason is reported, not shown as a bad name") {
            runTest {
                val editor = openEditor()
                val error = TransportError.NetworkUnavailable()
                editor.failWith(error)

                editor.errorBus.errors.test {
                    editor.viewModel.commitName("Reading with Vin")
                    awaitItem() shouldBe error
                }
                editor.ready.nameError.shouldBeNull()
            }
        }

        test("a name refused on the way out is reported, the screen being gone") {
            runTest {
                val editor = openEditor()
                val taken = ReadingOrderError.NameAlreadyExists()
                editor.failWith(taken)
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }

                editor.errorBus.errors.test {
                    editor.viewModel.commitNameOnLeaving("Taken")
                    editor.leave()
                    advanceUntilIdle()
                    expectNoEvents()

                    saving.complete(Unit)
                    awaitItem() shouldBe taken
                }
            }
        }

        test("leaving starts the rename at once, without waiting to read the order") {
            runTest {
                val editor = openEditor()
                // A closing browser tab goes before a read can return.
                editor.writes.readsHang = true

                editor.viewModel.commitNameOnLeaving("Reading with Vin")

                editor.writes.renames shouldBe ["Reading with Vin"]
            }
        }

        test("leaving an order that was deleted meanwhile says nothing") {
            runTest {
                val editor = openEditor()
                editor.failWith(ReadingOrderError.NotFound())

                editor.errorBus.errors.test {
                    editor.viewModel.commitNameOnLeaving("Reading with Vin")
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a new name is saved on the way out, and the saved one is left alone") {
            runTest {
                val editor = openEditor()
                editor.viewModel.commitNameOnLeaving(" Reading with Vin ")
                advanceUntilIdle()
                editor.ready.name shouldBe "Reading with Vin"

                editor.failWith(TransportError.NetworkUnavailable())
                editor.errorBus.errors.test {
                    editor.viewModel.commitNameOnLeaving("Reading with Vin ")
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("being done saves the name, and then says to close") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }

                editor.viewModel.events.test {
                    editor.viewModel.finish("Reading with Vin")
                    advanceUntilIdle()
                    expectNoEvents()

                    saving.complete(Unit)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Finished
                    advanceUntilIdle()
                    editor.ready.name shouldBe "Reading with Vin"
                }
            }
        }

        test("a second tap on Done says nothing more, while the first is saving or after it") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }

                editor.viewModel.events.test {
                    editor.viewModel.finish("Reading with Vin")
                    editor.viewModel.finish("Reading with Vin")
                    saving.complete(Unit)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Finished

                    editor.viewModel.finish("Reading with Vin")
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("Done works again after a name was refused") {
            runTest {
                val editor = openEditor()
                editor.failWith(ReadingOrderError.NameAlreadyExists())
                editor.viewModel.finish("Taken")
                advanceUntilIdle()

                editor.failWith(null)
                editor.viewModel.events.test {
                    editor.viewModel.finish("Reading with Vin")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Finished
                }
            }
        }

        test("a save that failed on Done is reported once, though the screen then closes") {
            runTest {
                val editor = openEditor()
                val error = TransportError.NetworkUnavailable()
                editor.failWith(error)

                editor.errorBus.errors.test {
                    editor.viewModel.finish("Reading with Vin")
                    editor.viewModel.commitNameOnLeaving("Reading with Vin")
                    awaitItem() shouldBe error
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a name typed while Done was saving another is saved on the way out") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }
                editor.viewModel.finish("Reading with Vin")
                saving.complete(Unit)

                editor.viewModel.commitNameOnLeaving("Reading with Kelsier")
                advanceUntilIdle()

                editor.ready.name shouldBe "Reading with Kelsier"
            }
        }

        [
            "leaving" to ReadingOrderEditorViewModel::commitNameOnLeaving,
            "being done" to ReadingOrderEditorViewModel::finish,
            "the field losing focus" to ReadingOrderEditorViewModel::commitName,
        ].forEach { [way, commit] ->
            test("$way with the name as it was shown doesn't undo another device's rename") {
                runTest {
                    val editor = openEditor()
                    editor.ready.name shouldBe "Ultimate Read Order"

                    // Stored, but not on the screen yet.
                    editor.echo { it.copy(name = "Jess's order") }
                    commit(editor.viewModel, "Ultimate Read Order")
                    advanceUntilIdle()

                    editor.ready.name shouldBe "Jess's order"
                }
            }
        }

        test("being done with a name that is refused keeps the screen, with the reason under the field") {
            runTest {
                val editor = openEditor()
                val taken = ReadingOrderError.NameAlreadyExists()
                editor.failWith(taken)

                editor.viewModel.events.test {
                    editor.viewModel.finish("Taken")
                    advanceUntilIdle()
                    expectNoEvents()
                }
                editor.ready.nameError shouldBe taken
            }
        }

        test("being done with a name that can't be saved for another reason reports it, and closes") {
            runTest {
                val editor = openEditor()
                val error = TransportError.NetworkUnavailable()
                editor.failWith(error)

                editor.viewModel.events.test {
                    editor.errorBus.errors.test {
                        editor.viewModel.finish("Reading with Vin")
                        awaitItem() shouldBe error
                    }
                    awaitItem() shouldBe ReadingOrderEditorEvent.Finished
                }
            }
        }

        // ── Moving ──────────────────────────────────────────────────────────────

        test("a book moves one place, to either end, or to any place, and says where it landed") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.moveDown("ultimate-0")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("elantris", position = 2, total = 4)
                    editor.viewModel.moveUp("ultimate-2")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("secret-history", position = 2, total = 4)
                    editor.viewModel.moveToTop("ultimate-3")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("alloy", position = 1, total = 4)
                    editor.viewModel.moveToBottom("ultimate-1")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("final-empire", position = 4, total = 4)
                    editor.viewModel.moveEntry("ultimate-0", toIndex = 1)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("elantris", position = 2, total = 4)
                }
                advanceUntilIdle()

                editor.stored shouldContainExactly ["alloy", "elantris", "secret-history", "final-empire"]
                editor.listed shouldContainExactly editor.stored
            }
        }

        test("two quick moves both count, without waiting for the first to show") {
            runTest {
                val editor = openEditor()

                editor.viewModel.moveDown("ultimate-0")
                editor.viewModel.moveDown("ultimate-0")
                advanceUntilIdle()

                editor.stored shouldContainExactly ["final-empire", "secret-history", "elantris", "alloy"]
            }
        }

        test("a move past either end, or of a book that has gone, does nothing") {
            runTest {
                val editor = openEditor()
                editor.ready

                editor.viewModel.events.test {
                    editor.viewModel.moveUp("ultimate-0")
                    editor.viewModel.moveDown("ultimate-3")
                    editor.viewModel.moveToTop("no-such-entry")
                    advanceUntilIdle()
                    expectNoEvents()
                }
                editor.writes.reorders.shouldBeEmpty()
            }
        }

        test("a move shows before it is saved, and an echo of the old order meanwhile changes nothing") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }

                editor.viewModel.moveToTop("ultimate-3")
                advanceUntilIdle()
                editor.listed shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history"]

                editor.echo { it.copy(lastChangedAt = 5) }
                advanceUntilIdle()
                editor.listed shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history"]

                saving.complete(Unit)
                advanceUntilIdle()
                editor.listed shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history"]
            }
        }

        test("once a move is saved, another device's later order shows") {
            runTest {
                val editor = openEditor()
                editor.viewModel.moveToTop("ultimate-3")
                advanceUntilIdle()

                editor.echo { it.copy(entries = it.entries.reversed()) }
                advanceUntilIdle()

                editor.listed shouldContainExactly ["secret-history", "final-empire", "elantris", "alloy"]
            }
        }

        test("another device's change that lands while a move is being saved shows once it is") {
            runTest {
                val editor = openEditor()
                val answering = CompletableDeferred<Unit>()
                editor.writes.afterRearranging = { answering.await() }

                editor.viewModel.moveToTop("ultimate-3")
                editor.echo { order ->
                    val reversed = order.entries.reversed()
                    order.copy(entries = reversed.take(1) + arrived + reversed.drop(1))
                }
                advanceUntilIdle()
                answering.complete(Unit)
                advanceUntilIdle()

                editor.stored shouldContainExactly ["secret-history", "well", "final-empire", "elantris", "alloy"]
                editor.listed shouldContainExactly editor.stored
            }
        }

        test("a book another device puts in while a move is being saved shows where it is stored") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }

                editor.viewModel.moveToTop("ultimate-3")
                editor.echo { it.copy(entries = it.entries.take(1) + arrived + it.entries.drop(1)) }
                advanceUntilIdle()
                val shownMeanwhile = editor.listed
                saving.complete(Unit)
                advanceUntilIdle()

                editor.stored shouldContainExactly ["alloy", "elantris", "well", "final-empire", "secret-history"]
                editor.listed shouldContainExactly editor.stored
                shownMeanwhile shouldContainExactly editor.stored
            }
        }

        test("a book moved past one the editor doesn't list leaves that one behind the book it follows") {
            runTest {
                val editor = openEditor(held = setOf("final-empire"))

                editor.viewModel.moveToTop("ultimate-3")
                advanceUntilIdle()
                editor.stored shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history"]

                editor.viewModel.moveToBottom("ultimate-3")
                advanceUntilIdle()
                editor.stored shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy"]

                editor.viewModel.moveToTop("ultimate-2")
                advanceUntilIdle()
                editor.stored shouldContainExactly ["secret-history", "elantris", "final-empire", "alloy"]
            }
        }

        test("a move that can't be saved goes back, and reports why") {
            runTest {
                val editor = openEditor()
                val error = TransportError.NetworkUnavailable()
                editor.failWith(error)

                editor.errorBus.errors.test {
                    editor.viewModel.moveToTop("ultimate-3")
                    awaitItem() shouldBe error
                }
                advanceUntilIdle()

                editor.listed shouldContainExactly editor.stored
                editor.listed.first() shouldBe "elantris"
            }
        }

        // ── Dragging ────────────────────────────────────────────────────────────

        test("a lifted book moves at once and is saved only when it is dropped") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.liftEntry("ultimate-0")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Lifted("elantris", position = 1, total = 4)
                    editor.viewModel.moveLifted(toIndex = 1)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("elantris", position = 2, total = 4)
                    editor.viewModel.moveLifted(toIndex = 2)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("elantris", position = 3, total = 4)
                    advanceUntilIdle()
                    editor.ready.liftedEntryId shouldBe "ultimate-0"
                    editor.ready.rows.map { it.number to it.book.id.value } shouldContainExactly
                        [1 to "final-empire", 2 to "secret-history", 3 to "elantris", 4 to "alloy"]
                    editor.writes.reorders.shouldBeEmpty()

                    editor.viewModel.dropLifted()
                    awaitItem() shouldBe ReadingOrderEditorEvent.Dropped("elantris", position = 3, total = 4)
                }
                advanceUntilIdle()

                editor.ready.liftedEntryId.shouldBeNull()
                editor.writes.reorders shouldContainExactly [["ultimate-1", "ultimate-2", "ultimate-0", "ultimate-3"]]
                editor.stored shouldContainExactly ["final-empire", "secret-history", "elantris", "alloy"]
            }
        }

        test("another device's change doesn't move the rows under a drag, but its books come and go") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                editor.viewModel.moveLifted(toIndex = 1)
                advanceUntilIdle()

                editor.echo { order ->
                    val others = order.entries.filterNot { it.id.value == "ultimate-2" }.reversed()
                    order.copy(entries = listOf(others.first(), arrived) + others.drop(1))
                }
                advanceUntilIdle()

                editor.listed shouldContainExactly ["final-empire", "elantris", "alloy", "well"]
            }
        }

        test("a drop moves its one book, and leaves the others as another device has put them meanwhile") {
            runTest {
                val editor = openEditor()
                editor.viewModel.events.test {
                    editor.viewModel.liftEntry("ultimate-0")
                    editor.viewModel.moveLifted(toIndex = 2)
                    repeat(2) { awaitItem() }
                    editor.echo { order ->
                        val reversed = order.entries.reversed()
                        order.copy(entries = listOf(reversed.first(), arrived) + reversed.drop(1))
                    }
                    advanceUntilIdle()
                    editor.listed shouldContainExactly
                        ["final-empire", "secret-history", "elantris", "alloy", "well"]

                    editor.viewModel.dropLifted()
                    // Still under Secret History, which the other device has put third.
                    awaitItem() shouldBe ReadingOrderEditorEvent.Dropped("elantris", position = 4, total = 5)
                }
                advanceUntilIdle()

                editor.stored shouldContainExactly ["alloy", "well", "secret-history", "elantris", "final-empire"]
                editor.listed shouldContainExactly editor.stored
            }
        }

        test("a book dropped where it was lifted leaves another device's rearrangement alone") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                // There and back again is nowhere.
                editor.viewModel.moveLifted(toIndex = 2)
                editor.viewModel.moveLifted(toIndex = 0)
                editor.echo { it.copy(entries = it.entries.reversed()) }
                advanceUntilIdle()

                editor.viewModel.dropLifted()
                advanceUntilIdle()

                editor.writes.reorders.shouldBeEmpty()
                editor.listed shouldContainExactly ["alloy", "secret-history", "final-empire", "elantris"]
            }
        }

        test("a drag past nothing but a book that arrived during it is saved") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                editor.echo { it.copy(entries = it.entries.take(1) + arrived + it.entries.drop(1)) }
                advanceUntilIdle()
                editor.listed shouldContainExactly ["elantris", "well", "final-empire", "secret-history", "alloy"]

                editor.viewModel.moveLifted(toIndex = 1)
                editor.viewModel.dropLifted()
                advanceUntilIdle()

                editor.stored shouldContainExactly ["well", "elantris", "final-empire", "secret-history", "alloy"]
            }
        }

        test("a drag past a book that arrived during it, and back, saves nothing") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                editor.echo { it.copy(entries = it.entries.take(1) + arrived + it.entries.drop(1)) }
                advanceUntilIdle()

                editor.viewModel.moveLifted(toIndex = 1)
                editor.viewModel.moveLifted(toIndex = 0)
                editor.viewModel.dropLifted()
                advanceUntilIdle()

                editor.writes.reorders.shouldBeEmpty()
                editor.stored shouldContainExactly ["elantris", "well", "final-empire", "secret-history", "alloy"]
            }
        }

        test("a move from the menu puts a lifted book down first, so neither is lost") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                editor.viewModel.moveLifted(toIndex = 1)

                editor.viewModel.moveToTop("ultimate-3")
                advanceUntilIdle()

                editor.ready.liftedEntryId.shouldBeNull()
                editor.stored shouldContainExactly ["alloy", "final-empire", "elantris", "secret-history"]
            }
        }

        test("a cancelled lift puts the book back and saves nothing") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                editor.viewModel.moveLifted(toIndex = 3)
                advanceUntilIdle()

                editor.viewModel.events.test {
                    repeat(2) { awaitItem() }
                    editor.viewModel.cancelLift()
                    awaitItem() shouldBe ReadingOrderEditorEvent.LiftCancelled("elantris", position = 1, total = 4)
                }
                advanceUntilIdle()

                editor.ready.liftedEntryId.shouldBeNull()
                editor.listed shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy"]
                editor.writes.reorders.shouldBeEmpty()
            }
        }

        test("a book dropped where it was lifted saves nothing") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.liftEntry("ultimate-0")
                    editor.viewModel.dropLifted()
                    awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Lifted>()
                    awaitItem() shouldBe ReadingOrderEditorEvent.Dropped("elantris", position = 1, total = 4)
                }
                advanceUntilIdle()

                editor.writes.reorders.shouldBeEmpty()
            }
        }

        test("a lifted book that another device takes out is no longer lifted") {
            runTest {
                val editor = openEditor()
                editor.viewModel.liftEntry("ultimate-0")
                advanceUntilIdle()
                editor.ready.liftedEntryId shouldBe "ultimate-0"

                editor.echo { it.copy(entries = it.entries.drop(1)) }
                advanceUntilIdle()
                editor.ready.liftedEntryId.shouldBeNull()

                editor.viewModel.dropLifted()
                advanceUntilIdle()
                editor.writes.reorders.shouldBeEmpty()
                editor.listed shouldContainExactly ["final-empire", "secret-history", "alloy"]
            }
        }

        // ── Removing ────────────────────────────────────────────────────────────

        test("a removed book comes back where it was, once") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-1")
                    val undo = awaitRemoved("final-empire")
                    advanceUntilIdle()
                    editor.listed shouldContainExactly ["elantris", "secret-history", "alloy"]

                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                    editor.listed shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy"]

                    // Taken out again, the first Undo is spent.
                    editor.viewModel.removeEntry(editor.ready.rows[1].entryId)
                    val _ = awaitRemoved("final-empire")
                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                    editor.listed shouldContainExactly ["elantris", "secret-history", "alloy"]
                }
            }
        }

        test("a second tap on Remove takes nothing more out, and says nothing more") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-1")
                    editor.viewModel.removeEntry("ultimate-1")
                    val _ = awaitRemoved("final-empire")
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a book whose removal failed can be taken out again") {
            runTest {
                val editor = openEditor()
                editor.failWith(TransportError.NetworkUnavailable())
                editor.viewModel.removeEntry("ultimate-1")
                advanceUntilIdle()

                editor.failWith(null)
                editor.viewModel.removeEntry("ultimate-1")
                advanceUntilIdle()

                editor.listed shouldContainExactly ["elantris", "secret-history", "alloy"]
            }
        }

        test("a book put back follows the row that was above it, wherever that row is now") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-1")
                    val undo = awaitRemoved("final-empire")
                    editor.viewModel.moveToBottom("ultimate-0")
                    advanceUntilIdle()
                    editor.listed shouldContainExactly ["secret-history", "alloy", "elantris"]
                    cancelAndIgnoreRemainingEvents()

                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                }

                editor.listed shouldContainExactly ["secret-history", "alloy", "elantris", "final-empire"]
            }
        }

        test("a book that was first comes back first") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-0")
                    editor.viewModel.undoRemove(awaitRemoved("elantris"))
                    advanceUntilIdle()
                }

                editor.listed shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy"]
            }
        }

        test("a book with nothing left above it comes back first") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-1")
                    val undo = awaitRemoved("final-empire")
                    editor.viewModel.removeEntry("ultimate-0")
                    val _ = awaitRemoved("elantris")
                    advanceUntilIdle()

                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                }

                editor.listed shouldContainExactly ["final-empire", "secret-history", "alloy"]
            }
        }

        // Two neighbours, then three, whichever way they are taken out and put back.
        [["ultimate-1", "ultimate-2"], ["ultimate-0", "ultimate-1", "ultimate-2"], ["ultimate-1", "ultimate-2", "ultimate-3"]]
            .flatMap { it.inEveryOrder() }
            .forEach { removals ->
                test("neighbours removed as ${removals.joinToString()} come back in place, undone in any order") {
                    removals.inEveryOrder().forEach { undone ->
                        withClue("undone as ${undone.joinToString()}") {
                            runTest {
                                val editor = openEditor()
                                val before = editor.listed

                                editor.removeAndUndo(removals, undone)

                                editor.listed shouldContainExactly before
                            }
                        }
                    }
                }
            }

        // The Final Empire is in the order and the editor doesn't list it. Its neighbours must not jump over it.
        [
            "held for review" to { scope: TestScope -> scope.openEditor(held = setOf("final-empire")) },
            "no longer in the series" to { scope: TestScope -> scope.openEditor(cosmere = withoutFinalEmpire) },
            "not on this device" to { scope: TestScope ->
                scope
                    .openEditor(cosmere = withoutFinalEmpire)
                    .also { it.orders.notOnDevice = setOf(BookId("final-empire")) }
            },
        ].forEach { [why, open] ->
            ["ultimate-2", "ultimate-3"].inEveryOrder().forEach { removals ->
                test("a book $why stays where it was when ${removals.joinToString()} are removed and put back") {
                    removals.inEveryOrder().forEach { undone ->
                        withClue("undone as ${undone.joinToString()}") {
                            runTest {
                                val editor = open(this)
                                editor.listed shouldContainExactly ["elantris", "secret-history", "alloy"]

                                editor.removeAndUndo(removals, undone)

                                editor.stored shouldContainExactly
                                    ["elantris", "final-empire", "secret-history", "alloy"]
                            }
                        }
                    }
                }
            }
        }

        test("a book whose row above another device took out follows the nearest one left") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-2")
                    val undo = awaitRemoved("secret-history")
                    editor.echo { it.copy(entries = it.entries.filterNot { entry -> entry.id.value == "ultimate-1" }) }
                    advanceUntilIdle()

                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                }

                editor.listed shouldContainExactly ["elantris", "secret-history", "alloy"]
            }
        }

        test("a book put back keeps its place when a move was still showing") {
            runTest {
                val editor = openEditor()

                editor.viewModel.events.test {
                    editor.viewModel.moveToTop("ultimate-3")
                    awaitItem() shouldBe ReadingOrderEditorEvent.Moved("alloy", position = 1, total = 4)
                    editor.viewModel.removeEntry("ultimate-0")
                    val undo = awaitRemoved("elantris")
                    editor.viewModel.undoRemove(undo)
                    advanceUntilIdle()
                }

                editor.listed shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history"]
                editor.stored shouldContainExactly editor.listed
            }
        }

        test("an undo that fails reports why, and is offered again") {
            runTest {
                val editor = openEditor()
                val held = BookError.HeldForReview()

                editor.viewModel.events.test {
                    editor.viewModel.removeEntry("ultimate-1")
                    val undo = awaitRemoved("final-empire")

                    editor.failWith(held)
                    editor.errorBus.errors.test {
                        editor.viewModel.undoRemove(undo)
                        awaitItem() shouldBe held
                    }
                    val again = awaitRemoved("final-empire")

                    editor.failWith(null)
                    editor.viewModel.undoRemove(again)
                    advanceUntilIdle()
                }
                editor.listed shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy"]
            }
        }

        // ── Deleting ────────────────────────────────────────────────────────────

        [
            Triple(null, true, OrderFollowersUi.Unknown),
            Triple(0, false, OrderFollowersUi.Nobody),
            Triple(1, true, OrderFollowersUi.OnlyYou),
            Triple(0, true, OrderFollowersUi.OnlyYou),
            Triple(1, false, OrderFollowersUi.OnePerson),
            Triple(3, true, OrderFollowersUi.People(3, includesYou = true)),
            Triple(3, false, OrderFollowersUi.People(3, includesYou = false)),
        ].forEach { [count, follows, followers] ->
            test("the delete dialog with ${count ?: "unknown"} followers, the reader ${if (follows) "one" else "not one"} of them") {
                runTest {
                    val choices = if (follows) mapOf(SeriesId("mistborn") to ultimate.choice) else emptyMap()
                    val editor = openEditor(ReadingOrders([ultimate], choices))
                    editor.orders.followers = count

                    editor.viewModel.openDelete()
                    advanceUntilIdle()

                    editor.ready.deletion shouldBe OrderDeletionUi(followers, isDeleting = false)
                }
            }
        }

        test("the delete dialog says that it is still counting, and gives up after two seconds") {
            runTest {
                val editor = openEditor()
                val answering = CompletableDeferred<Unit>()
                editor.orders.beforeCounting = { answering.await() }
                editor.orders.followers = 3

                editor.viewModel.openDelete()
                runCurrent()
                editor.ready.deletion shouldBe OrderDeletionUi(OrderFollowersUi.Counting, isDeleting = false)

                advanceTimeBy(2.seconds)
                runCurrent()
                editor.ready.deletion shouldBe OrderDeletionUi(OrderFollowersUi.Unknown, isDeleting = false)
            }
        }

        test("a delete dialog opened again waits for its own count, not the one asked for before") {
            runTest {
                val editor = openEditor()
                val first = CompletableDeferred<Unit>()
                editor.orders.beforeCounting = { first.await() }
                editor.viewModel.openDelete()
                runCurrent()
                editor.viewModel.dismissDelete()

                val second = CompletableDeferred<Unit>()
                editor.orders.beforeCounting = { second.await() }
                editor.viewModel.openDelete()
                editor.orders.followers = 3
                first.complete(Unit)
                runCurrent()
                editor.ready.deletion?.followers shouldBe OrderFollowersUi.Counting

                editor.orders.followers = 4
                second.complete(Unit)
                runCurrent()
                editor.ready.deletion?.followers shouldBe OrderFollowersUi.People(4, includesYou = false)
            }
        }

        test("following another order isn't following this one") {
            runTest {
                val choices = mapOf(SeriesId("cosmere") to ReadingOrderChoice.PublicationOrder)
                val editor = openEditor(ReadingOrders([ultimate], choices))
                editor.orders.followers = 2

                editor.viewModel.openDelete()
                advanceUntilIdle()

                editor.ready.deletion?.followers shouldBe OrderFollowersUi.People(2, includesYou = false)
            }
        }

        test("deleting shows that it is under way until the order is gone, and can't be called off") {
            runTest {
                val editor = openEditor()
                val syncing = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { syncing.await() }

                editor.viewModel.events.test {
                    editor.viewModel.openDelete()
                    editor.viewModel.confirmDelete()
                    advanceUntilIdle()
                    editor.viewModel.dismissDelete()
                    editor.viewModel.moveToTop("ultimate-3")
                    advanceUntilIdle()
                    editor.ready.deletion shouldBe OrderDeletionUi(OrderFollowersUi.Unknown, isDeleting = true)
                    expectNoEvents()

                    syncing.complete(Unit)
                    awaitItem() shouldBe ReadingOrderEditorEvent.Deleted("Ultimate Read Order")
                }
                advanceUntilIdle()

                editor.viewModel.state.value shouldBe ReadingOrderEditorUiState.Gone
                editor.writes.reorders.shouldBeEmpty()
            }
        }

        test("a delete that fails reports why, closes the dialog, and can be tried again") {
            runTest {
                val editor = openEditor()
                val error = TransportError.NetworkUnavailable()
                editor.failWith(error)
                editor.viewModel.openDelete()

                editor.errorBus.errors.test {
                    editor.viewModel.confirmDelete()
                    awaitItem() shouldBe error
                }
                advanceUntilIdle()
                editor.ready.deletion.shouldBeNull()

                editor.failWith(null)
                editor.viewModel.openDelete()
                editor.viewModel.confirmDelete()
                advanceUntilIdle()
                editor.viewModel.state.value shouldBe ReadingOrderEditorUiState.Gone
            }
        }

        test("a dismissed dialog deletes nothing") {
            runTest {
                val editor = openEditor()
                editor.viewModel.openDelete()
                advanceUntilIdle()
                editor.ready.deletion shouldBe OrderDeletionUi(OrderFollowersUi.Unknown, isDeleting = false)

                editor.viewModel.dismissDelete()
                editor.viewModel.confirmDelete()
                advanceUntilIdle()

                editor.ready.deletion.shouldBeNull()
            }
        }

        // ── Leaving ─────────────────────────────────────────────────────────────

        test("a change made just before leaving is still saved") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }
                editor.viewModel.moveToTop("ultimate-3")
                editor.viewModel.commitName("Reading with Vin")

                editor.leave()
                saving.complete(Unit)
                advanceUntilIdle()

                editor.stored.first() shouldBe "alloy"
                editor.orders.readingOrders.value.orders
                    .single()
                    .name shouldBe "Reading with Vin"
            }
        }
    })

/** Well of Ascension, put in the order by another device. */
private val arrived = ReadingOrderEntry(ReadingOrderEntryId("arrived"), BookId("well"))

private val withoutFinalEmpire = library.filterNot { it.id.value == "final-empire" }

/** Takes out the entries [removals], then undoes each removal in the order [undone]. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun OpenEditor.removeAndUndo(
    removals: List<String>,
    undone: List<String>,
) = viewModel.events.test {
    val tokens =
        removals.associateWith { entryId ->
            viewModel.removeEntry(entryId)
            awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>().undo
        }
    undone.forEach { viewModel.undoRemove(tokens.getValue(it)) }
    testScope.advanceUntilIdle()
}

/** Every order these can be taken in. */
private fun List<String>.inEveryOrder(): List<List<String>> =
    if (isEmpty()) [[]] else flatMap { first -> (this - first).inEveryOrder().map { [first] + it } }

private suspend fun ReceiveTurbine<ReadingOrderEditorEvent>.awaitRemoved(title: String): RemovedBookToken {
    val removed = awaitItem().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>()
    removed.title shouldBe title
    return removed.undo
}
