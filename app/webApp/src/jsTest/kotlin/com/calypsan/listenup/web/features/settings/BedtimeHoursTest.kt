package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.pressRealKey
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event

/** Bedtime's stock hours, 22:00 to 07:00. */
private val STOCK = BedtimeWindow(22 * 60, 7 * 60)

private const val TEN_FORTY_FIVE = 10 * 60 + 45

/** How long a save takes to come back through the database, long enough for a key to land in between. */
private const val ECHO_MS = 20L

private const val TAB_OUT_TIMEOUT_MS = 5_000L

/** Settings over a store that saves a window and shows it a moment later, as the database does. */
private class BedtimeStore(
    initial: BedtimeWindow = STOCK,
    private val isEchoing: Boolean = true,
) {
    var window by mutableStateOf(initial)

    /** False once the reader has gone to another page. */
    var isOnScreen by mutableStateOf(true)
    val saved = mutableListOf<Pair<Int, Int>>()

    fun mountIn(mounts: MountRegistry): HTMLElement =
        mounts.mount {
            val scope = rememberCoroutineScope()
            if (!isOnScreen) return@mount
            testSettingsPage(
                state = SettingsUiState(isLoading = false, bedtime = BedtimeSettings.DEFAULT.copy(enabled = true, window = window)),
                onBedtimeWindow = { start, end ->
                    saved += start to end
                    if (isEchoing) {
                        scope.launch {
                            delay(ECHO_MS)
                            window = BedtimeWindow(start, end)
                        }
                    }
                },
            )
        }
}

private fun HTMLElement.hour(index: Int): HTMLInputElement = querySelectorAll("input[type=time]").asList()[index] as HTMLInputElement

private fun HTMLElement.starts() = hour(0)

private fun HTMLElement.ends() = hour(1)

/** The words under [input] that say what is wrong with it, or null. */
private fun HTMLElement.problemWith(input: HTMLInputElement): String? = querySelector("#${input.id}-err")?.textContent

/**
 * Types a time part by part: the hour, the minutes, then `a` for AM. Every time here is a morning one, so a field drawn
 * on a 24-hour clock, which has no last part, takes the same keys.
 */
internal suspend fun HTMLInputElement.typeTime(vararg keys: String) {
    // Focusing it again would go back to its first part.
    if (document.activeElement != this) focus()
    keys.forEach { key ->
        pressRealKey(key)
        delay(ECHO_MS)
    }
}

/** Leaves the field and waits for the page to catch up. */
private suspend fun HTMLInputElement.leave() {
    blur()
    awaitFrame()
    delay(ECHO_MS * 2)
    awaitFrame()
}

/**
 * Runs [takeDown] with no field told that it lost the focus. Chromium tells one it is removing; a browser need not, and
 * then the page going is all the field hears.
 */
internal inline fun withoutBlur(takeDown: () -> Unit) {
    val swallow: (Event) -> Unit = { it.stopImmediatePropagation() }
    window.addEventListener("blur", swallow, true)
    try {
        takeDown()
    } finally {
        window.removeEventListener("blur", swallow, true)
    }
}

/** Says the tab is [state], `hidden` or `visible`, as the browser does: a tab under test is always visible. */
private fun turnTab(state: String) {
    val visibility = js("({ configurable: true })")
    visibility.value = state
    js("Object").defineProperty(document, "visibilityState", visibility)
    val _ = document.dispatchEvent(Event("visibilitychange"))
}

/** Gives the document its own visibility back. */
private fun stopTurningTab() {
    val _ = js("Reflect").deleteProperty(document, "visibilityState")
}

/**
 * Typing Bedtime's hours, with the browser's real keyboard. While someone types `10:45 AM` over `10:00 PM` the field
 * passes through 13:00 and 22:45, each a complete time, and none of them is what was meant.
 */
class BedtimeHoursTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest {
            (document.activeElement as? HTMLElement)?.blur()
            mounts.disposeAll()
            stopTurningTab()
        }

        test("a time typed part by part is saved once, when the field is left") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            store.saved.shouldBeEmpty()
            host.starts().leave()

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
            host.starts().value shouldBe "10:45"
        }

        test("Enter saves what is typed, and leaving afterwards does not save it again") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            pressRealKey("Enter")
            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
            host.starts().leave()

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
        }

        test("a time left half typed goes back to the saved one") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("Backspace")
            host.starts().value shouldBe ""
            host.starts().leave()

            store.saved.shouldBeEmpty()
            host.starts().value shouldBe "22:00"
        }

        test("clearing one part of a time leaves the others where they were") {
            val store = BedtimeStore(BedtimeWindow(9 * 60 + 30, STOCK.endMinute))
            val host = store.mountIn(mounts)

            host.starts().typeTime("Backspace", "8")
            host.starts().leave()

            store.saved shouldBe [8 * 60 + 30 to STOCK.endMinute]
        }

        test("an hour changed on another device shows while nobody is typing over it") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            store.window = BedtimeWindow(20 * 60, STOCK.endMinute)
            awaitFrame()

            host.starts().value shouldBe "20:00"
        }

        test("an hour changed on another device does not overwrite one being typed") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1")
            store.window = BedtimeWindow(20 * 60, 6 * 60)
            awaitFrame()
            host.starts().typeTime("0", "4", "5", "a")
            host.starts().leave()

            store.saved shouldBe [TEN_FORTY_FIVE to 6 * 60]
        }

        test("a field visited but not typed in saves nothing, and shows what another device chose meanwhile") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().focus()
            store.window = BedtimeWindow(20 * 60, STOCK.endMinute)
            awaitFrame()
            host.starts().leave()

            store.saved.shouldBeEmpty()
            host.starts().value shouldBe "20:00"
        }

        test("Ends typed before the new Starts has been saved keeps it") {
            val store = BedtimeStore(isEchoing = false)
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            host.starts().leave()
            host.ends().typeTime("0", "6", "1", "5")
            host.ends().leave()

            store.saved.last() shouldBe (TEN_FORTY_FIVE to 6 * 60 + 15)
        }

        test("Starts equal to Ends says so on Starts, and is not saved") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("0", "7", "0", "0", "a")
            host.starts().leave()

            host.problemWith(host.starts()) shouldBe "Can’t be the same as the end"
            host.problemWith(host.ends()) shouldBe null
            host.starts().value shouldBe "07:00"
            store.saved.shouldBeEmpty()
        }

        test("Ends equal to Starts says so on Ends, until either hour is changed") {
            val store = BedtimeStore(BedtimeWindow(9 * 60, STOCK.endMinute))
            val host = store.mountIn(mounts)

            host.ends().typeTime("0", "9", "0", "0", "a")
            host.ends().leave()

            host.problemWith(host.ends()) shouldBe "Can’t be the same as the start"
            host.problemWith(host.starts()) shouldBe null
            store.saved.shouldBeEmpty()

            host.starts().typeTime("0", "8")
            host.starts().leave()

            store.saved shouldBe [8 * 60 to 9 * 60]
            host.textContent.orEmpty() shouldNotContain "Can’t be the same"
        }

        test("tabbing out of the field saves") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)
            val starts = host.starts()

            starts.typeTime("1", "0", "4", "5", "a")
            // The browser's own clock button is a stop inside the field.
            withTimeout(TAB_OUT_TIMEOUT_MS) { while (document.activeElement == starts) pressRealKey("Tab") }

            document.activeElement shouldBe host.ends()
            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
        }

        // A phone's time picker closes with the focus still in the field, so what comes next is often not a blur.
        test("going to another page with the focus still in the field saves what is typed, once") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            store.isOnScreen = false
            awaitFrame()

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
        }

        test("going to another page saves what is typed even where the browser does not say the field lost the focus") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            withoutBlur {
                store.isOnScreen = false
                awaitFrame()
            }

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
        }

        test("going to another page with a time half typed saves nothing") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("Backspace")
            store.isOnScreen = false
            awaitFrame()

            store.saved.shouldBeEmpty()
        }

        test("a tab hidden mid-field saves what is typed, and coming back to leave the field does not save it again") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            turnTab("hidden")
            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
            awaitFrame()
            turnTab("visible")
            host.starts().leave()

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
            host.starts().value shouldBe "10:45"
        }

        test("a closing tab saves what is typed, once, though it says twice that it is going") {
            val store = BedtimeStore()
            val host = store.mountIn(mounts)

            host.starts().typeTime("1", "0", "4", "5", "a")
            val _ = window.dispatchEvent(Event("pagehide"))
            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
            turnTab("hidden")

            store.saved shouldBe [TEN_FORTY_FIVE to STOCK.endMinute]
        }
    })
