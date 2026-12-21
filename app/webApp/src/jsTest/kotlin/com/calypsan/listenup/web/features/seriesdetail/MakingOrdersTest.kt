package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.client.presentation.seriesdetail.NewBooksNudgeUi
import com.calypsan.listenup.client.presentation.seriesdetail.NewOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderMade
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.design.ToastTone
import org.w3c.dom.HTMLElement
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.features.readingorder.FakeOrderEditor
import com.calypsan.listenup.web.features.readingorder.OpenEditor
import com.calypsan.listenup.web.features.readingorder.WIDE
import com.calypsan.listenup.web.features.readingorder.onEditor
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders.cosmereGroup
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders.option
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.pastTheEdge
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.EventInit

/** Cosmere's page as someone who may make orders sees it, with Simon's order theirs to change and Jess's not. */
private fun mine(): SeriesDetailUiState.Ready =
    CosmereOrders.ultimate().let { page ->
        page.copy(
            canMakeOrders = true,
            order =
                page.order.copy(
                    groups =
                        [
                            cosmereGroup(
                                [
                                    option("in-world", CosmereOrders.IN_WORLD, maker = "Jess"),
                                    option("ultimate", CosmereOrders.ULTIMATE, isSelected = true, canEdit = true),
                                ],
                            ),
                        ],
                ),
        )
    }

/** A series page whose dialog opens, refuses and makes as the shared ViewModel's does. */
private class FakeSeries(
    initial: SeriesDetailUiState.Ready = mine(),
) {
    val state = MutableStateFlow<SeriesDetailUiState>(initial)
    val events = Channel<SeriesDetailEvent>(Channel.BUFFERED)
    val orderMade = Channel<OrderMade>(Channel.BUFFERED)
    val calls = mutableListOf<String>()
    val undone = mutableListOf<OrderUndoToken>()
    var closed = 0
        private set

    fun show(newOrder: NewOrderUi?) {
        state.value = (state.value as SeriesDetailUiState.Ready).copy(newOrder = newOrder)
    }

    /** What making an order comes to: the dialog closes, the order is followed, then its editor is asked for. */
    fun make(undo: OrderUndoToken = OrderUndoToken()) {
        show(null)
        val _ = events.trySend(orderFollowed(undo))
        val _ = orderMade.trySend(OrderMade("ultimate", "cosmere"))
    }

    val open: OpenSeriesDetail = {
        SeriesDetailSession(
            state = state,
            events = events.receiveAsFlow(),
            orderMade = orderMade.receiveAsFlow(),
            addSubSeries = MutableStateFlow(AddSubSeriesUiState.Closed()),
            onToggleSection = {},
            onLookAtOrder = {},
            onChooseOrder = {},
            onUndoChoice = { undone += it },
            onToggleNotInOrder = {},
            onOpenNewOrder = {
                calls += "open"
                show(NewOrderUi())
            },
            onCreateOrder = { calls += "create:$it" },
            onClearNewOrderError = { calls += "clearError" },
            onDismissNewOrder = {
                calls += "dismiss"
                show(null)
            },
            onAddSubSeriesEvent = {},
            close = { closed++ },
        )
    }
}

