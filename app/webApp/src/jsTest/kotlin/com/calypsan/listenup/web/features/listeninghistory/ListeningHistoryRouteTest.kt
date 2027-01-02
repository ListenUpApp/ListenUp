package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.awaitPopstate
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.features.bookdetail.fixedBookDetail
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.web.features.home.readyHome
import com.calypsan.listenup.web.features.home.weekStats
import com.calypsan.listenup.web.features.nowplaying.UndoableJump
import com.calypsan.listenup.web.features.profile.fixedProfile
import com.calypsan.listenup.web.features.profile.readyProfile
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.captureScrollBeforeRouteChange
import com.calypsan.listenup.web.nav.forgetScrollMemory
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

private fun HTMLElement.one(selector: String): HTMLElement =
    checkNotNull(querySelector(selector) as? HTMLElement) { "nothing matches '$selector'" }

private fun HTMLElement.button(text: String): HTMLElement =
    querySelectorAll("button").asList().filterIsInstance<HTMLElement>().single { it.textContent == text }

private fun HTMLElement.litSection(): String? = querySelector(".nav-i[aria-current=page]")?.textContent?.trim()

private const val DESKTOP = 1280

private fun address(): String = window.location.pathname + window.location.search

/** The history's two addresses, the ways to them, and what outlives a visit. */
class ListeningHistoryRouteTest :
    FunSpec({
        val mounts = MountRegistry()
        val frames = ViewportFrames()
        beforeTest { forgetScrollMemory() }
        afterTest {
            mounts.disposeAll()
            frames.disposeAll()
            forgetScrollMemory()
        }

        test("/history lists everything under Home, and lets go of its session on the way out") {
            val history = FakeHistory()
            val [host, router, composition] = mountAt("/history", openListeningHistory = history.open)
            try {
                history.asked shouldContainExactly [null to null]
                host.one("h1").textContent shouldBe "Listening history"
                host.litSection() shouldBe "Home"

                router.navigate(Routes.discover)
                awaitFrame()
                history.closed shouldBe 1
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the day and the book are in the address, so a reload finds both") {
            val history = FakeHistory()
            val [host, router, composition] =
                mountAt("/book/b-orbit/history?day=2026-12-15", openListeningHistory = history.open)
            try {
                history.asked shouldContainExactly ["b-orbit" to "2026-12-15"]
                host.one("h1").textContent shouldBe "Your listening"
                host.litSection() shouldBe "Library"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("an address with a day that is no date opens at the top") {
            val history = FakeHistory()
            val [_, router, composition] = mountAt("/history?day=soon", openListeningHistory = history.open)
            try {
                history.asked shouldContainExactly [null to null]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("Home leads there twice: a bar opens its day, and the footer opens everything") {
            val [host, router, composition] =
                mountAt("/", openHome = fixedHome(readyHome(), stats = weekStats()), openListeningHistory = FakeHistory().open)
            try {
                host.one("button.home-chart-col").click()
                awaitFrame()
                address() shouldBe "/history?day=2026-12-15"

                window.history.back()
                awaitPopstate()
                host.button("History").click()
                awaitFrame()
                address() shouldBe "/history"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("your own profile leads there") {
            val [host, router, composition] =
                mountAt("/profile/u1", openProfile = fixedProfile(readyProfile(isOwnProfile = true)))
            try {
                host.one(".hl-link-row").click()
                awaitFrame()
                address() shouldBe "/history"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a book you have listened to adds it up and leads to it; one you have not says nothing") {
            val heard = fixedBookListening(ListeningTotals(sittings = 14, listenedMs = 28_500_000))
            val [host, router, composition] = mountAt("/book/42", openBookListening = heard)
            try {
                val row = host.one(".bd-head .hl-link-row")
                row.textContent shouldBe "Your listening 14 sittings · 7h 55m"
                row.getAttribute("href") shouldBe "/book/42/history"
                row.click()
                awaitFrame()
                address() shouldBe "/book/42/history"
            } finally {
                composition.dispose()
                router.dispose()
            }
            val [other, otherRouter, otherComposition] = mountAt("/book/42")
            try {
                other.querySelector(".hl-link-row") shouldBe null
            } finally {
                otherComposition.dispose()
                otherRouter.dispose()
            }
        }

        test("a held book offers no listening row: its page is for review alone") {
            val [host, router, composition] =
                mountAt(
                    "/book/42",
                    openBookDetail = fixedBookDetail(readyBook().copy(isHeld = true, canPlay = false)),
                    openBookListening = fixedBookListening(ListeningTotals(1, 60_000)),
                )
            try {
                host.querySelector(".hl-link-row") shouldBe null
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the sitting's link opens its book's own history") {
            val history = FakeHistory()
            history.openSitting("evening")
            val [host, router, composition] = mountAt("/history", openListeningHistory = history.open)
            try {
                awaitFrame()
                host.button("All listening for this book").click()
                awaitFrame()
                address() shouldBe "/book/b-orbit/history"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a jump says where it went, and its Undo still works after the page has gone") {
            val jumps = MutableSharedFlow<UndoableJump>()
            val undone = mutableListOf<String>()
            val queue = ToastQueue()
            val [_, router, composition] =
                mountAt("/history", openListeningHistory = FakeHistory(jumps = jumps).open, onActionToast = queue::showAction)
            val toasts = mounts.mount { Div { ToastHost(queue) } }
            try {
                jumps.jumpTo("first") { undone += it }
                queue.messages.map { it.text } shouldContainExactly ["Playing from Ch\u00A013 · 0:00"]

                // The same words again: the queue would keep the first toast, and with it the first jump's Undo.
                jumps.jumpTo("second") { undone += it }
                queue.messages.size shouldBe 1

                router.navigate(Routes.home)
                awaitFrame()
                toasts.button("Undo").click()
                awaitFrame()

                undone shouldContainExactly ["second"]
                queue.messages.shouldBeEmpty()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("closing the toast lets the jump go, which a newer jump or a spent Undo does not") {
            val jumps = MutableSharedFlow<UndoableJump>()
            val letGo = mutableListOf<String>()
            val spent = CompletableDeferred<Unit>()
            val queue = ToastQueue()
            val [_, router, composition] =
                mountAt("/history", openListeningHistory = FakeHistory(jumps = jumps).open, onActionToast = queue::showAction)
            val toasts = mounts.mount { Div { ToastHost(queue) } }
            try {
                jumps.jumpTo("replaced", onLetGo = { letGo += it })
                jumps.jumpTo("spent", awaitSpent = { spent.await() }, onLetGo = { letGo += it })
                spent.complete(Unit)
                awaitFrame()
                queue.messages.shouldBeEmpty()

                jumps.jumpTo("closed", onLetGo = { letGo += it })
                toasts.querySelector(".t-x")!!.unsafeCast<HTMLElement>().click()
                awaitFrame()

                queue.messages.shouldBeEmpty()
                letGo shouldContainExactly ["closed"]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a jump that can't be undone says where it went, and no more") {
            val jumps = MutableSharedFlow<UndoableJump>()
            val told = mutableListOf<String>()
            val queue = ToastQueue()
            val [_, router, composition] =
                mountAt(
                    "/history",
                    openListeningHistory = FakeHistory(jumps = jumps).open,
                    onToast = { told += it },
                    onActionToast = queue::showAction,
                )
            try {
                jumps.jumpTo("first")
                jumps.jumpTo("into a finished book", canUndo = false)

                told shouldContainExactly ["Playing from Ch\u00A013 · 0:00"]
                // The first jump's Undo goes, as it does for any later jump.
                queue.messages.shouldBeEmpty()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a jump's Undo goes once it can do nothing, and with the shell that signing out takes down") {
            val jumps = MutableSharedFlow<UndoableJump>()
            val spent = CompletableDeferred<Unit>()
            val queue = ToastQueue()
            val [_, router, composition] =
                mountAt(
                    "/history",
                    openListeningHistory = FakeHistory(jumps = jumps).open,
                    onActionToast = queue::showAction,
                )
            try {
                jumps.jumpTo("into a book that is then removed", awaitSpent = { spent.await() })
                queue.messages.size shouldBe 1
                spent.complete(Unit)
                awaitFrame()
                queue.messages.shouldBeEmpty()

                jumps.jumpTo("before signing out")
                queue.messages.size shouldBe 1
                composition.dispose()
                queue.messages.shouldBeEmpty()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a jump says nothing until it plays, even after the page has gone, nor when it never does") {
            val jumps = MutableSharedFlow<UndoableJump>()
            val plays = CompletableDeferred<Boolean>()
            val queue = ToastQueue()
            val [_, router, composition] =
                mountAt("/history", openListeningHistory = FakeHistory(jumps = jumps).open, onActionToast = queue::showAction)
            try {
                jumps.jumpTo("never", awaitPlaying = { false }) {}
                queue.messages.shouldBeEmpty()

                jumps.jumpTo("later", awaitPlaying = plays::await) {}
                router.navigate(Routes.home)
                awaitFrame()
                queue.messages.shouldBeEmpty()

                plays.complete(true)
                awaitFrame()
                queue.messages.map { it.text } shouldContainExactly ["Playing from Ch\u00A013 · 0:00"]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("Back finds a long history where it was left, not at the day in the address") {
            val history = FakeHistory(readyHistory(longHistory(count = 900), openDay = "2025-11-02"))
            // Wide, as the runner's own window is: a page in a narrow frame lays out wide first, then again.
            val frame = frames.host(DESKTOP, height = 900)
            val [_, router, composition] =
                mountAt(
                    "/history?day=2025-11-02",
                    openListeningHistory = history.open,
                    beforeRouteChange = ::captureScrollBeforeRouteChange,
                    into = frame,
                )
            try {
                val port = frame.find(".shell-main")
                awaitUntil("the day in the address") {
                    document.activeElement != null && frame.host.ownerDocument
                        ?.activeElement
                        ?.tagName == "H2"
                }
                port.scrollTop += 3_000.0
                repeat(3) { awaitFrame() }
                val left = port.scrollTop
                left shouldBeGreaterThan 10_000.0

                router.leaveAndComeBack()
                awaitUntil("the scroll to be put back") { port.scrollTop > 0 }
                repeat(5) { awaitFrame() }

                port.scrollTop shouldBe (left plusOrMinus 2.0)
            } finally {
                composition.dispose()
                router.dispose()
            }
        }
    })

private suspend fun MutableSharedFlow<UndoableJump>.jumpTo(
    name: String,
    awaitPlaying: suspend () -> Boolean = { true },
    canUndo: Boolean = true,
    awaitSpent: suspend () -> Unit = { awaitCancellation() },
    onLetGo: (String) -> Unit = {},
    onUndo: (String) -> Unit = {},
) {
    withTimeout(2_000) { while (subscriptionCount.value == 0) delay(10) }
    emit(
        UndoableJump(
            text = "Playing from Ch\u00A013 · 0:00",
            awaitPlaying = awaitPlaying,
            canUndo = { canUndo },
            awaitSpent = awaitSpent,
            letGo = { onLetGo(name) },
            undo = { onUndo(name) },
        ),
    )
    awaitFrame()
}

private suspend fun Router.leaveAndComeBack() {
    navigate(Routes.discover)
    awaitFrame()
    window.history.back()
    awaitPopstate()
}
