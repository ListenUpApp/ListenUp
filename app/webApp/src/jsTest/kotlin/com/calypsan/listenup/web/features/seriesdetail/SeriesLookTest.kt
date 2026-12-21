package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.awaitPresent
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.w3c.dom.HTMLElement

/** Cosmere, whose reader follows Ultimate Read Order and may look at In-world chronology, as the shared ViewModel has it. */
private class FakeCosmere(
    private val canShowOrder: Boolean = true,
    private val picksFail: Boolean = false,
) {
    val state = MutableStateFlow<SeriesDetailUiState>(CosmereOrders.ultimate())
    val calls = mutableListOf<String>()
    val undone = mutableListOf<OrderUndoToken>()
    val undo = OrderUndoToken()
    private val events = Channel<SeriesDetailEvent>(Channel.BUFFERED)

    /** The reader follows [choice] now, whoever picked it. */
    fun followed(choice: SeriesOrderChoiceUi) {
        val shown =
            when (choice) {
                CosmereOrders.ultimateChoice -> CosmereOrders.ultimate()
                SeriesOrderChoiceUi.Publication -> CosmereOrders.publication()
                else -> CosmereOrders.justLooking()
            }
        state.value = shown.copy(order = shown.order.copy(justLooking = null))
    }

    /** The reader makes an order, which follows it. */
    fun made() {
        followed(SeriesOrderChoiceUi.Publication)
        val _ = events.trySend(orderFollowed(undo))
    }

    val open: OpenSeriesDetail = {
        calls += "open"
        state.value = CosmereOrders.ultimate()
        SeriesDetailSession(
            state = state,
            events = events.receiveAsFlow(),
            orderMade = emptyFlow(),
            addSubSeries = MutableStateFlow(AddSubSeriesUiState.Closed()),
            onToggleSection = {},
            onLookAtOrder = { orderId ->
                calls += "look:$orderId"
                if (canShowOrder) state.value = CosmereOrders.justLooking()
            },
            onChooseOrder = { choice ->
                calls += "choose:${(choice as? SeriesOrderChoiceUi.UserMade)?.orderId ?: choice}"
                if (!picksFail) {
                    followed(choice)
                    // Picking the order already followed only ends the look: there is nothing to confirm or undo.
                    if (choice != CosmereOrders.ultimateChoice) {
                        val _ = events.trySend(orderFollowed(undo, choice, CosmereOrders.IN_WORLD))
                    }
                }
            },
            onUndoChoice = { undone += it },
            onToggleNotInOrder = {},
            onOpenNewOrder = {},
            onCreateOrder = {},
            onClearNewOrderError = {},
            onDismissNewOrder = {},
            onAddSubSeriesEvent = {},
            close = { calls += "close" },
        )
    }
}

