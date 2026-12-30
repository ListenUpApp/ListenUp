package com.calypsan.listenup.client.features.home

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.domain.model.NextInSeries

/** How much width Home has: phones, medium windows (600–839dp) and tablets (≥ 840dp). */
internal enum class HomeWidth { Compact, Medium, Expanded }

/** Home's width class, from the window (sharedUI rule 11). */
@Composable
internal fun rememberHomeWidth(): HomeWidth {
    val sizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    return when {
        sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> HomeWidth.Expanded
        sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> HomeWidth.Medium
        else -> HomeWidth.Compact
    }
}

/** What Home can ask the shell to do. All navigation leaves as one of these. */
internal data class HomeActions(
    val onOpenBook: (String) -> Unit,
    /** Plays a book from where they were: partway through a part of it, that goes on. */
    val onPlay: (String) -> Unit,
    /** Plays a book as the whole book, though they were in a part of it. */
    val onPlayWholeBook: (String) -> Unit,
    val onOpenLibrary: () -> Unit,
    val onOpenLeaderboard: () -> Unit,
    val onOpenShelf: (String) -> Unit,
    val onCreateShelf: () -> Unit,
    /** Plays a part of a book, by its entry in a reading order. */
    val onPlayPart: (entryId: String) -> Unit = {},
    /** Opens the listening history, at a day (ISO-8601) or, given none, at the newest. */
    val onOpenHistory: (date: String?) -> Unit = {},
    /** Opens Library filtered to In progress (the "In Library" button on Continue listening). */
    val onOpenInProgress: () -> Unit = {},
    /** Opens Discover (the quiet slots' second button). */
    val onOpenDiscover: () -> Unit = {},
    /** Dismisses the finished card for a book on every device. */
    val onDismissFinished: (String) -> Unit = {},
    /** Rates a finished book on the 2..10 half-star scale. */
    val onRateFinished: (String, Int) -> Unit = { _, _ -> },
    /** Opens a book with its readers in view (the finishers line). */
    val onOpenReaders: (String) -> Unit = {},
    /** Tries Home again: the page error and the Continue Listening line. */
    val onRetry: () -> Unit = {},
    /** Local network access may have just been granted: check again and reconnect. */
    val onLocalNetworkGranted: () -> Unit = {},
    /** Opens the My shelves list; null where the host has no list, so See all is not offered. */
    val onSeeAllShelves: (() -> Unit)? = null,
) {
    /** Plays what comes next: the story when it is one, else the whole book, and no part of it they were in. */
    fun play(next: NextInSeries) {
        val part = next.part
        if (part == null) onPlayWholeBook(next.bookId) else onPlayPart(part.entryId)
    }

    companion object {
        /** For previews and tests that press nothing. */
        val None =
            HomeActions(
                onOpenBook = {},
                onPlay = {},
                onPlayWholeBook = {},
                onOpenLibrary = {},
                onOpenLeaderboard = {},
                onOpenShelf = {},
                onCreateShelf = {},
            )
    }
}

/** Multi-select as Home's cards see it (unchanged behaviour). */
internal data class HomeSelection(
    val isActive: Boolean,
    val selectedIds: Set<String>,
    val onToggle: (String) -> Unit,
    val onEnter: (String) -> Unit,
) {
    companion object {
        /** Nothing selected and no way to select: previews and tests. */
        val None = HomeSelection(isActive = false, selectedIds = emptySet(), onToggle = {}, onEnter = {})
    }
}
