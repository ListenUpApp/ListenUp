package com.calypsan.listenup.web.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.bookedit.BookEditForm
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiEvent
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiEvent
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.editingBook
import com.calypsan.listenup.web.features.bookedit.BookEditPage
import com.calypsan.listenup.web.features.contributoredit.ContributorEditPage
import com.calypsan.listenup.web.features.contributoredit.editingContributor
import com.calypsan.listenup.web.pressRealKey
import com.calypsan.listenup.web.pressRealKeys
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

/** 4 March 2021, UTC midnight. */
private const val FOURTH_OF_MARCH_2021 = 1_614_816_000_000L

/**
 * Typing over a date with the browser's real keyboard, on a form that holds what each key reports. A year passes
 * through 0001, 0019 and 0198 on its way to 1987, and clearing one part leaves the field with no date at all.
 */
class DateFieldTypingTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest {
            (document.activeElement as? HTMLElement)?.blur()
            mounts.disposeAll()
        }

        fun bookPage(): HTMLElement {
            var form by mutableStateOf(BookEditForm(bookId = "b1", title = "Elantris", addedAt = FOURTH_OF_MARCH_2021))
            return mounts.mount {
                BookEditPage(
                    state = editingBook(form),
                    onEvent = { if (it is BookEditUiEvent.AddedAtChanged) form = form.copy(addedAt = it.epochMillis) },
                    onOpenLibrary = {},
                    onOpenBook = {},
                )
            }
        }

        fun contributorDates(): HTMLElement {
            var born by mutableStateOf("1947-09-21")
            return mounts.mount {
                ContributorEditPage(
                    state = editingContributor(birthDate = born),
                    mergeCandidates = [],
                    onEvent = { if (it is ContributorEditUiEvent.BirthDateChanged) born = it.date },
                    onMergeQuery = {},
                )
            }
        }

        fun HTMLElement.date(id: String) = querySelector("#$id") as HTMLInputElement

        /** Types [keys] into [part] of a date, wherever the runner's locale draws that part. */
        suspend fun HTMLInputElement.typeIn(
            part: DatePart,
            vararg keys: String,
        ) {
            val before = datePartsAsDrawn().indexOf(part)
            focus()
            repeat(before) { pressRealKey("ArrowRight") }
            pressRealKeys(*keys)
        }

        suspend fun HTMLInputElement.leave() {
            blur()
            awaitFrame()
        }

        test("a year typed over Date Added is the year that was typed") {
            val field = bookPage().date("edit-added-at")

            field.typeIn(DatePart.Year, "1", "9", "8", "7")
            field.leave()

            field.value shouldBe "1987-03-04"
        }

        test("clearing one part of a birth date and typing it again keeps the rest") {
            val field = contributorDates().date("ced-birth")

            field.typeIn(DatePart.Month, "Backspace", "0", "8")
            field.leave()

            field.value shouldBe "1947-08-21"
        }

        test("a birth date left half typed goes back to the date the form holds") {
            val field = contributorDates().date("ced-birth")

            field.typeIn(DatePart.Month, "Backspace")
            field.leave()

            field.value shouldBe "1947-09-21"
        }

        test("a birth date cleared part by part is cleared") {
            val field = contributorDates().date("ced-birth")

            field.focus()
            pressRealKeys("Backspace", "ArrowRight", "Backspace", "ArrowRight", "Backspace")
            field.leave()

            field.value shouldBe ""
        }
    })

private enum class DatePart { Year, Month, Day }

/** The parts of a date input in the order this browser draws them, found by turning each one up by one. */
private suspend fun datePartsAsDrawn(): List<DatePart> {
    val probe = document.createElement("input") as HTMLInputElement
    probe.type = "date"
    document.body!!.appendChild(probe)
    try {
        return DatePart.entries.indices.map { position ->
            probe.value = "2001-01-01"
            probe.blur()
            probe.focus()
            repeat(position) { pressRealKey("ArrowRight") }
            pressRealKey("ArrowUp")
            val turned = probe.value.split("-").indexOfFirst { it.last() == '2' }
            DatePart.entries[turned]
        }
    } finally {
        probe.remove()
    }
}
