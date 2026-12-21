package com.calypsan.listenup.client.features.shell.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.LibraryError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.components.CountAsOpenOverlay
import com.calypsan.listenup.client.design.components.OverlayErrors
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Errors that wait for a sheet to close come one after another once it does, so only a few wait, each said once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class WaitingErrorsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private val snackbars = SnackbarHostState()
    private var isSheetOpen by mutableStateOf(true)

    /** Where a second sheet, one that says errors itself, says them; null while it is closed. */
    private var sayingSheet by mutableStateOf<OverlayErrors?>(null)

    private fun show() {
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                Box {
                    if (isSheetOpen) CountAsOpenOverlay()
                    sayingSheet?.let { CountAsOpenOverlay(it) }
                    AppMessages(snackbars, onReconnect = {}, errorBus = errors)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun report(vararg reported: AppError) =
        reported.forEach { error ->
            composeRule.runOnIdle { errors.emit(error) }
            // Its words are read off the main thread.
            repeat(5) {
                Thread.sleep(10)
                composeRule.waitForIdle()
            }
        }

    /** Every message shown until none has been for a while, in order. */
    private fun messagesShown(): List<String> {
        val shown = mutableListOf<SnackbarData>()
        repeat(240) {
            val current = snackbars.currentSnackbarData
            if (current != null && shown.lastOrNull() !== current) shown += current
            composeRule.mainClock.advanceTimeBy(250)
            composeRule.waitForIdle()
        }
        snackbars.currentSnackbarData shouldBe null
        return shown.map { it.visuals.message }
    }

    @Test
    fun `the same error reported again while it waits is said once`() {
        show()
        report(offline("1"), ShelfError.NotFound(), offline("2"))

        composeRule.runOnIdle { isSheetOpen = false }

        messagesShown() shouldBe [OFFLINE, "Shelf not found."]
    }

    @Test
    fun `the same error reported again while it shows is said once`() {
        isSheetOpen = false
        show()
        report(offline("1"))
        composeRule.waitUntil(5_000) { snackbars.currentSnackbarData != null }

        report(offline("2"))

        messagesShown() shouldBe [OFFLINE]
    }

    @Test
    fun `at most four wait, the first in line and the newest`() {
        show()
        report(
            offline("1"),
            ShelfError.NotFound(),
            LibraryError.NotFound(),
            TransportError.Timeout(),
            ShelfError.InvalidName(),
            ShelfError.Forbidden(),
        )

        composeRule.runOnIdle { isSheetOpen = false }

        val shown = messagesShown()
        shown.size shouldBe 4
        shown.first() shouldBe OFFLINE
        shown.drop(1) shouldNotContain "Shelf not found."
        shown.drop(1) shouldNotContain "Library not found."
    }

    @Test
    fun `an error said once may be said again when it happens again`() {
        isSheetOpen = false
        show()
        report(offline("1"))
        composeRule.waitUntil(5_000) { snackbars.currentSnackbarData != null }
        messagesShown() shouldBe [OFFLINE]

        report(offline("2"))

        messagesShown() shouldBe [OFFLINE]
    }

    @Test
    fun `errors from before a sheet opened aren't its to say, and wait for it to close`() {
        show()
        report(offline("1"), ShelfError.NotFound())
        val sheet = OverlayErrors()
        composeRule.runOnIdle { sayingSheet = sheet }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        sheet.message shouldBe null

        report(LibraryError.NotFound())
        sheet.message shouldBe "Library not found."
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.runOnIdle {
            isSheetOpen = false
            sayingSheet = null
        }

        messagesShown() shouldBe [OFFLINE, "Shelf not found."]
    }

    @Test
    fun `an error a sheet took as it was closing is said by the app instead`() {
        isSheetOpen = false
        val sheet = OverlayErrors()
        sayingSheet = sheet
        show()
        report(offline("1"))
        sheet.message shouldBe OFFLINE

        composeRule.runOnIdle { sayingSheet = null }

        messagesShown() shouldBe [OFFLINE]
    }

    @Test
    fun `an error a sheet had up long enough to read isn't said again`() {
        isSheetOpen = false
        sayingSheet = OverlayErrors()
        show()
        report(offline("1"))
        composeRule.mainClock.advanceTimeBy(2_000)

        composeRule.runOnIdle { sayingSheet = null }

        messagesShown() shouldBe []
    }

    /** Two reports of one failure differ in the details only a log shows. */
    private fun offline(id: String) = TransportError.NetworkUnavailable(correlationId = id, debugInfo = "attempt $id")

    private companion object {
        const val OFFLINE = "Can't reach the server. Check your connection."
    }
}
