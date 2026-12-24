package com.calypsan.listenup.client.features.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.DayBucket
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.features.home.components.HOME_STATS_CHART_TAG
import com.calypsan.listenup.client.features.home.components.HOME_STATS_DAY_TAG
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.assertNotClipped
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import io.kotest.matchers.shouldBe
import androidx.compose.ui.text.style.TextDirection
import com.calypsan.listenup.client.design.text.RightToLeft
import com.calypsan.listenup.client.design.text.textDirection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Spec §2.6 on Android: one streak rule, a chart with words, the leaderboard one tap away. */
@RunWith(RobolectricTestRunner::class)
class HomeStatsCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** The footer's link, not the genre of the same name. */
    private val historyLink = hasText("History") and hasClickAction()

    private fun week(
        current: Int,
        best: Int,
    ) = HomeStatsUiState.Data(
        totalSecondsThisWeek = 29_520L,
        currentStreakDays = current,
        longestStreakDays = best,
        dailyBuckets = wednesdayWeek(4_800L, 5_520L, 0L, 1_500L, 6_000L, 7_500L, 4_200L),
        topGenres = [GenreShare("Fantasy", 6_000L), GenreShare("History", 4_000L)],
    )

    private fun show(
        stats: HomeStatsUiState,
        onOpenLeaderboard: () -> Unit = {},
        onOpenHistory: (date: String?) -> Unit = {},
        onRetry: () -> Unit = {},
        fontScale: Float = 1f,
    ) = composeRule.setContent {
        AtFontScale(fontScale) {
            MaterialTheme {
                HomeStatsCard(
                    stats = stats,
                    isWide = false,
                    onOpenLeaderboard = onOpenLeaderboard,
                    onOpenHistory = onOpenHistory,
                    onRetry = onRetry,
                )
            }
        }
    }

    @Test
    fun `a live streak is a chip, and the best is in the footer`() {
        show(week(current = 5, best = 12))
        composeRule.onNodeWithText("Your last 7 days").assertIsDisplayed()
        composeRule.onNodeWithText("5-day streak").assertIsDisplayed()
        composeRule.onNodeWithText("Best streak 12 days").assertIsDisplayed()
    }

    @Test
    fun `in a right-to-left layout the streak reads 1-day streak, not day streak-1`() {
        composeRule.setContent {
            RightToLeft {
                HomeStatsCard(
                    stats = week(current = 1, best = 1),
                    isWide = false,
                    onOpenLeaderboard = {},
                    onOpenHistory = {},
                    onRetry = {},
                )
            }
        }
        composeRule.onNodeWithText("1-day streak").textDirection() shouldBe TextDirection.ContentOrLtr
    }

    @Test
    fun `a lapsed streak shows only the best, never a 0-day streak`() {
        show(week(current = 0, best = 12))
        composeRule.onAllNodesWithText("0-day streak").assertCountEquals(0)
        composeRule.onAllNodesWithText("-day streak", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("Best streak 12 days").assertIsDisplayed()
    }

    @Test
    fun `no streak at all says nothing about streaks`() {
        show(week(current = 0, best = 0))
        composeRule.onAllNodesWithText("streak", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a one-day best reads in the singular`() {
        show(week(current = 1, best = 1))
        composeRule.onNodeWithText("1-day streak").assertIsDisplayed()
        composeRule.onNodeWithText("Best streak 1 day").assertIsDisplayed()
    }

    @Test
    fun `the chart reads every day, oldest first, ending with today`() {
        show(week(current = 5, best = 12))
        composeRule.onAllNodesWithTag(HOME_STATS_DAY_TAG).fetchSemanticsNodes().map {
            it.config[SemanticsProperties.ContentDescription].single()
        } shouldBe
            [
                "Thursday, 1 hour 10 minutes. Open this day",
                "Friday, 2 hours 5 minutes. Open this day",
                "Saturday, 1 hour 40 minutes. Open this day",
                "Sunday, 25 minutes. Open this day",
                "Monday, nothing",
                "Tuesday, 1 hour 32 minutes. Open this day",
                "Today, 1 hour 20 minutes. Open this day",
            ]
    }

    @Test
    fun `a day's column opens the history at that day, above a short bar too`() {
        val opened = mutableListOf<String?>()
        show(week(current = 5, best = 12), onOpenHistory = { opened += it })
        composeRule
            .onNodeWithContentDescription("Sunday", substring = true)
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click(topCenter + Offset(0f, 2f)) }
        opened shouldBe ["2026-12-13"]
    }

    @Test
    fun `a day with nothing in it is no button`() {
        show(week(current = 5, best = 12))
        composeRule.onNodeWithContentDescription("Monday, nothing").assertHasNoClickAction()
    }

    @Test
    fun `History opens the newest day, beside Leaderboard`() {
        val opened = mutableListOf<String?>()
        show(week(current = 5, best = 12), onOpenHistory = { opened += it })
        composeRule.onNode(historyLink).performClick()
        opened shouldBe [null]
        composeRule.onNodeWithText("Leaderboard").assertIsDisplayed()
    }

    /** Tall enough for the whole card, which Home scrolls. */
    @Config(qualifiers = "w358dp-h1240dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `at 200 percent text the footer's links move under the streak, whole`() {
        show(week(current = 5, best = 12), fontScale = 2f)
        val streak = composeRule.onNodeWithText("Best streak 12 days").getUnclippedBoundsInRoot()
        composeRule.onNode(historyLink).getUnclippedBoundsInRoot().top shouldBeGreaterThanOrEqualTo streak.bottom
        composeRule.onNodeWithText("Leaderboard", useUnmergedTree = true).assertNotClipped()
    }

    /** The card is as wide as here on a 390 dp phone, inside the page's margins. */
    @Config(qualifiers = "w358dp-h844dp")
    @Test
    fun `on an ordinary phone the footer's links stand beside the streak`() {
        show(week(current = 5, best = 12))
        val streak = composeRule.onNodeWithText("Best streak 12 days").getUnclippedBoundsInRoot()
        composeRule.onNode(historyLink).getUnclippedBoundsInRoot().top shouldBeLessThan streak.bottom
        composeRule.onNodeWithText("Leaderboard").getUnclippedBoundsInRoot().top shouldBeLessThan streak.bottom
    }

    @Test
    fun `a week under an hour totals in minutes alone, never 0h`() {
        show(week(current = 1, best = 1).copy(dailyBuckets = wednesdayWeek(2_400L, 0L, 0L, 0L, 0L, 0L, 0L)))
        composeRule.onNodeWithText("40m").assertIsDisplayed()
        composeRule.onAllNodesWithText("0h", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a week of an hour or more totals in hours and minutes`() {
        show(week(current = 5, best = 12))
        composeRule.onNodeWithText("8h 12m").assertIsDisplayed()
    }

    @Test
    fun `Leaderboard leaves for Discover`() {
        var opened = false
        show(week(current = 5, best = 12), onOpenLeaderboard = { opened = true })
        composeRule.onNodeWithText("Leaderboard").performClick()
        opened shouldBe true
    }

    @Test
    fun `a new listener sees a one-line invitation, never a zero chart`() {
        show(HomeStatsUiState.Empty)
        composeRule.onNodeWithText("Your last 7 days").assertIsDisplayed()
        composeRule
            .onNodeWithText("Your listening time, streak and favourite genres fill in here after your first book.")
            .assertIsDisplayed()
        composeRule.onAllNodesWithTag(HOME_STATS_CHART_TAG).assertCountEquals(0)
    }

    @Test
    fun `an error offers a Try again button that refreshes the stats`() {
        var retried = false
        show(HomeStatsUiState.Error(isRetryable = true), onRetry = { retried = true })
        composeRule.onNodeWithText("Couldn't load your stats.").assertIsDisplayed()
        composeRule.onNode(hasText("Try again") and hasClickAction()).performClick()
        retried shouldBe true
    }

    @Test
    fun `loading is a skeleton the size of the data card`() {
        show(HomeStatsUiState.Loading)
        composeRule.onNodeWithTag(HOME_STATS_SKELETON_TAG).assertIsDisplayed()
    }
}

/** Day buckets from [seconds], today first; today is a Wednesday (ISO 3) and each earlier bucket steps back a weekday. */
private fun wednesdayWeek(vararg seconds: Long): List<DayBucket> =
    seconds.mapIndexed { i, s -> DayBucket(i, s, date = "2026-12-${16 - i}") }
