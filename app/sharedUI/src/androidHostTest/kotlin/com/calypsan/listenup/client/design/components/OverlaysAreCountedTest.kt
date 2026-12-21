package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A dialog or sheet the app-wide snackbar doesn't know about hides its messages, so each one counts itself. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class OverlaysAreCountedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val overlays = OpenOverlays()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalOpenOverlays provides overlays, content = content)
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `the date picker counts until it closes`() {
        show { ListenUpDatePicker(value = "2026-01-02", onValueChange = {}, label = "Born") }
        overlays.isAnyOpen shouldBe false

        composeRule.onNodeWithText("Born").performClick()
        composeRule.waitForIdle()
        overlays.isAnyOpen shouldBe true

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        overlays.isAnyOpen shouldBe false
    }

    /**
     * Only the wrappers in this package may open a window of their own: a raw Material or Compose dialog anywhere else
     * is one that forgot to count itself.
     */
    @Test
    fun `no screen opens a raw dialog or sheet, and every wrapper counts itself`() {
        val sources =
            ["src/commonMain/kotlin", "src/androidMain/kotlin"]
                .flatMap { root -> File(root).walkTopDown().filter { it.extension == "kt" } }
        sources.shouldNotBeEmpty()
        val opening = sources.filter { file -> file.readLines().any(RAW_WINDOW::matches) }

        opening.filterNot { it.parentFile.path.endsWith("client/design/components") }.map { it.path }.shouldBeEmpty()
        opening.filterNot { "CountAsOpenOverlay()" in it.readText() }.map { it.path }.shouldBeEmpty()
    }

    private companion object {
        val RAW_WINDOW =
            Regex(
                "import (androidx\\.compose\\.material3\\.(AlertDialog|BasicAlertDialog|DatePickerDialog|TimePickerDialog|" +
                    "ModalBottomSheet)|androidx\\.compose\\.ui\\.window\\.Dialog)",
            )
    }
}
