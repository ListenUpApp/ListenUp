package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.awaitPopstate
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.design.awaitThat
import com.calypsan.listenup.web.design.litRow
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.forgetScrollMemory
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

/** Search in Settings, through the real shell and the browser's own history. */
class SettingsSearchTest :
    FunSpec({
        val frames = ViewportFrames()
        var open: Router? = null

        fun app(
            path: String = "/settings",
            width: Int = 1280,
            search: FakeSettingsSearch = FakeSettingsSearch(),
            start: (ViewportFrame) -> Router = { openSettingsApp(path, it, search = search) },
        ): ViewportFrame = frames.host(width, 900).also { open = start(it) }

        afterTest {
            open?.dispose()
            open = null
            frames.disposeAll()
            forgetScrollMemory()
        }

        test("typing puts results where the sections were, says how many, and keeps the words in the address") {
            val frame = app()
            frame.sections() shouldContain "Playback"

            frame.type("sle")

            frame.hits() shouldBe ["Default sleep timer", "Bedtime", "Sleep after"]
            frame.sections() shouldBe ["Sleep timer"]
            frame.find(".set-search [role=status]").textContent shouldBe "3 results"
            window.location.pathname + window.location.search shouldBe "/settings?q=sle"
        }

        test("a keystroke is not a step back: Back leaves Settings in one") {
            val frame = app("/library")
            open!!.navigate(Routes.settings)
            awaitThat("Settings") { frame.findAll(".set-search input").isNotEmpty() }
            frame.type("s")
            frame.type("sl")

            window.history.back()
            awaitPopstate()

            window.location.pathname shouldBe "/library"
        }

        test("a result shows the match, where the setting is, and the word that found it") {
            val frame = app("/settings?q=sign%20out")
            awaitThat("results") { frame.hits().isNotEmpty() }
            frame.find(".set-hit-path").textContent shouldBe "Account/Devices"
            frame.find(".set-hit-m").textContent shouldBe "Sign out"

            frame.type("dark mode")

            frame.find(".set-hit-why").textContent shouldBe "Matches “dark mode”"
            frame.findAll(".set-hit-path").shouldBeEmpty()
        }

        test("nothing found says so, on the page and aloud") {
            val frame = app()
            frame.type("podcast")

            frame.find(".empty h2").textContent shouldBe "No settings match “podcast”"
            frame.find(".set-search [role=status]").textContent shouldBe "No settings match “podcast”"
        }

        test("while the server has yet to answer it says it is waiting, on the page and aloud, until the answer comes") {
            val search = FakeSettingsSearch().apply { awaitsServer = true }
            val frame = app(search = search)
            frame.type("podcast")

            frame.find(".empty h2").textContent shouldBe "Waiting for your server"
            frame.find(".empty").textContent.orEmpty() shouldContain "Some settings only show up once it answers."
            frame.find(".set-search [role=status]").textContent shouldBe "Waiting for your server"

            search.awaitsServer = false
            awaitFrame()

            frame.find(".set-search [role=status]").textContent shouldBe "No settings match “podcast”"
        }

        test("Clear and Escape bring the sections back, plain address and all, with focus in the field") {
            val frame = app()
            frame.type("theme")
            frame.find(".set-search button[aria-label=Clear]").click()
            awaitFrame()

            frame.sections() shouldContain "Playback"
            window.location.search shouldBe ""
            frame.field().value shouldBe ""
            frame.focused() shouldBe frame.field()

            frame.type("theme")
            frame.find(".set-hits button").press("Escape")
            awaitFrame()

            frame.sections() shouldContain "Playback"
            frame.focused() shouldBe frame.field()
        }

        test("Escape is left alone when there is nothing to clear, or while a word is being composed") {
            val frame = app()
            frame.field().press("Escape").defaultPrevented shouldBe false

            frame.type("theme")
            frame.field().press("Escape", composing = true)
            awaitFrame()

            frame.field().value shouldBe "theme"
        }

        test("a setting on Settings itself: the search ends and its row lights, without being changed") {
            val changed = mutableListOf<Boolean>()
            val frame =
                app { frame ->
                    openSettingsApp("/settings", frame, settings = fixedSettings(FULL_SETTINGS, onBedtimeEnabled = { changed += it }))
                }
            frame.type("bedtime")
            frame.choose("Bedtime")

            awaitThat("Bedtime to light") { frame.litRow() == "bedtime" }
            frame.field().value shouldBe ""
            window.location.pathname + window.location.search shouldBe "/settings"
            frame.focused()?.getAttribute("aria-label") shouldBe "Bedtime"
            changed.shouldBeEmpty()
        }

        test("a setting on a deeper page: it opens there lit, nothing is pressed, and Back returns to the results") {
            var signedOut = 0
            val search = FakeSettingsSearch()
            val frame =
                app { frame -> openSettingsApp("/settings", frame, search = search, onSignOutOthers = { signedOut++ }) }
            frame.type("sign out")
            frame.choose("Sign out all other devices")

            awaitThat("the button's row to light") { frame.litRow() == "sign-out-other-devices" }
            window.location.pathname + window.location.search shouldBe "/settings/devices"
            frame.findAll("dialog[open]").shouldBeEmpty()
            signedOut shouldBe 0

            window.history.back()
            awaitPopstate()
            awaitThat("the results again") { frame.hits().isNotEmpty() }

            frame.field().value shouldBe "sign out"
            frame.litRow() shouldBe null
            search.opened shouldBe 1
        }

        // In the runner's own document: the shell's focus on a new page's heading reads that document, not a frame's.
        test("on a deeper page focus stays on the row, not on the page's heading") {
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            try {
                val page = ViewportFrame(host, window, window.innerWidth, window.innerHeight)
                open = openSettingsApp("/settings", page)
                page.type("sign out")
                page.choose("Sign out all other devices")
                awaitThat("the button's row to light") { page.litRow() == "sign-out-other-devices" }
                // Longer than the heading is watched for.
                delay(800)

                page.focused()?.getAttribute("aria-label") shouldBe "Sign out all other devices"
            } finally {
                host.remove()
            }
        }

        test("going forward to a landed page, or opening it again, does not light the row again") {
            val frame = app("/settings?q=sign%20out")
            awaitThat("results") { frame.hits().isNotEmpty() }
            frame.choose("Sign out all other devices")
            awaitThat("the row to light") { frame.litRow() != null }

            window.history.back()
            awaitPopstate()
            window.history.forward()
            awaitPopstate()
            delay(300)

            window.location.pathname shouldBe "/settings/devices"
            frame.litRow() shouldBe null
        }

        test("an admin's setting opens on the admin page it is on") {
            val frame = app()
            frame.type("remote url")
            frame.choose("Remote URL")

            awaitThat("the field's row to light") { frame.litRow() == "remote-url" }
            window.location.pathname shouldBe "/admin/settings"
        }

        test("a row that is not there after all leaves the page open and unlit") {
            val frame =
                app { frame ->
                    openSettingsApp(
                        "/settings?q=sign%20out",
                        frame,
                        devices = DevicesUiState.Ready(TWO_DEVICES.devices.filter { it.isCurrent }),
                    )
                }
            awaitThat("results") { frame.hits().isNotEmpty() }
            frame.choose("Sign out all other devices")
            delay(300)

            frame.find("h1").textContent shouldBe "Devices"
            frame.litRow() shouldBe null
        }

        test("an address naming a setting this build does not know only opens the page") {
            val frame = app("/settings?setting=teleport")
            delay(200)

            frame.litRow() shouldBe null
            window.location.search shouldBe ""
            frame.sections() shouldContain "Playback"
        }

        test("leaving Settings ends the search") {
            val search = FakeSettingsSearch()
            val frame = app(search = search)
            frame.type("theme")

            open!!.navigate(Routes.library)
            awaitThat("the search to close") { search.closed == 1 }
            open!!.navigate(Routes.settings)
            awaitThat("Settings again") { frame.findAll(".set-search input").isNotEmpty() }

            frame.field().value shouldBe ""
            frame.sections() shouldContain "Playback"
        }

        test("search is there before the settings are") {
            val frame = app { openSettingsApp("/settings", it, settings = fixedSettings(SettingsUiState(isLoading = true))) }

            frame.type("theme")

            frame.hits() shouldBe ["Theme"]
        }

        test("punctuation alone is no search: the sections stay and nothing is said") {
            val frame = app()
            frame.type("!")

            frame.sections() shouldContain "Playback"
            frame.find(".set-search [role=status]").textContent shouldBe ""
        }

        test("the field and every result can be reached by keyboard and show a ring") {
            val frame = app()
            frame.type("sle")

            frame.findAll(".set-hits button").shouldNotBeEmpty()
            frame.findAll(".set-hits button").forEach { hit ->
                hit.focus()
                frame.focused() shouldBe hit
                frame.style(hit).outlineStyle shouldNotBe "none"
            }
        }

        test("nothing runs off the side of a narrow phone, typed or landed") {
            val frame = app(width = 320)
            frame.contentOverflow() shouldBe 0

            frame.type("e")
            frame.contentOverflow() shouldBe 0

            frame.type("bedtime")
            frame.choose("Bedtime")
            awaitThat("Bedtime to light") { frame.litRow() == "bedtime" }
            frame.contentOverflow() shouldBe 0
        }
    })

private fun ViewportFrame.field(): HTMLInputElement = find(".set-search input") as HTMLInputElement

private suspend fun ViewportFrame.type(words: String) {
    val field = field()
    field.focus()
    field.value = words
    field.dispatchEvent(Event("input", js("({ bubbles: true })")))
    awaitFrame()
    awaitFrame()
}

private fun ViewportFrame.hits(): List<String> = findAll(".set-hits .set-link-t").map { it.textContent.orEmpty() }

private fun ViewportFrame.sections(): List<String> = findAll(".set-section-h").map { it.textContent.orEmpty() }

private suspend fun ViewportFrame.choose(title: String) {
    findAll(".set-hits button").first { it.querySelector(".set-link-t")?.textContent == title }.click()
    awaitFrame()
}

private fun ViewportFrame.focused(): HTMLElement? = host.ownerDocument!!.activeElement as? HTMLElement

private fun HTMLElement.press(
    key: String,
    composing: Boolean = false,
): KeyboardEvent {
    val event = KeyboardEvent("keydown", KeyboardEventInit(key = key, isComposing = composing, bubbles = true, cancelable = true))
    dispatchEvent(event)
    return event
}
