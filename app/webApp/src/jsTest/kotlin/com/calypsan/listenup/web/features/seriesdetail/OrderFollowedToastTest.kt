package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement

/**
 * "Following Ultimate Read Order for Cosmere", with Undo, through the real route and the app's real toast queue: what
 * it says, whose pick its Undo takes back, and when it stops being on offer.
 */
class OrderFollowedToastTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        /** Cosmere's page at its own address, over a session the spec sends events through. */
        class OpenPage {
            val events = MutableSharedFlow<SeriesDetailEvent>()
            val undone = mutableListOf<OrderUndoToken>()
            val queue = ToastQueue()
            lateinit var host: HTMLElement
            lateinit var router: Router
            lateinit var toasts: HTMLElement

            suspend fun follow(event: SeriesDetailEvent) {
                withTimeout(2_000) { while (events.subscriptionCount.value == 0) delay(10) }
                events.emit(event)
                awaitFrame()
            }

            fun lines() = queue.messages.map { it.text }

            fun undoButton() = toasts.querySelector(".t-act") as HTMLElement
        }

        suspend fun onPage(check: suspend OpenPage.() -> Unit) {
            val page = OpenPage()
            val cosmere = fixedSeriesDetail(CosmereOrders.offered(), events = page.events, onUndoChoice = { page.undone += it })
            val others = fixedSeriesDetail(childEra1(), events = MutableSharedFlow())
            val [host, router, composition] =
                mountAt(
                    "/series/cosmere",
                    openSeriesDetail = { id -> (if (id == "cosmere") cosmere else others)(id) },
                    onActionToast = page.queue::showAction,
                )
            page.host = host
            page.router = router
            page.toasts = mounts.mount { Div { ToastHost(page.queue) } }
            try {
                page.check()
            } finally {
                composition.dispose()
                host.remove()
                router.dispose()
            }
        }

        test("it names the order and the series, politely, with Undo") {
            onPage {
                follow(orderFollowed())

                lines() shouldContainExactly ["Following Ultimate Read Order for Cosmere"]
                queue.messages.single().tone shouldBe ToastTone.Notice
                (toasts.querySelector(".toast") as HTMLElement).closest("[aria-live]")?.getAttribute("aria-live") shouldBe "polite"
                undoButton().textContent shouldBe "Undo"
            }
        }

        test("the built-in orders are named in full") {
            onPage {
                follow(orderFollowed(choice = SeriesOrderChoiceUi.Series, orderName = null))
                lines() shouldContainExactly ["Following Series order for Cosmere"]
                follow(orderFollowed(choice = SeriesOrderChoiceUi.Publication, orderName = null))
                lines() shouldContainExactly ["Following Publication order for Cosmere"]
            }
        }

        test("Undo takes back the pick it came with, goes, and leaves focus on the order button") {
            onPage {
                val token = OrderUndoToken()
                follow(orderFollowed(token))

                undoButton().click()
                awaitFrame()

                (undone.single() === token) shouldBe true
                lines().shouldBeEmpty()
                document.activeElement shouldBe host.querySelector(".sd-ord-btn")
            }
        }

        test("a newer pick replaces the toast, and its Undo is the newer one's") {
            onPage {
                val newer = OrderUndoToken()
                follow(orderFollowed())
                follow(orderFollowed(newer, choice = SeriesOrderChoiceUi.Publication, orderName = null))

                lines() shouldContainExactly ["Following Publication order for Cosmere"]
                undoButton().click()
                (undone.single() === newer) shouldBe true
            }
        }

        // The queue folds a toast into one that already says the same words, which would keep the dead Undo.
        test("the same order picked again still offers the newer pick's Undo") {
            onPage {
                val newer = OrderUndoToken()
                follow(orderFollowed())
                follow(orderFollowed(newer))

                undoButton().click()
                (undone.single() === newer) shouldBe true
            }
        }

        test("it goes when another series opens") {
            onPage {
                follow(orderFollowed())
                router.navigate(Routes.series("mistborn"))
                awaitFrame()
                awaitFrame()

                lines().shouldBeEmpty()
            }
        }

        test("it goes when the page closes") {
            onPage {
                follow(orderFollowed())
                router.navigate(Routes.library)
                awaitFrame()
                awaitFrame()

                lines().shouldBeEmpty()
            }
        }

        test("another toast on screen is left alone") {
            onPage {
                queue.show("Could not reach the server.", ToastTone.Failure)
                follow(orderFollowed())
                follow(orderFollowed(choice = SeriesOrderChoiceUi.Publication, orderName = null))

                lines() shouldContainExactly ["Could not reach the server.", "Following Publication order for Cosmere"]
            }
        }
    })
