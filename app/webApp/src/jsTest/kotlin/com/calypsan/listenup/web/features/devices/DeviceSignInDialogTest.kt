package com.calypsan.listenup.web.features.devices

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeProblem
import com.calypsan.listenup.client.presentation.auth.DeviceToApprove
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.design.buttonLabelled
import com.calypsan.listenup.web.design.closeDialogs
import com.calypsan.listenup.web.features.profile.fixedPinSetup
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

/** Signing another device in from Devices: the code, then the question in the same dialog. */
class DeviceSignInDialogTest :
    FunSpec({
        val hosts = mutableListOf<HTMLElement>()

        afterTest {
            hosts.forEach {
                closeDialogs(it)
                it.remove()
            }
            hosts.clear()
        }

        val tv = DeviceToApprove(name = "Living Room TV", platform = "Android", deviceType = "tv")
        val question =
            ApproveDeviceUiState.Asking(
                device = tv,
                personId = "u1",
                personName = "Simon Archer",
                serverName = "Home",
                code = "K7QF-2M9X",
            )

        class Shown(
            initial: ApproveDeviceUiState,
        ) {
            val state = MutableStateFlow(initial)
            val pinState = MutableStateFlow<PinSetupUiState>(PinSetupUiState.Closed)
            val calls = mutableListOf<String>()
            val toasts = ToastQueue()
            var isOpen by mutableStateOf(true)

            val text: String get() = document.querySelector("dialog.dlg")?.textContent.orEmpty()

            suspend fun type(code: String) {
                val input = document.getElementById("device-code") as HTMLInputElement
                input.value = code
                input.dispatchEvent(Event("input", EventInit(bubbles = true)))
                awaitFrame()
            }

            suspend fun become(next: ApproveDeviceUiState) {
                state.value = next
                awaitFrame()
                awaitFrame()
            }

            suspend fun press(label: String) {
                buttonLabelled(label).shouldNotBeNull().click()
                awaitFrame()
            }
        }

        suspend fun show(initial: ApproveDeviceUiState = ApproveDeviceUiState.EnterCode()): Shown {
            val shown = Shown(initial)
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            hosts += host
            val session =
                fixedDeviceSignIn(
                    state = shown.state,
                    onCode = { shown.calls += it },
                    onApprove = { shown.calls += "approve" },
                    onDecline = { shown.calls += "decline" },
                    onStartOver = { shown.state.value = ApproveDeviceUiState.EnterCode() },
                    onSignedIn = { shown.calls += "refresh" },
                    pin = fixedPinSetup(state = shown.pinState, onStart = { shown.calls += "pin" }),
                )
            renderComposable(root = host) {
                CompositionLocalProvider(LocalToastQueue provides shown.toasts) {
                    DeviceSignInRoute(session, isOpen = shown.isOpen, onClose = { shown.isOpen = false })
                }
            }
            awaitFrame()
            awaitFrame()
            return shown
        }

        test("the eighth letter sends the code, however it was typed") {
            val shown = show()
            document.activeElement?.id shouldBe "device-code"

            shown.type("k7qf-2m9")
            shown.calls.shouldContainExactly()
            buttonLabelled("Continue")!!.disabled shouldBe true

            shown.type("k7qf-2m9x")
            shown.calls.shouldContainExactly("K7QF2M9X")
        }

        test("while the code is checked it says so") {
            val shown = show()
            shown.type("K7QF2M9X")
            shown.become(ApproveDeviceUiState.EnterCode(isChecking = true))

            shown.text shouldContain "Checking the code"
            buttonLabelled("Checking…")!!.disabled shouldBe true
        }

        test("a wrong code stays to be corrected, and its message goes with the first correction") {
            val shown = show()
            shown.type("K7QF2M9Y")
            shown.become(ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.NOT_VALID))

            shown.text shouldContain "That code isn’t right, or it has expired. Check the one on your TV."
            (document.getElementById("device-code") as HTMLInputElement).value shouldBe "K7QF2M9Y"
            buttonLabelled("Continue")!!.disabled shouldBe true

            shown.type("K7QF2M9")
            shown.text shouldNotContain "isn’t right"
            shown.type("K7QF2M9X")
            shown.calls.shouldContainExactly("K7QF2M9Y", "K7QF2M9X")
        }

        test("a server that can't be reached is tried again with the same code") {
            val shown = show()
            shown.type("K7QF2M9X")
            shown.become(ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.NO_SERVER))

            shown.text shouldContain "ListenUp can’t reach your server."
            shown.press("Try again")
            shown.calls.shouldContainExactly("K7QF2M9X", "K7QF2M9X")
        }

        test("the question takes the code's place, with focus on its words and not on an answer") {
            val shown = show()
            shown.become(question)

            document.activeElement?.textContent shouldBe "Sign in to Living Room TV as Simon?"
            shown.text shouldContain "Android TV"
            shown.text shouldContain "K7QF-2M9X"
            shown.text shouldContain "Only sign in a device that’s in front of you and showing this code."
            shown.press("Sign in")
            shown.press("Not me")
            shown.calls.shouldContainExactly("approve", "decline")
        }

        test("a device without a name is still asked about") {
            val shown = show(question.copy(device = tv.copy(name = null)))
            shown.text shouldContain "Sign in to this Android TV as Simon?"
            shown.text shouldContain "It has no name of its own"
        }

        test("closing the question answers nothing") {
            val shown = show(question)
            document
                .querySelector("dialog.dlg")!!
                .dispatchEvent(Event("cancel", EventInit(cancelable = true)))
            awaitFrame()

            document.querySelector("dialog.dlg").shouldBeNull()
            shown.calls.shouldContainExactly()
        }

        test("an answer on its way can't be given twice, and one that failed keeps the question") {
            val shown = show(question.copy(isAnswering = true))
            shown.press("Signing in…")
            shown.press("Not me")
            shown.calls.shouldContainExactly()

            shown.become(question.copy(problem = DeviceCodeProblem.NO_SERVER))
            shown.text shouldContain "ListenUp can’t reach your server. Try again in a moment."
            shown.press("Sign in")
            shown.calls.shouldContainExactly("approve")
        }

        test("once it is signed in the dialog closes, a toast says so and the list is read again") {
            val shown = show(question)
            shown.become(ApproveDeviceUiState.Approved(tv))

            shown.isOpen shouldBe false
            shown.calls.shouldContainExactly("refresh")
            shown.toasts.messages
                .map { it.text }
                .shouldContainExactly("Living Room TV is signed in")
            shown.state.value shouldBe ApproveDeviceUiState.EnterCode()
        }

        test("after Not me nothing was signed in, and it says that") {
            val shown = show(question)
            shown.become(ApproveDeviceUiState.Declined)

            shown.isOpen shouldBe false
            shown.calls.shouldContainExactly()
            shown.toasts.messages
                .map { it.text }
                .shouldContainExactly("Nothing was signed in")
        }

        test("someone without a PIN makes one first, in the PIN dialog, and the question comes back") {
            val shown = show(ApproveDeviceUiState.PinNeeded(tv, "u1", "Simon Archer"))
            shown.text shouldContain "Other people use Living Room TV. A PIN keeps your library yours."
            shown.press("Make a PIN")
            shown.calls.shouldContainExactly("pin")

            shown.pinState.value =
                PinSetupUiState.EnterPassword("Simon", PasswordReason.NO_PIN_YET, PinGoal.OWN_PIN, isOnline = true)
            awaitFrame()
            awaitFrame()
            document.querySelectorAll("dialog.dlg").length shouldBe 1
            shown.text shouldContain "Add a PIN"

            shown.pinState.value = PinSetupUiState.Closed
            shown.become(question)
            shown.text shouldContain "Sign in to Living Room TV as Simon?"
        }
    })
