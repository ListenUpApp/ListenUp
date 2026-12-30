package com.calypsan.listenup.client.features.shell.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.SyncState
import com.calypsan.listenup.client.presentation.sync.PendingOperationUi
import com.calypsan.listenup.client.presentation.sync.SyncIndicatorUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

private const val SYNC_ERROR = "Sync error"

/** The header's sync glyph is the only way to the edits that didn't reach the server, so it stands while there are any. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SyncIndicatorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var clicks = 0

    @Test
    fun `an edit that was given up shows the error glyph, although nothing is syncing`() {
        val failed = PendingOperationUi(id = "op", description = "Updating book", isFailed = true, error = null)
        render(SyncIndicatorUiState(failedOperations = [failed], hasErrors = true))

        composeRule.onNodeWithContentDescription(SYNC_ERROR).performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `with nothing wrong there is no glyph`() {
        render(SyncIndicatorUiState())

        composeRule.onNodeWithContentDescription(SYNC_ERROR).assertDoesNotExist()
    }

    private fun render(state: SyncIndicatorUiState) {
        composeRule.setContent {
            MaterialTheme {
                SyncIndicator(syncState = SyncState.Idle, onClick = { clicks++ }, syncIndicatorUiState = state)
            }
        }
    }
}
