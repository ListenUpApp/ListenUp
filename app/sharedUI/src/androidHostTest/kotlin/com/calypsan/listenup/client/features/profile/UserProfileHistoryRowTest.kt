package com.calypsan.listenup.client.features.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.koinConfiguration
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A listener's own profile leads to their listening history. Nobody else's does. */
@RunWith(RobolectricTestRunner::class)
class UserProfileHistoryRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var opened = 0

    private val row = hasText("Listening history") and hasText("What you listened to, day by day") and hasClickAction()

    /** The composable KoinApplication registers its container globally; cleared on both sides. */
    @Before
    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private fun show(content: @Composable () -> Unit) =
        composeRule.setContent {
            KoinApplication(configuration = koinConfiguration { modules(noPhotosModule()) }) {
                MaterialTheme { content() }
            }
        }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `your own profile opens it on a phone`() {
        show { Phone(profileOf(isOwn = true)) }
        composeRule.onNode(row).assertTouchTargetAtLeast().performClick()
        opened shouldBe 1
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `your own profile opens it on a tablet`() {
        show { Tablet(profileOf(isOwn = true)) }
        composeRule.onNode(row).assertTouchTargetAtLeast().performClick()
        opened shouldBe 1
    }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `someone else's profile has no such row on a phone`() {
        show { Phone(profileOf(isOwn = false)) }
        composeRule.onAllNodes(row).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `someone else's profile has no such row on a tablet`() {
        show { Tablet(profileOf(isOwn = false)) }
        composeRule.onAllNodes(row).assertCountEquals(0)
    }

    @Composable
    private fun Phone(state: UserProfileUiState.Ready) =
        ProfileContent(
            state = state,
            onBack = {},
            onEditClick = {},
            onBookClick = {},
            onShelfClick = {},
            onCreateShelfClick = {},
            onHistoryClick = { opened++ },
        )

    @Composable
    private fun Tablet(state: UserProfileUiState.Ready) =
        WideProfileContent(
            state = state,
            onBack = {},
            onEditClick = {},
            onBookClick = {},
            onShelfClick = {},
            onCreateShelfClick = {},
            onHistoryClick = { opened++ },
        )
}

/** A profile with nothing on it but its numbers. */
internal fun profileOf(isOwn: Boolean) =
    UserProfileUiState.Ready(
        userId = "u1",
        isOwnProfile = isOwn,
        displayName = "Robin Hale",
        avatarColor = "#D7380F",
        tagline = "Mostly space operas, after dark",
        totalListenTimeMs = 128 * 3_600_000L,
        booksFinished = 14,
        currentStreak = 2,
        longestStreak = 12,
        recentBooks = [],
        publicShelves = [],
    )

/** What a profile's avatar looks its photo up in, with none to find. */
internal fun noPhotosModule(): Module {
    val profiles = mock<UserProfileRepository> { every { observeProfile(any()) } returns flowOf(null) }
    return module {
        single { profiles }
        single { mock<ImageStorage>(MockMode.autofill) }
        single { mock<ImageRepository>(MockMode.autofill) }
    }
}
