package com.calypsan.listenup.client.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Represents a pending shortcut action that needs to be processed.
 *
 * Sealed hierarchy ensures all action types are handled exhaustively.
 */
sealed interface ShortcutAction {
    /**
     * Resume listening to the most recent book.
     */
    data object Resume : ShortcutAction

    /**
     * Play a specific book.
     *
     * @property bookId The ID of the book to play
     */
    data class PlayBook(
        val bookId: String,
    ) : ShortcutAction

    /**
     * Open library search.
     *
     * @property words What to search for at once, or nothing to begin with an empty field
     */
    data class Search(
        val words: String = "",
    ) : ShortcutAction

    /**
     * Show or set sleep timer.
     *
     * @property timerMinutes Optional preset duration in minutes
     */
    data class SleepTimer(
        val timerMinutes: Int? = null,
    ) : ShortcutAction

    /**
     * Navigate to a specific book's detail screen (from deep link).
     *
     * @property bookId The ID of the book to view
     */
    data class NavigateToBook(
        val bookId: String,
    ) : ShortcutAction

    /**
     * Navigate to a specific ABS import detail screen (from notification deep link).
     *
     * @property importId The ID of the import to view
     */
    data class NavigateToAbsImport(
        val importId: String,
    ) : ShortcutAction

    /**
     * Open the admin pending-approvals list (from a registration-request notification, #1068).
     *
     * Carries [userId] for logging and for a future jump straight to that person; the screen it
     * opens is the pending LIST, because that is where approve/deny actually lives — an admin who
     * taps must land somewhere they can decide, not somewhere they can only read.
     */
    data class NavigateToPendingApprovals(
        val userId: String,
    ) : ShortcutAction

    /**
     * Open a user's profile screen.
     *
     * @property userId The ID of the user whose profile to view
     */
    data class NavigateToUserProfile(
        val userId: String,
    ) : ShortcutAction

    /** Opens the listener's Hardcover settings (from a broken connection's notification). */
    data object NavigateToHardcoverSettings : ShortcutAction

    /** Opens the admin's Hardcover API token setting (from a server-wide Hardcover notification). */
    data object NavigateToAdminHardcoverToken : ShortcutAction

    /** Open the full player on [bookId] without starting it, or its page when the player holds something else. */
    data class OpenPlayer(
        val bookId: String,
    ) : ShortcutAction

    /** Open the library. */
    data object OpenLibrary : ShortcutAction
}

/**
 * Manages pending shortcut action state for the application.
 *
 * When the app is opened via an app shortcut, the parsed action is stored
 * here and consumed by the navigation layer.
 *
 * Flow:
 * 1. User taps shortcut from launcher
 * 2. Android launches MainActivity with action intent
 * 3. MainActivity parses intent and calls setPendingAction()
 * 4. Navigation layer observes pendingAction and executes it
 * 5. After execution, consumeAction() clears the pending state
 *
 * This pattern ensures shortcuts work whether the app is:
 * - Not running (cold start)
 * - Already running (warm start via onNewIntent)
 * - In background (brought to foreground)
 *
 * Thread-safe via StateFlow - can be observed from any coroutine context.
 */
class ShortcutActionManager {
    /**
     * Observable flow of pending shortcut action.
     * Null when no action is pending.
     */
    val pendingAction: StateFlow<ShortcutAction?>
        field = MutableStateFlow<ShortcutAction?>(null)

    /**
     * Sets a pending action to be processed by navigation.
     *
     * Called when the app receives a shortcut intent.
     * Navigation layer will observe this and execute the action.
     *
     * @param action The shortcut action to execute
     */
    fun setPendingAction(action: ShortcutAction) {
        pendingAction.value = action
    }

    /**
     * Hands [action] over only when the library is on the screen to act on it now, and says whether it was. One that
     * waited would surprise whoever opens the app next, who may be somebody else.
     */
    fun offerToScreen(action: ShortcutAction): Boolean {
        if (pendingAction.subscriptionCount.value == 0) return false
        pendingAction.value = action
        return true
    }

    /**
     * Clears the pending action after it has been processed.
     *
     * Called once navigation has acted on the action, so the same parked action is not
     * dispatched again.
     */
    fun consumeAction() {
        pendingAction.value = null
    }

    /**
     * Checks if there's a pending action without consuming it.
     */
    fun hasPendingAction(): Boolean = pendingAction.value != null
}
