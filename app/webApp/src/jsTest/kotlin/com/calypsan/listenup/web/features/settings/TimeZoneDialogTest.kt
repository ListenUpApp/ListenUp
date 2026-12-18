package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import org.w3c.dom.HTMLDialogElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event
import org.w3c.dom.EventInit
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

private val KOLKATA = TimeZoneEntry("Asia/Kolkata", "Kolkata", "Asia", "GMT+5:30")
private val LONDON = TimeZoneEntry("Europe/London", "London", "Europe", "GMT+0")
private val TOKYO = TimeZoneEntry("Asia/Tokyo", "Tokyo", "Asia", "GMT+9")
private val TORONTO = TimeZoneEntry("America/Toronto", "Toronto", "America", "GMT−5")

/** In the catalog's order: alphabetical by city. */
private val ENTRIES = [KOLKATA, LONDON, TOKYO, TORONTO]

private fun searchInput(): HTMLInputElement = document.querySelector("dialog input") as HTMLInputElement

private fun options(): List<HTMLElement> = document.querySelectorAll("dialog [role=option]").asList().map { it as HTMLElement }

private fun dialogText(): String = document.querySelector("dialog")?.textContent.orEmpty()

private suspend fun type(text: String) {
    val input = searchInput()
    input.value = text
    input.dispatchEvent(Event("input", EventInit(bubbles = true)))
    awaitFrame()
}

private suspend fun press(key: String) {
    searchInput().dispatchEvent(KeyboardEvent("keydown", KeyboardEventInit(key = key, bubbles = true, cancelable = true)))
    awaitFrame()
}

/**
 * The zone dialog behind Settings → Listening stats → Time zone: a search field that keeps focus, and a listbox it
 * drives from the keyboard — arrows move, Enter picks, Escape leaves without picking.
 */
class TimeZoneDialogTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        val picked = mutableListOf<String>()
        var dismissed = 0
        beforeTest {
            picked.clear()
            dismissed = 0
        }

        suspend fun open(currentId: String? = LONDON.id) {
            mounts.mount {
                TimeZoneDialog(
                    entries = ENTRIES,
                    currentId = currentId,
                    deviceZone = LONDON,
                    onPick = { picked += it },
                    onDismiss = { dismissed++ },
                )
            }
            awaitFrame()
        }

        test("the search field is focused on open and says what it searches") {
            open()

            document.activeElement shouldBe searchInput()
            searchInput().placeholder shouldBe "Search city, region or GMT offset"
            searchInput().getAttribute("autocomplete") shouldBe "off"
            document.querySelector("dialog .dlg-t")?.textContent shouldBe "Time zone"
        }

        test("before a search: this browser's zone under Current location, then every zone, the chosen one checked") {
            open()

            dialogText() shouldContain "Current location"
            dialogText() shouldContain "All time zones"
            options().map { it.querySelector(".tz-city")?.textContent } shouldBe
                ["London", "Kolkata", "London", "Tokyo", "Toronto"]
            options().map { it.classList.contains("is-current") } shouldBe [true, false, true, false, false]
            options().first().textContent.orEmpty() shouldContain "Europe"
            options().first().textContent.orEmpty() shouldContain "GMT+0"
        }

        test("typing narrows the list to the matches, counted, with the first one highlighted") {
            open()

            type("tok")

            dialogText() shouldContain "1 match"
            options().map { it.querySelector(".tz-city")?.textContent } shouldBe ["Tokyo"]
            options().single().getAttribute("aria-selected") shouldBe "true"
            searchInput().getAttribute("aria-activedescendant") shouldBe options().single().id
        }

        test("more than one match is counted in the plural, and a search hides Current location") {
            open()

            type("to")

            dialogText() shouldContain "2 matches"
            options().map { it.querySelector(".tz-city")?.textContent } shouldBe ["Tokyo", "Toronto"]
            dialogText() shouldNotContain "Current location"
        }

        test("ArrowDown then Enter picks the highlighted zone") {
            open()

            type("tok")
            press("ArrowDown")
            press("Enter")

            picked shouldBe ["Asia/Tokyo"]
        }

        test("the arrows move through the list in the order it reads, and stop at its ends") {
            open()

            searchInput().getAttribute("aria-activedescendant").shouldBeNull()
            // Current location's London, then Kolkata; back up past the top stays on London.
            press("ArrowDown")
            press("ArrowDown")
            press("ArrowUp")
            press("ArrowUp")
            press("Enter")
            // Down past the bottom stays on Toronto.
            repeat(ENTRIES.size + 3) { press("ArrowDown") }
            press("Enter")

            picked shouldBe ["Europe/London", "America/Toronto"]
        }

        test("Enter with nothing highlighted picks nothing") {
            open()

            press("Enter")

            picked shouldBe emptyList()
        }

        test("clicking a zone picks it") {
            open()

            options().first { it.textContent.orEmpty().contains("Toronto") }.click()

            picked shouldBe ["America/Toronto"]
        }

        test("Escape closes without picking") {
            open()

            document
                .querySelector("dialog")
                .shouldNotBeNull()
                .dispatchEvent(Event("cancel", EventInit(cancelable = true)))
            awaitFrame()

            dismissed shouldBe 1
            picked shouldBe emptyList()
            (document.querySelector("dialog") as HTMLDialogElement).open shouldBe true
        }

        test("Cancel closes without picking") {
            open()

            document
                .querySelectorAll("dialog button")
                .asList()
                .map { it as HTMLElement }
                .first { it.textContent == "Cancel" }
                .click()

            dismissed shouldBe 1
            picked shouldBe emptyList()
        }

        test("a search that matches nothing says so, and offers nothing to pick") {
            open()

            type("Narnia")

            dialogText() shouldContain "No time zones match “Narnia”"
            options().size shouldBe 0
            press("Enter")
            picked shouldBe emptyList()
        }
    })
