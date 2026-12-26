package com.calypsan.listenup.client.features.admin.inbox

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.calypsan.listenup.api.dto.scan.ScanIssue
import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.EventStreamRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.client.presentation.admin.AdminInboxViewModel
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The inbox's ViewModel outlives a trip to a book, so the screen itself has to ask for the scan issues again. */
@RunWith(RobolectricTestRunner::class)
class AdminInboxReturnTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var issues = [issue]
    private val inbox: InboxRepository =
        mock {
            every { observeHeldBookIds() } returns flowOf(emptySet())
            everySuspend { listScanIssues() } calls { AppResult.Success(issues) }
        }

    @Test
    fun `an issue that cleared while the admin was away is gone when they return`() {
        val screen =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        composeRule.runOnUiThread { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
        val viewModel = inboxViewModel()
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                MaterialTheme {
                    AdminInboxScreen(
                        viewModel = viewModel,
                        onBackClick = {},
                        onBookClick = {},
                        onEditClick = {},
                        onMatchClick = {},
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 10_000) { isIssueShown() }

        composeRule.runOnUiThread {
            screen.lifecycle.currentState = Lifecycle.State.CREATED
            issues = []
            screen.lifecycle.currentState = Lifecycle.State.RESUMED
        }

        composeRule.waitUntil(timeoutMillis = 10_000) { !isIssueShown() }
    }

    private fun isIssueShown(): Boolean =
        composeRule.onAllNodesWithText(issue.rootRelPath, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Built by reflection: the constructor and one of its parameter types, the book DAO, are internal to `:app:sharedLogic`. */
    private fun inboxViewModel(): AdminInboxViewModel {
        val constructor = AdminInboxViewModel::class.java.constructors.single()
        val events: EventStreamRepository = mock { every { adminEvents } returns MutableSharedFlow() }
        val known = [inbox, mock<LibraryRepository>(), events, mock<ImageStorage>(), ErrorBus()]
        val arguments =
            constructor.parameterTypes.map { type ->
                known.firstOrNull { type.isInstance(it) } ?: unusedInstanceOf(type)
            }
        return constructor.newInstance(*arguments.toTypedArray()) as AdminInboxViewModel
    }

    private fun unusedInstanceOf(type: Class<*>): Any =
        Proxy.newProxyInstance(type.classLoader, [type].toTypedArray()) { _, method, _ -> error("unexpected call: $method") }

    private companion object {
        val issue =
            ScanIssue(
                id = "i1",
                rootRelPath = "Mary Shelley/Frankenstein",
                reason = ScanIssueReason.NO_RECOGNIZED_AUDIO,
                detail = null,
                firstSeenAt = 1L,
                lastSeenAt = 2L,
            )
    }
}
