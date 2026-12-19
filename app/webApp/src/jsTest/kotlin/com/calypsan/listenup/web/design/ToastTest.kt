package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.error.UnexpectedClientError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.MouseEvent

class ToastTest :
    FunSpec({
        val mounts = MountRegistry()
        val frames = ViewportFrames()
        afterTest {
            mounts.disposeAll()
            frames.disposeAll()
        }

        fun mount(content: @Composable () -> Unit): HTMLElement = mounts.mount { WebAppSurface { content() } }

        test("a queue starts with no toast — but its polite live region is already there, waiting") {
            // A region inserted together with its words is announced unreliably, and for `status` often
            // not at all (#1562, M-T1): the region must exist before the first toast is added to it.
            val host = mount { ToastHost(ToastQueue()) }

            host.querySelectorAll(".toast").length shouldBe 0
            val region = host.querySelector(".toastwrap") as HTMLElement
            region.getAttribute("aria-live") shouldBe "polite"
        }

        test("a shown toast reaches the DOM with its text") {
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }

            queue.show("Could not reach the server.", ToastTone.Failure)
            awaitFrame()

            (host.querySelector(".toast") as HTMLElement)
                .textContent
                .orEmpty() shouldContain "Could not reach the server."
        }

        test("a failure interrupts, a notice waits") {
            // The role is not decoration: a toast is the ONLY report a failure gets on this
            // platform, so a screen reader has to be told immediately rather than at the next
            // pause. `alert` and `status` carry exactly that difference.
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }

            val region = host.querySelector(".toastwrap") as HTMLElement
            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()
            // Said by the region it was added to, which was already on the page.
            host.querySelector(".toastwrap") shouldBe region
            (host.querySelector(".toast") as HTMLElement).hasAttribute("role") shouldBe false

            queue.show("It broke.", ToastTone.Failure)
            awaitFrame()
            val toasts = host.querySelectorAll(".toast")
            (toasts.item(1) as HTMLElement).getAttribute("role") shouldBe "alert"
        }

        test("a failure stays until it is dismissed; a notice retires itself") {
            // WCAG 2.2.1: a failure's words must not vanish on a timer before a slow reader, or a
            // screen reader's queue, gets to them. A notice is only confirming what you just did.
            val queue = ToastQueue()
            val host = mount { ToastHost(queue, noticeLifetimeMs = SHORT_LIFETIME_MS) }

            queue.show("It broke.", ToastTone.Failure)
            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()
            delay(SHORT_LIFETIME_MS * 4)
            awaitFrame()

            host.querySelectorAll(".toast").length shouldBe 1
            (host.querySelector(".toast") as HTMLElement).textContent.orEmpty() shouldContain "It broke."
        }

        test("a notice that offers Undo never retires itself: the offer is the only way back (WCAG 2.2.1)") {
            val queue = ToastQueue()
            val host = mount { ToastHost(queue, noticeLifetimeMs = SHORT_LIFETIME_MS) }

            queue.show("Matched to Project Hail Mary", ToastTone.Notice, ToastAction("Undo") {})
            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()
            delay(SHORT_LIFETIME_MS * 4)
            awaitFrame()

            host.querySelectorAll(".toast").length shouldBe 1
            (host.querySelector(".toast") as HTMLElement).textContent.orEmpty() shouldContain "Undo"
        }

        test("a notice under the pointer or focus waits for the reader") {
            val queue = ToastQueue()
            val host = mount { ToastHost(queue, noticeLifetimeMs = SHORT_LIFETIME_MS) }

            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()
            (host.querySelector(".toast") as HTMLElement).dispatchEvent(MouseEvent("mouseenter"))
            delay(SHORT_LIFETIME_MS * 4)
            awaitFrame()

            host.querySelectorAll(".toast").length shouldBe 1
        }

        test("the same failure twice does not stack twice") {
            // `message` is a per-subtype constant, so a retry loop emits identical text over and
            // over. Three copies of one line tell the reader nothing the first did not.
            val queue = ToastQueue()

            val first = queue.show("Could not reach the server.", ToastTone.Failure)
            val second = queue.show("Could not reach the server.", ToastTone.Failure)

            second shouldBe first
            queue.messages.size shouldBe 1
        }

        test("a repeat only collapses against the newest, not anything still on screen") {
            // Otherwise A, B, A would silently drop the second A — which is a real sequence (two
            // failing operations interleaving) and the reader needs to see that A happened again.
            val queue = ToastQueue()

            queue.show("A", ToastTone.Failure)
            queue.show("B", ToastTone.Failure)
            queue.show("A", ToastTone.Failure)

            queue.messages.map { it.text } shouldBe ["A", "B", "A"]
        }

        test("the stack is capped, and it is the oldest that goes") {
            // A toast tower is an error page with worse manners. The newest failure is the one
            // still happening, so it is the one that must survive.
            val queue = ToastQueue()

            ["one", "two", "three", "four"].forEach { queue.show(it, ToastTone.Failure) }

            queue.messages.map { it.text } shouldBe ["two", "three", "four"]
        }

        test("dismissing takes exactly the toast that was clicked") {
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }
            queue.show("first", ToastTone.Failure)
            queue.show("second", ToastTone.Failure)
            awaitFrame()

            (host.querySelectorAll(".t-x").item(0) as HTMLElement).click()
            awaitFrame()

            queue.messages.map { it.text } shouldBe ["second"]
            host.querySelectorAll(".toast").length shouldBe 1
        }

        test("dismissing one of two identical toasts leaves the other") {
            // The reason a toast is keyed by id rather than by its text. `message` is a
            // per-subtype constant, so two live toasts saying the SAME thing is the ordinary
            // case, not a corner — and dismissing by text would silently take both.
            //
            // Written after a sabotage pass found the earlier version of this spec could not
            // tell the two implementations apart: it used two different strings, so text and id
            // picked the same toast and swapping them changed nothing.
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }
            queue.show("Could not reach the server.", ToastTone.Failure)
            queue.show("Something else failed.", ToastTone.Failure)
            val second = queue.show("Could not reach the server.", ToastTone.Failure)
            awaitFrame()

            queue.dismiss(second)
            awaitFrame()

            queue.messages.map { it.text } shouldBe
                ["Could not reach the server.", "Something else failed."]
            host.querySelectorAll(".toast").length shouldBe 2
        }

        test("dismissing an id that has already gone is not an error") {
            // Expiry and a click race by construction — the timer can fire between the mouse
            // going down and the handler running.
            val queue = ToastQueue()
            val id = queue.show("gone", ToastTone.Failure)

            queue.dismiss(id)
            queue.dismiss(id)

            queue.messages shouldBe []
        }

        test("an error's own words are what the toast says") {
            // `message` is written to be shown. Nothing here reinterprets it, and nothing
            // substring-matches it — it is a constant, so a match would be redundant or wrong.
            TransportError.NetworkUnavailable().toastText() shouldBe
                TransportError.NetworkUnavailable().message
            InternalError().toastText() shouldBe InternalError().message
        }

        test("a server fault names its reference, and an app-side fault says it happened in the app") {
            InternalError(correlationId = "1a2b3c4d-5e6f").toastText() shouldBe
                "Something went wrong on the server. Reference 1a2b3c4d."
            UnexpectedClientError(debugInfo = "IllegalStateException: boom").toastText() shouldBe
                "Something went wrong in the app."
        }

        test("a rate limit says how long, because its constant cannot") {
            // The one subtype whose body-level message has to omit something the reader needs:
            // the wait is per-instance and the constant is not.
            val text = AuthError.RateLimited(retryAfterSeconds = 42).toastText()

            text shouldContain "42s"
            text shouldBe "Too many attempts. Try again in 42s."
        }
        test("the dismiss control is a real, named button") {
            // ⛔ It was a `<span role=button>` with no tab stop and no key handler — announced as a
            // button, and then impossible to press from the keyboard.
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }
            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()

            val dismiss = host.querySelector(".toast .t-x") as HTMLElement
            dismiss.tagName shouldBe "BUTTON"
            dismiss.getAttribute("type") shouldBe "button"
            dismiss.getAttribute("aria-label") shouldBe "Dismiss notification"

            dismiss.click()
            awaitFrame()
            host.querySelectorAll(".toast").length shouldBe 0
        }

        test("a toast's one action is a real button that acts, then takes the toast away") {
            // Undo after a one-tap pick, Try again after a sync that did not reach the server: the
            // toast is the only place either is offered, so it has to be a press the keyboard can make.
            var undone = 0
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }
            queue.show("Matched to Piranesi", ToastTone.Notice, ToastAction("Undo") { undone++ })
            awaitFrame()

            val action = host.querySelector(".toast .t-act") as HTMLElement
            action.tagName shouldBe "BUTTON"
            action.getAttribute("type") shouldBe "button"
            action.textContent.orEmpty().trim() shouldBe "Undo"

            action.click()
            awaitFrame()
            undone shouldBe 1
            host.querySelectorAll(".toast").length shouldBe 0
        }

        test("on a phone a long toast takes the width it needs, not half the window") {
            val queue = ToastQueue()
            val frame = frames.mount(PHONE) { ToastHost(queue) }
            queue.show("Following Ultimate Read Order for Cosmere", ToastTone.Notice, ToastAction("Undo") {})
            awaitFrame()

            val toast = frame.rect(frame.find(".toast"))
            toast.width shouldBeGreaterThan PHONE * 0.8
            toast.left shouldBeGreaterThanOrEqual 0.0
            toast.right shouldBeLessThanOrEqual PHONE.toDouble()
        }

        test("a toast without an action draws no action button") {
            val queue = ToastQueue()
            val host = mount { ToastHost(queue) }
            queue.show("Saved.", ToastTone.Notice)
            awaitFrame()

            host.querySelectorAll(".toast .t-act").length shouldBe 0
        }
    })

/** Short enough to wait out in a spec; the real lifetime is seven seconds. */
private const val SHORT_LIFETIME_MS = 60L
