package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import com.calypsan.listenup.client.presentation.profiles.NewPinProblem
import com.calypsan.listenup.client.presentation.profiles.PasswordProblem
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.design.buttonLabelled
import com.calypsan.listenup.web.design.closeDialogs
import androidx.compose.runtime.CompositionLocalProvider
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.browser.document
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

private const val PASSWORD = "correct horse"

/** Adding and changing a PIN from Edit Profile: one form, over the shared step-by-step setup. */
class PinDialogTest :
    FunSpec({
        val hosts = mutableListOf<HTMLElement>()
        val toasts = ToastQueue()

        afterTest {
            hosts.forEach {
                closeDialogs(it)
                it.remove()
            }
            hosts.clear()
        }

        val passwordStep =
            PinSetupUiState.EnterPassword("Ines", PasswordReason.NO_PIN_YET, PinGoal.OWN_PIN, isOnline = true)

        suspend fun show(
            state: MutableStateFlow<PinSetupUiState>,
            offer: PinOffer = PinOffer.Add,
            submitted: MutableList<Pair<String, String>> = mutableListOf(),
            onForgotPin: () -> Unit = {},
        ): HTMLElement {
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            hosts += host
            val session =
                fixedPinSetup(
                    offer = offer,
                    state = state,
                    onSubmit = { proof, pin -> submitted += proof to pin },
                    onForgotPin = onForgotPin,
                    onClose = { state.value = PinSetupUiState.Closed },
                )
            renderComposable(root = host) {
                CompositionLocalProvider(LocalToastQueue provides toasts) { PinDialogRoute(session) }
            }
            awaitFrame()
            return host
        }

        fun input(id: String) = document.getElementById(id) as HTMLInputElement

        suspend fun type(
            id: String,
            text: String,
        ) {
            input(id).value = text
            input(id).dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()
        }

        test("the password and a PIN typed the same twice go together") {
            val submitted = mutableListOf<Pair<String, String>>()
            show(MutableStateFlow(passwordStep), submitted = submitted)
            buttonLabelled("Add PIN")?.disabled shouldBe true

            type("pin-proof", PASSWORD)
            type("pin-new", "2580")
            document.activeElement?.id shouldBe "pin-again"
            type("pin-again", "2580")
            buttonLabelled("Add PIN").shouldNotBeNull().click()
            awaitFrame()

            submitted shouldContainExactly [PASSWORD to "2580"]
        }

        test("a forgotten password is reset in the dialog, for the account it already knows") {
            val state = MutableStateFlow<PinSetupUiState>(passwordStep)
            val reset = MutableStateFlow<ForgotPasswordUiState>(ForgotPasswordUiState.EnterEmail)
            val asked = mutableListOf<String>()
            var wasReset = false
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            hosts += host
            val session =
                fixedPinSetup(
                    offer = PinOffer.Add,
                    state = state,
                    onForgotPassword = {
                        state.value = PinSetupUiState.ResetPassword("ada@example.com", PasswordReason.NO_PIN_YET)
                    },
                    openReset = { fixedReset(reset, requestReset = { asked += it }) },
                    onPasswordReset = { wasReset = true },
                    onBack = { state.value = passwordStep },
                    onClose = { state.value = PinSetupUiState.Closed },
                )
            renderComposable(root = host) {
                CompositionLocalProvider(LocalToastQueue provides toasts) { PinDialogRoute(session) }
            }
            awaitFrame()

            buttonLabelled("Forgot password?").shouldNotBeNull().click()
            awaitFrame()
            host.textContent!! shouldContain "This resets the password for ada@example.com"
            document.getElementById("auth-reset-email").shouldBeNull()
            buttonLabelled("Ask for a reset").shouldNotBeNull().click()
            awaitFrame()
            asked shouldContainExactly ["ada@example.com"]

            buttonLabelled("Back").shouldNotBeNull().click()
            awaitFrame()
            document.getElementById("pin-proof").shouldNotBeNull()

            buttonLabelled("Forgot password?").shouldNotBeNull().click()
            reset.value = ForgotPasswordUiState.Complete
            awaitFrame()
            awaitFrame()
            wasReset shouldBe true
        }

        test("PINs that differ send nothing, and only the second is typed again") {
            val submitted = mutableListOf<Pair<String, String>>()
            val host = show(MutableStateFlow(passwordStep), submitted = submitted)
            type("pin-proof", PASSWORD)
            type("pin-new", "2580")
            type("pin-again", "2581")
            buttonLabelled("Add PIN").shouldNotBeNull().click()
            awaitFrame()

            submitted.size shouldBe 0
            input("pin-new").value shouldBe "2580"
            input("pin-again").value shouldBe ""
            host.textContent!! shouldContain "Those PINs don’t match"
        }

        test("only digits are taken, and four of them") {
            show(MutableStateFlow(passwordStep))
            type("pin-new", "2a58-01")
            input("pin-new").value shouldBe "2580"
        }

        test("after a wrong password the new PIN is still there") {
            val state = MutableStateFlow<PinSetupUiState>(passwordStep)
            val host = show(state)
            type("pin-proof", "a slip")
            type("pin-new", "2580")
            type("pin-again", "2580")
            state.value = passwordStep.copy(problem = PasswordProblem.WRONG)
            awaitFrame()

            host.textContent!! shouldContain "That password isn’t right."
            input("pin-again").value shouldBe "2580"
        }

        test("a wrong current PIN empties, says how many tries are left, and can be forgotten") {
            var forgot = false
            val state = MutableStateFlow<PinSetupUiState>(PinSetupUiState.EnterCurrentPin(isOnline = true))
            val host = show(state, offer = PinOffer.Change, onForgotPin = { forgot = true })
            type("pin-proof", "1111")
            state.value = PinSetupUiState.EnterCurrentPin(isOnline = true, problem = PinProblem.Wrong(2, isOffline = false))
            awaitFrame()
            // The effect that empties the field runs after the frame that shows the answer.
            awaitFrame()

            input("pin-proof").value shouldBe ""
            host.textContent!! shouldContain "2 tries left."
            buttonLabelled("Forgot PIN?").shouldNotBeNull().click()
            forgot shouldBe true
        }

        test("the dialog opens on what proves it is them, once it knows what that is") {
            val state = MutableStateFlow<PinSetupUiState>(PinSetupUiState.Starting)
            show(state, offer = PinOffer.Change)
            state.value = PinSetupUiState.EnterCurrentPin(isOnline = true)
            awaitFrame()
            awaitFrame()

            document.activeElement?.id shouldBe "pin-proof"

            state.value = passwordStep.copy(reason = PasswordReason.FORGOT_PIN)
            awaitFrame()
            awaitFrame()

            document.activeElement?.id shouldBe "pin-proof"
        }

        test("a proven current PIN isn't asked for again when the server couldn't be reached") {
            val state = MutableStateFlow<PinSetupUiState>(PinSetupUiState.EnterCurrentPin(isOnline = true))
            val host = show(state, offer = PinOffer.Change)
            state.value = PinSetupUiState.ChoosePin(PinGoal.OWN_PIN, problem = NewPinProblem.NO_SERVER)
            awaitFrame()

            document.getElementById("pin-proof").shouldBeNull()
            host.textContent!! shouldContain "can’t reach your server"
        }

        test("offline says so, and nothing can be sent") {
            val host = show(MutableStateFlow(passwordStep.copy(isOnline = false)))
            type("pin-proof", PASSWORD)
            type("pin-new", "2580")
            type("pin-again", "2580")
            host.textContent!! shouldContain "You’re offline."
            buttonLabelled("Add PIN")?.disabled shouldBe true
        }

        test("a saved PIN closes the dialog and says so") {
            val state = MutableStateFlow<PinSetupUiState>(passwordStep)
            val host = show(state)
            state.value = PinSetupUiState.Saved(isNew = true)
            awaitFrame()
            awaitFrame()

            state.value shouldBe PinSetupUiState.Closed
            host.querySelector("dialog").shouldBeNull()
            toasts.messages.map { it.text } shouldContainExactly ["PIN added"]
        }

        test("the page offers a PIN only where the server knows them") {
            for ([offer, label] in [PinOffer.None to null, PinOffer.Add to "Add a PIN", PinOffer.Change to "Change PIN"]) {
                val host = document.createElement("div") as HTMLElement
                document.body!!.appendChild(host)
                renderComposable(root = host) {
                    EditProfilePage(
                        editing(),
                        {},
                        {},
                        {},
                        {},
                        {},
                        {},
                        { _, _, _ -> },
                        {},
                        {},
                        {},
                        {},
                        pinOffer = offer,
                    )
                }
                awaitFrame()
                (buttonLabelled("Add a PIN") ?: buttonLabelled("Change PIN"))?.textContent?.trim() shouldBe label
                host.remove()
            }
        }
    })
