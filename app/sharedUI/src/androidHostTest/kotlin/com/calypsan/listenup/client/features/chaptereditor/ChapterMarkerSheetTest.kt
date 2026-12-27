package com.calypsan.listenup.client.features.chaptereditor

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sheet a marker is edited in: its name, where it starts, and the way to take it off. */
@RunWith(RobolectricTestRunner::class)
class ChapterMarkerSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chapters =
        [
            Chapter(id = "c1", title = "Credits", duration = 1_000L, startTime = 0L),
            Chapter(id = "c2", title = "Part II", duration = 1_000L, startTime = 1_000L, partTitle = "Part II"),
            Chapter(id = "c3", title = "Dawn", duration = 1_000L, startTime = 2_000L),
            Chapter(id = "c4", title = "Part III", duration = 1_000L, startTime = 3_000L, partTitle = "Part III"),
        ]

    private val calls = mutableListOf<String>()

    private fun render(
        chapterId: String = "c2",
        isNew: Boolean = false,
        name: String = "Part II",
        chapters: List<Chapter> = this.chapters,
        tier: ChapterMarkerTier = ChapterMarkerTier.Part,
        partOpenings: FeatureAvailability = FeatureAvailability.Available,
    ) {
        composeRule.setOptionContent {
            MaterialTheme {
                ChapterMarkerSheet(
                    edit = ChapterMarkerEdit(chapterId, tier, isNew),
                    initialName = name,
                    chapters = chapters,
                    partOpenings = partOpenings,
                    onSave = { title, startsAt, trackBelow -> calls += "save:$title:$startsAt:${trackBelow ?: "untouched"}" },
                    onRemove = { calls += "remove" },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `an existing marker shows its name, its start, and the way to remove it`() {
        render()

        composeRule.onNodeWithText("Edit part").assertIsDisplayed()
        composeRule.onNodeWithText("Part II").assertIsDisplayed()
        composeRule.onNodeWithText("Part II, 0:00:01").assertIsDisplayed()
        composeRule.onNodeWithText("Remove marker").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a new marker has nothing to remove and nowhere else to start`() {
        render(chapterId = "c3", isNew = true, name = "Part 3")

        composeRule.onNodeWithText("New part").assertIsDisplayed()
        composeRule.onNodeWithText("Remove marker").assertDoesNotExist()
        composeRule.onNodeWithText("Move").assertDoesNotExist()
    }

    @Test
    fun `Save carries the typed name and the unchanged start`() {
        render()

        composeRule.onNodeWithText("Part II").performTextReplacement("  The Middle ")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        calls shouldBe ["save:The Middle:c2:untouched"]
    }

    @Test
    fun `a blank name cannot be saved`() {
        render()

        composeRule.onNodeWithText("Part II").performTextReplacement("   ")

        composeRule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `Move lists only chapters that do not already open a part`() {
        render()

        composeRule.onNodeWithText("Move").performClick()

        composeRule.onNodeWithText("Choose a chapter").assertIsDisplayed()
        composeRule.onNodeWithText("Credits").assertIsDisplayed()
        composeRule.onNodeWithText("Dawn").assertIsDisplayed()
        composeRule.onNodeWithText("Part III").assertDoesNotExist()
    }

    @Test
    fun `choosing a chapter returns to the form, and Save carries the new start`() {
        render()

        composeRule.onNodeWithText("Move").performClick()
        composeRule.onNodeWithText("Dawn").performClick()

        composeRule.onNodeWithText("Chapter 2, Dawn · 0:00:02").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        calls shouldBe ["save:Part II:c3:untouched"]
    }

    @Test
    fun `Remove marker removes it`() {
        render()

        composeRule.onNodeWithText("Remove marker").performScrollTo().performClick()

        calls shouldBe ["remove"]
    }

    @Test
    fun `the track below is Automatic until someone decides, and says whether the names match`() {
        render()

        composeRule.onNodeWithText("Automatic").assertIsSelected()
        composeRule.onNodeWithText("Merges when the names match. They match here").assertIsDisplayed()

        composeRule.onAllNodesWithText("Part II").onFirst().performTextReplacement("The Middle")

        composeRule.onNodeWithText("Merges when the names match. They don’t match here").assertIsDisplayed()
    }

    @Test
    fun `Save carries what was chosen for the track below`() {
        render()

        composeRule.onNodeWithText("Keep as a chapter").performScrollTo().performClick()
        composeRule.onNodeWithText("Keep as a chapter").assertIsSelected()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        calls shouldBe ["save:Part II:c2:SEPARATE"]
    }

    @Test
    fun `Automatic is the way back from a choice by hand`() {
        render(chapters = chapters.map { if (it.id == "c2") it.copy(partOpening = PartOpening.SEPARATE) else it })

        composeRule.onNodeWithText("Keep as a chapter").assertIsSelected()
        composeRule.onNodeWithText("Automatic").performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()

        calls shouldBe ["save:Part II:c2:AUTOMATIC"]
    }

    @Test
    fun `a choice stays with its track - moving the marker starts at Automatic again`() {
        render(chapters = chapters.map { if (it.id == "c2") it.copy(partOpening = PartOpening.MERGED) else it })
        composeRule.onNodeWithText("Keep as a chapter").performScrollTo().performClick()

        composeRule.onNodeWithText("Move").performScrollTo().performClick()
        composeRule.onNodeWithText("Dawn").performClick()

        composeRule.onNodeWithText("Automatic").assertIsSelected()
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        calls shouldBe ["save:Part II:c3:untouched"]
    }

    @Test
    fun `a new part has no track below to decide on`() {
        render(chapterId = "c3", isNew = true, name = "Dawn")
        composeRule.onNodeWithText("Track below").assertDoesNotExist()
    }

    @Test
    fun `a book has no track below to decide on`() {
        render(tier = ChapterMarkerTier.Book)
        composeRule.onNodeWithText("Track below").assertDoesNotExist()
    }

    @Test
    fun `on an older server Automatic stays in force, the other two are gray, and the reason explains`() {
        render(partOpenings = FeatureAvailability.NeedsNewerServer(null, serverVersion = "0.9.21", isAdmin = true))

        composeRule.onNodeWithText("Automatic").assertIsSelected()
        composeRule.onNodeWithText("Merge into the header").assertIsNotEnabled()
        composeRule.onNodeWithText("Keep as a chapter").assertIsNotEnabled()

        composeRule.onNodeWithText("Needs a newer ListenUp server").performScrollTo().performClick()

        composeRule.onNodeWithText("Merging by hand needs a newer server").assertExists()
        composeRule
            .onNodeWithText("This server runs ListenUp 0.9.21. Merging by hand needs a newer version.")
            .assertExists()
        composeRule.onNodeWithText("Update ListenUp on the server to use merging by hand.").assertExists()
    }
}