/** Making an order from the picker, changing one, and the note about new books. */
class MakingOrdersTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        suspend fun onSeries(
            series: FakeSeries = FakeSeries(),
            width: Int = WIDE,
            path: String = "/series/cosmere",
            check: suspend OpenEditor.() -> Unit,
        ) = frames.onEditor(FakeOrderEditor(), width, path = path, openSeriesDetail = series.open, check = check)

        suspend fun OpenEditor.openPicker() = click(find(".sd-ord-btn"))

        fun OpenEditor.actionRows() = findAll(".sd-ord-act").map { it.textContent?.trim() }

        fun OpenEditor.notes() = findAll(".sd-ord-note").map { it.textContent }

        fun OpenEditor.dialogField() = find("dialog .f-input") as HTMLInputElement

        suspend fun OpenEditor.name(text: String) {
            dialogField().value = text
            val _ = dialogField().dispatchEvent(Event("input", EventInit(bubbles = true)))
            settle()
        }

        suspend fun OpenEditor.openDialog() {
            openPicker()
            click(findAll(".sd-ord-act").first { it.textContent.orEmpty().startsWith("New ") })
        }

        // --- the picker ---

        test("the picker offers New, and Edit for each order the reader may change") {
            onSeries {
                openPicker()
                actionRows() shouldContainExactly ["New reading order…", "Edit Ultimate Read Order…"]
                notes() shouldContainExactly ["Everyone who can see Cosmere sees these orders."]
            }
        }

        test("without permission neither is there, not even greyed") {
            onSeries(FakeSeries(CosmereOrders.ultimate())) {
                openPicker()
                findAll(".sd-ord-act").shouldBeEmpty()
                notes() shouldContainExactly ["Everyone who can see Cosmere sees these orders."]
            }
        }

        test("a series nobody has made an order for says so, to someone who could") {
            onSeries(FakeSeries(groupedCosmere().copy(canMakeOrders = true))) {
                openPicker()
                notes() shouldContainExactly ["No one has made an order for Cosmere yet."]
                actionRows() shouldContainExactly ["New reading order…"]
            }
        }

        test("a series with one book offers its orders to someone who can make the first") {
            val single = readySeries(books = [era1Books.first()])
            onSeries(FakeSeries(single)) { findAll(".sd-ord-btn").shouldBeEmpty() }
            onSeries(FakeSeries(single.copy(canMakeOrders = true))) { findAll(".sd-ord-btn").size shouldBe 1 }
        }

        test("Edit opens the order's editor, under the series it was made for") {
            onSeries {
                openPicker()
                click(button("Edit Ultimate Read Order…"))
                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
                editor.opened shouldContainExactly ["ultimate"]
            }
            val inherited =
                CosmereOrders.eraOne().let { page ->
                    val groups = [cosmereGroup([option("ultimate", CosmereOrders.ULTIMATE, canEdit = true)], isOwn = false)]
                    page.copy(order = page.order.copy(groups = groups))
                }
            onSeries(FakeSeries(inherited), path = "/series/era1") {
                openPicker()
                click(button("Edit Ultimate Read Order…"))
                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
            }
        }

        // --- the dialog ---

        test("New opens a dialog that asks for a name, and says who will see the order") {
            onSeries {
                openDialog()
                findAll(".sd-orders").shouldBeEmpty()
                find("dialog .dlg-t").textContent shouldBe "New reading order"
                find("dialog .ro-series").textContent shouldBe "SeriesCosmere"
                find("dialog .ro-note").textContent shouldBe
                    "Books can come from Cosmere and its sub-series. Everyone who can see Cosmere can choose this order."
                awaitFocus { dialogField() }
            }
        }

        test("a series with no sub-series is not said to have any") {
            onSeries(FakeSeries(childEra1().copy(canMakeOrders = true)), path = "/series/era1") {
                openDialog()
                find("dialog .ro-note").textContent shouldBe
                    "Everyone who can see Mistborn Era 1 can choose this order."
            }
        }

        test("Create sends the name as typed, and typing takes its error away") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                name("Ultimate Read Order")
                click(button("Create"))
                series.calls.last() shouldBe "create:Ultimate Read Order"

                series.show(NewOrderUi(nameError = ReadingOrderError.NameAlreadyExists()))
                settle()
                find("dialog .f-err").textContent shouldBe "This series already has a reading order with that name."
                name("Another")
                series.calls.last() shouldBe "clearError"
                dialogField().value shouldBe "Another"
            }
        }

        test("while it is being made both buttons are off") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                name("Slowly")
                series.show(NewOrderUi(isCreating = true))
                settle()
                findAll("dialog .dlg-actions button").map { it.getAttribute("aria-disabled") } shouldContainExactly
                    ["true", "true"]
                click(button("Create"))
                click(button("Cancel"))
                series.calls shouldNotContain "create:Slowly"
                series.calls shouldNotContain "dismiss"
            }
        }

        test("Cancel closes it, and focus goes back to the order button") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                click(button("Cancel"))
                series.calls shouldContain "dismiss"
                findAll("dialog").shouldBeEmpty()
                awaitFocus { find(".sd-ord-btn") }
            }
        }

        test("a name left behind is not there the next time") {
            onSeries {
                openDialog()
                name("Half a thought")
                click(button("Cancel"))
                openDialog()
                dialogField().value shouldBe ""
            }
        }

        // --- the order is made ---

        test("making an order opens its editor, with the Undo of following it still to hand") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                val token = OrderUndoToken()
                series.make(token)
                settle()
                settle()

                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
                series.closed shouldBe 0
                toasts.messages.map { it.text } shouldContainExactly ["Following Ultimate Read Order for Cosmere"]

                toasts.messages
                    .single()
                    .action!!
                    .onAction()
                settle()
                (series.undone.single() === token) shouldBe true
                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
                awaitFocus { find(".shell-main h1") }
            }
        }

        test("a confirmation that comes while the dialog is still up waits for it, then can be heard and reached") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                val _ = series.events.trySend(orderFollowed())
                val _ = series.orderMade.trySend(OrderMade("ultimate", "cosmere"))
                settle()
                router.current.toUrl() shouldBe "/series/cosmere"
                toasts.messages.shouldBeEmpty()

                series.show(null)
                settle()
                settle()
                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
                toasts.messages.map { it.text } shouldContainExactly ["Following Ultimate Read Order for Cosmere"]
                val toast = toastsShown().single()
                isReachable(toast) shouldBe true
                isReachable(toast.querySelector(".t-act") as HTMLElement) shouldBe true
            }
        }

        test("an error while the name dialog is open shows inside it, and leaves it open") {
            val series = FakeSeries()
            onSeries(series) {
                openDialog()
                toasts.show("Couldn't reach the server.", ToastTone.Failure)
                settle()

                val toast = toastsShown().single()
                isReachable(toast) shouldBe true
                toast.getAttribute("role") shouldBe "alert"
                findAll("dialog[open]").size shouldBe 1
                series.calls shouldNotContain "dismiss"

                click(button("Cancel"))
                isReachable(toastsShown().single()) shouldBe true
            }
        }

        [PHONE, WIDE].forEach { width ->
            test("an error while the picker is open at $width px leaves it open, and can be reached") {
                onSeries(width = width) {
                    openPicker()
                    toasts.show("Couldn't reach the server.", ToastTone.Failure)
                    settle()

                    findAll(".sd-orders").size shouldBe 1
                    isReachable(toastsShown().single()) shouldBe true
                }
            }
        }

        test("going back to the series keeps the Undo, and opening anything else ends it") {
            val series = FakeSeries()
            onSeries(series) {
                series.make()
                settle()
                settle()
                router.navigate(Routes.series("cosmere"))
                settle()
                toasts.messages.size shouldBe 1
                series.closed shouldBe 0
                // Undone in the editor, or not at all: the page that comes back does not pull focus to its button.
                (focused() == find(".sd-ord-btn")) shouldBe false

                router.navigate(Routes.library)
                settle()
                toasts.messages.shouldBeEmpty()
                series.closed shouldBe 1
            }
        }

        // --- new books ---

        test("the maker is told of books the order hasn't got, and taken to add them") {
            val page = mine().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 2))
            onSeries(FakeSeries(page)) {
                find(".ro-nudge p").textContent shouldBe "2 new books in Cosmere aren't in this order"
                click(button("Add them"))
                router.current.toUrl() shouldBe "/series/cosmere/order/ultimate"
            }
        }

        test("one new book is one new book") {
            onSeries(FakeSeries(mine().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 1)))) {
                find(".ro-nudge p").textContent shouldBe "1 new book in Cosmere isn't in this order"
                findAll("button").map { it.textContent?.trim() } shouldContain "Add it"
            }
        }

        test("with nothing new there is no note") {
            onSeries {
                find(".sd-ord-btn")
                findAll(".ro-nudge").shouldBeEmpty()
            }
        }

        // --- a sub-series ---

        test("on a sub-series page New names the sub-series, and an order from above has no Edit") {
            onSeries(FakeSeries(CosmereOrders.eraOne().copy(canMakeOrders = true)), path = "/series/era1") {
                openPicker()
                actionRows() shouldContainExactly ["New order for Mistborn Era 1…"]
            }
        }

        // --- small screens ---

        [SMALL_PHONE, PHONE].forEach { width ->
            test("the note, the picker and the dialog fit a $width px phone at 200% text") {
                val series = FakeSeries(mine().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 2)))
                onSeries(series, width = width) {
                    frame.zoomTextTo200()
                    settle()
                    withClue(frame.pastTheEdge().joinToString("\n")) { frame.contentOverflow() shouldBe 0 }
                    openPicker()
                    find(".sd-orders").let { it.scrollWidth shouldBe it.clientWidth }
                    withClue("the picker's title runs into Close") {
                        find(".sd-orders .dlg-t").let { it.scrollWidth shouldBe it.clientWidth }
                    }
                    click(button("New reading order…"))
                    find("dialog").let { it.scrollWidth shouldBe it.clientWidth }
                }
            }
        }
    })
