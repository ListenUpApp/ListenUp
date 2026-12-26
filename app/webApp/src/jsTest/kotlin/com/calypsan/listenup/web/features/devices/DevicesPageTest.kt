package com.calypsan.listenup.web.features.devices

import com.calypsan.listenup.api.error.AuthError.SessionExpired
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.presentation.settings.DeviceRow
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.buttonLabelled
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/** Two days back, so the relative time is stable to read. */
private const val NOW_MS = 1_000_000_000L

private const val TWO_DAYS_MS = 172_800_000L

private fun device(
    id: String,
    name: String,
    isCurrent: Boolean = false,
    lastUsedAt: Long = NOW_MS - TWO_DAYS_MS,
    deviceType: String? = null,
) = DeviceRow(
    sessionId = id,
    displayName = name,
    secondary = "iOS 17.2 · ListenUp 1.0.0",
    lastUsedAt = lastUsedAt,
    isCurrent = isCurrent,
    deviceType = deviceType,
)

private fun ready(
    vararg devices: DeviceRow,
    signingOut: Set<String> = [],
    signingOutOthers: Boolean = false,
) = DevicesUiState.Ready(devices = devices.toList(), signingOut = signingOut, signingOutOthers = signingOutOthers)

/** The buttons that end a session, apart from the one that signs a device in. */
private fun HTMLElement.signOutButtons() = querySelectorAll(".dev-card button[aria-label^=\"Sign out\"]")

/**
 * Devices, and mostly the one rule that matters: you cannot revoke yourself by accident.
 */
class DevicesPageTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        test("each device draws the icon of its kind, so a tablet and a browser do not look alike") {
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(
                            device("s1", "This iPad", isCurrent = true, deviceType = "tablet"),
                            device("s2", "Chrome", deviceType = "browser"),
                            device("s3", "Mystery", deviceType = "toaster"),
                        ),
                        NOW_MS,
                        {},
                        {},
                        {},
                        {},
                    )
                }

            fun iconOf(glyph: String): String =
                host
                    .querySelectorAll(".dev-card-icon[data-glyph=\"$glyph\"] path")
                    .let { paths ->
                        (0 until paths.length).joinToString(" ") {
                            paths
                                .item(it)!!
                                .unsafeCast<HTMLElement>()
                                .getAttribute("d")
                                .orEmpty()
                        }
                    }

            iconOf("tablet").isNotEmpty() shouldBe true
            iconOf("browser").isNotEmpty() shouldBe true
            iconOf("unknown").isNotEmpty() shouldBe true
            setOf(iconOf("tablet"), iconOf("browser"), iconOf("unknown")).size shouldBe 3
        }

        test("this device is shown apart, and carries no sign-out button of its own") {
            // Revoking your own session is signing yourself out — a different intention from ending
            // one on a laptop you no longer have. A button doing the first while looking like the
            // second is the trap this separation exists to avoid.
            val host =
                mounts.mount { DevicesPage(ready(device("s1", "This Mac", isCurrent = true)), NOW_MS, {}, {}, {}, {}) }

            host.textContent.orEmpty() shouldContain "This device"
            // The only buttons on the page are the deliberate one at the bottom.
            host.signOutButtons().length shouldBe 0
        }

        test("other devices each get their own sign-out, naming the device") {
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "Simon's iPhone")),
                        NOW_MS,
                        {},
                        {},
                        {},
                        {},
                    )
                }

            val buttons = host.signOutButtons()
            buttons.length shouldBe 1
            (buttons.item(0) as HTMLElement).getAttribute("aria-label") shouldBe "Sign out Simon's iPhone"
        }

        test("signing out a device reports that device, not the first in the list") {
            var revoked: String? = null
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "iPhone"), device("s3", "iPad")),
                        NOW_MS,
                        { revoked = it },
                        {},
                        {},
                        {},
                    )
                }

            (host.signOutButtons().item(1) as HTMLElement).click()

            revoked shouldBe "s3"
        }

        test("a device already signing out cannot be asked twice") {
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "iPhone"), signingOut = setOf("s1")),
                        NOW_MS,
                        {},
                        {},
                        {},
                        {},
                    )
                }

            val button = host.signOutButtons().item(0) as HTMLElement
            button.getAttribute("disabled") shouldBe ""
            button.textContent shouldContain "Signing out"
        }

        test("the current device says it is active now rather than guessing at a timestamp") {
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true, lastUsedAt = 0L)),
                        NOW_MS,
                        {},
                        {},
                        {},
                        {},
                    )
                }

            host.textContent.orEmpty() shouldContain "Active now"
        }

        test("a device can be signed in from here, between this one and the others") {
            var typing = 0
            val host =
                mounts.mount {
                    DevicesPage(ready(device("s1", "This Mac", isCurrent = true)), NOW_MS, {}, {}, {}, { typing++ })
                }

            host.textContent.orEmpty() shouldContain "Sign in a deviceType the code your TV is showing"
            buttonLabelled("Type a code")!!.click()

            typing shouldBe 1
        }

        test("another device says how long ago it was used") {
            val host = mounts.mount { DevicesPage(ready(device("s2", "iPhone")), NOW_MS, {}, {}, {}, {}) }

            host.textContent.orEmpty() shouldContain "2 days ago"
        }

        test("signing out the other devices asks first, and says this device stays signed in") {
            // The consequence someone actually needs to know before pressing it — and it must be the
            // true one: the action spares the device it is pressed on.
            var signedOut = 0
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "Pixel")),
                        NOW_MS,
                        {},
                        { signedOut++ },
                        {},
                        {},
                    )
                }

            val button = host.querySelector(".dev-danger button") as HTMLElement
            button.textContent.orEmpty() shouldContain "Sign out all other devices"
            button.click()
            awaitFrame()

            signedOut shouldBe 0
            val dialog = host.querySelector("dialog.dlg").shouldNotBeNull()
            dialog.textContent.orEmpty() shouldContain "This one stays signed in"
            dialog.textContent.orEmpty() shouldNotContain "including this one"
        }

        test("confirming is what signs the other devices out") {
            var signedOut = 0
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "Pixel")),
                        NOW_MS,
                        {},
                        { signedOut++ },
                        {},
                        {},
                    )
                }

            (host.querySelector(".dev-danger button") as HTMLElement).click()
            awaitFrame()
            (host.querySelectorAll("dialog.dlg .dlg-actions button").item(1) as HTMLElement).click()

            signedOut shouldBe 1
        }

        test("cancelling leaves every session alone") {
            var signedOut = 0
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "Pixel")),
                        NOW_MS,
                        {},
                        { signedOut++ },
                        {},
                        {},
                    )
                }

            (host.querySelector(".dev-danger button") as HTMLElement).click()
            awaitFrame()
            (host.querySelectorAll("dialog.dlg .dlg-actions button").item(0) as HTMLElement).click()
            awaitFrame()

            signedOut shouldBe 0
            host.querySelector("dialog.dlg") shouldBe null
        }

        test("with no other device there is nothing to sign out of, so no button offers to") {
            val host =
                mounts.mount { DevicesPage(ready(device("s1", "This Mac", isCurrent = true)), NOW_MS, {}, {}, {}, {}) }

            host.querySelector(".dev-danger") shouldBe null
        }

        test("while the other devices are being signed out the button says so and cannot be pressed again") {
            val host =
                mounts.mount {
                    DevicesPage(
                        ready(device("s1", "This Mac", isCurrent = true), device("s2", "Pixel"), signingOutOthers = true),
                        NOW_MS,
                        {},
                        {},
                        {},
                        {},
                    )
                }

            val button = host.querySelector(".dev-danger button") as HTMLButtonElement
            button.textContent.orEmpty() shouldContain "Signing out other devices"
            button.disabled shouldBe true
            button.click()
            awaitFrame()
            host.querySelector("dialog.dlg") shouldBe null
        }

        test("signing out of nowhere else says so rather than showing an empty heading") {
            val host =
                mounts.mount { DevicesPage(ready(device("s1", "This Mac", isCurrent = true)), NOW_MS, {}, {}, {}, {}) }

            host.textContent.orEmpty() shouldContain "You are not signed in anywhere else."
        }

        test("a failed load offers a way to try again when trying again could work") {
            var retried = 0
            val host =
                mounts.mount {
                    DevicesPage(
                        DevicesUiState.Error(TransportError.NetworkUnavailable(debugInfo = "offline")),
                        NOW_MS,
                        {},
                        {},
                        { retried++ },
                        {},
                    )
                }

            (host.querySelector("button") as HTMLElement).click()

            retried shouldBe 1
        }

        test("a failure the reader has to act on is not offered a retry that cannot work") {
            // This test used to assert the opposite, with an InternalError — which is isRetryable
            // = false — so it was pinning the dead button in place. The case that exposed it: an
            // expired session reads "Please sign in again." directly above a Try again that can
            // only fail again, which is a way out only in appearance.
            val host =
                mounts.mount {
                    DevicesPage(DevicesUiState.Error(SessionExpired()), NOW_MS, {}, {}, {}, {})
                }

            host.textContent.orEmpty() shouldContain "Please sign in again."
            host.querySelectorAll("button").length shouldBe 0
        }
    })