/** A series page showing an order its reader doesn't follow there: what it says, and what ends it. */
class SeriesLookTest :
    FunSpec({
        val mounts = MountRegistry()
        val frames = ViewportFrames()
        afterTest {
            mounts.disposeAll()
            frames.disposeAll()
        }

        fun page(
            state: SeriesDetailUiState.Ready,
            onChooseOrder: (SeriesOrderChoiceUi) -> Unit = {},
        ): HTMLElement = mounts.mount { testSeriesDetailPage(state = state, onChooseOrder = onChooseOrder) }

        fun HTMLElement.note() = querySelector(".sd-look p")?.textContent

        class OpenPage(
            val series: FakeCosmere,
            val host: HTMLElement,
            val router: Router,
            val toasts: ToastQueue,
        ) {
            fun url() = window.location.pathname + window.location.search

            suspend fun settle() = repeat(4) { awaitFrame() }

            suspend fun pick(order: String) {
                (host.querySelector(".sd-ord-btn") as HTMLElement).click()
                settle()
                (host.querySelector("[role=option][aria-label^='$order']") as HTMLElement).click()
                settle()
            }

            fun follow() {
                val button = host.querySelector(".sd-look .btn") as HTMLElement
                button.focus()
                button.click()
            }
        }

        suspend fun onPage(
            path: String = "/series/cosmere?order=in-world",
            series: FakeCosmere = FakeCosmere(),
            check: suspend OpenPage.() -> Unit,
        ) {
            val toasts = ToastQueue()
            val [host, router, composition] =
                mountAt(path, openSeriesDetail = series.open, onActionToast = toasts::showAction)
            try {
                OpenPage(series, host, router, toasts).run {
                    settle()
                    check()
                }
            } finally {
                composition.dispose()
                router.dispose()
                host.remove()
            }
        }

        // --- what the page says ---

        test("it names the order the reader does follow, a built-in one included") {
            page(CosmereOrders.justLooking()).note() shouldBe "Just looking. You follow Ultimate Read Order here."
            page(CosmereOrders.justLooking(SeriesOrderChoiceUi.Series, followedName = null)).note() shouldBe
                "Just looking. You follow Series order here."
            page(CosmereOrders.justLooking(SeriesOrderChoiceUi.Publication, followedName = null)).note() shouldBe
                "Just looking. You follow Publication order here."
        }

        test("with nothing chosen it only says the reader is looking") {
            page(CosmereOrders.justLooking(followed = null, followedName = null)).note() shouldBe "Just looking."
        }

        test("a page in an order the reader follows says nothing") {
            page(CosmereOrders.ultimate()).querySelector(".sd-look") shouldBe null
        }

        test("the order button names the order on show, marked as one only looked at") {
            val button = page(CosmereOrders.justLooking()).querySelector(".sd-ord-btn") as HTMLElement

            button.textContent shouldBe "Order: In-world chronology"
            button.classList.contains("is-looking") shouldBe true
            page(CosmereOrders.ultimate()).querySelector(".sd-ord-btn.is-looking") shouldBe null
        }

        test("Follow names the order it follows, and picks it") {
            val chosen = mutableListOf<SeriesOrderChoiceUi>()
            val follow =
                page(CosmereOrders.justLooking(), onChooseOrder = { chosen += it }).querySelector(".sd-look .btn") as HTMLElement

            follow.textContent shouldBe "Follow"
            follow.getAttribute("aria-label") shouldBe "Follow In-world chronology"
            follow.click()
            chosen shouldContainExactly [SeriesOrderChoiceUi.UserMade("in-world")]
        }

        test("the picker calls the followed order followed, not the one on show") {
            val rows = orderGroups(CosmereOrders.justLooking()).last().rows

            rows.map { "${it.name}, ${it.detail}" } shouldContainExactly
                ["In-world chronology, By Jess · 12 books", "Ultimate Read Order, By Simon · 12 books · Following"]
        }

        [SMALL_PHONE, PHONE].forEach { width ->
            test("at ${width}px, at 200% text, long order names wrap in the note") {
                val frame =
                    frames.mount(width) {
                        InShell {
                            testSeriesDetailPage(
                                CosmereOrders.justLooking(
                                    followedName = CosmereOrders.LONG_NAME,
                                    name = "In-world chronology, " + CosmereOrders.LONG_NAME,
                                ),
                            )
                        }
                    }
                frame.zoomTextTo200()

                frame.contentOverflow() shouldBe 0
            }
        }

        // --- the address ---

        test("the address's order is looked at as the page opens; without one nothing is") {
            onPage {
                series.calls shouldContainExactly ["open", "look:in-world"]
                host.note() shouldBe "Just looking. You follow Ultimate Read Order here."
                url() shouldBe "/series/cosmere?order=in-world"
            }
            onPage("/series/cosmere") {
                series.calls shouldContainExactly ["open"]
                host.note() shouldBe null
            }
        }

        test("following takes the order out of the address without a history entry, and keeps Undo and focus") {
            onPage {
                val entries = window.history.length
                follow()
                settle()

                url() shouldBe "/series/cosmere"
                window.history.length shouldBe entries
                host.note() shouldBe null
                series.calls shouldContainExactly ["open", "look:in-world", "choose:in-world"]
                document.activeElement shouldBe host.querySelector(".sd-ord-btn")

                toasts.messages.map { it.text } shouldContainExactly ["Following In-world chronology for Cosmere"]
                toasts.messages
                    .single()
                    .action
                    ?.onAction
                    ?.invoke()
                (series.undone.single() === series.undo) shouldBe true
            }
        }

        test("following on another device ends the look too, and leaves focus alone") {
            onPage {
                val focused = document.activeElement
                series.followed(SeriesOrderChoiceUi.UserMade("in-world"))
                settle()

                url() shouldBe "/series/cosmere"
                document.activeElement shouldBe focused
                series.calls shouldContainExactly ["open", "look:in-world"]
            }
        }

        test("an order the page can't show changes nothing, until the reader picks one") {
            onPage(series = FakeCosmere(canShowOrder = false)) {
                host.note() shouldBe null
                (host.querySelector(".sd-ord-btn") as HTMLElement).textContent shouldBe "Order: Ultimate Read Order"
                toasts.messages.shouldBeEmpty()

                pick(CosmereOrders.IN_WORLD)
                url() shouldBe "/series/cosmere"
            }
        }

        test("picking another order ends the look, and a reload doesn't bring it back") {
            var address = ""
            onPage {
                val entries = window.history.length
                pick("Publication order")
                address = url()

                host.note() shouldBe null
                window.history.length shouldBe entries
                series.calls shouldContainExactly ["open", "look:in-world", "choose:Publication"]
                toasts.messages
                    .single()
                    .action
                    ?.onAction
                    ?.invoke()
                (series.undone.single() === series.undo) shouldBe true
            }
            address shouldBe "/series/cosmere"
            onPage(address) { series.calls shouldContainExactly ["open"] }
        }

        test("picking the order they already follow ends the look, with nothing to undo") {
            onPage {
                pick(CosmereOrders.ULTIMATE)

                url() shouldBe "/series/cosmere"
                host.note() shouldBe null
                toasts.messages.shouldBeEmpty()
            }
        }

        test("an address whose order is followed already goes once another is, so no reload looks at it again") {
            // Followed on another device, then reloaded: the page never says it is only looking.
            onPage(series = FakeCosmere(canShowOrder = false)) {
                pick("Publication order")
                url() shouldBe "/series/cosmere"
            }
            onPage(series = FakeCosmere(canShowOrder = false)) {
                val entries = window.history.length
                series.made()
                settle()
                url() shouldBe "/series/cosmere"
                window.history.length shouldBe entries
            }
        }

        test("the same order asked for again after a look has ended is only looked at again") {
            onPage {
                pick("Publication order")
                host.note() shouldBe null

                router.navigate(Routes.series("cosmere", lookingAt = "in-world"))
                awaitPresent(host, ".sd-look")
                url() shouldBe "/series/cosmere?order=in-world"
                host.note() shouldBe "Just looking. You follow Ultimate Read Order here."
                series.calls.count { it == "look:in-world" } shouldBe 2
            }
        }

        test("a pick that fails, then the order followed on another device, leaves focus alone") {
            onPage(series = FakeCosmere(picksFail = true)) {
                follow()
                settle()
                host.note() shouldBe "Just looking. You follow Ultimate Read Order here."

                series.followed(SeriesOrderChoiceUi.Publication)
                settle()
                url() shouldBe "/series/cosmere"
                document.activeElement shouldNotBe host.querySelector(".sd-ord-btn")
            }
        }

        test("a reload during a look looks again") {
            var address = ""
            onPage { address = url() }
            onPage(address) {
                series.calls shouldContainExactly ["open", "look:in-world"]
                host.note() shouldBe "Just looking. You follow Ultimate Read Order here."
            }
        }

        test("a page that loads again after a while out of sight is still looking") {
            onPage {
                series.state.value = SeriesDetailUiState.Loading
                settle()
                url() shouldBe "/series/cosmere?order=in-world"

                series.state.value = CosmereOrders.justLooking()
                settle()
                url() shouldBe "/series/cosmere?order=in-world"
                series.calls shouldContainExactly ["open", "look:in-world"]
            }
        }

        test("an order deleted while it is looked at leaves the address too") {
            onPage {
                series.state.value = CosmereOrders.offered()
                settle()
                url() shouldBe "/series/cosmere"
            }
        }

        test("the same series without the order is a page of its own, and Back looks again") {
            onPage {
                router.navigate(Routes.series("cosmere"))
                settle()
                host.note() shouldBe null

                window.history.back()
                delay(100)
                settle()
                host.note() shouldBe "Just looking. You follow Ultimate Read Order here."
            }
        }

        test("an order's editor keeps the look and its session open behind it") {
            onPage {
                router.navigate(Routes.seriesOrder("cosmere", "in-world"))
                settle()
                series.calls shouldContainExactly ["open", "look:in-world"]
            }
        }
    })
