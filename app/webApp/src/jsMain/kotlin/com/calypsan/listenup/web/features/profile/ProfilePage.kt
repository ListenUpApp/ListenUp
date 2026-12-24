package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.ProfileRecentBook
import com.calypsan.listenup.client.domain.model.ProfileShelfSummary
import com.calypsan.listenup.web.features.listeninghistory.HistoryLinkRow
import com.calypsan.listenup.web.features.listeninghistory.HistoryWords
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.UserAvatar
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.time.Duration.Companion.milliseconds
import com.calypsan.listenup.web.design.SkeletonRegion

/**
 * A listener: who they are, what they have been listening to, and what they have put on a shelf.
 *
 * Pure in [state]; the store wiring lives one level up.
 *
 * The same page serves your own profile and someone else's — `isOwnProfile` changes the heading and
 * nothing else, because the shared ViewModel already decides what a viewer is allowed to see
 * (own shelves come from the local mirror, another person's from the caller-accessible RPC). A web
 * page that re-derived that rule would be a second opinion about privacy, which is the last thing
 * that should have two.
 *
 * The pencil shows only on your own profile, and only ever opens your own form — both native
 * clients reach Edit Profile from here, and neither offers it on someone else's page.
 */
@Composable
fun ProfilePage(
    state: UserProfileUiState,
    onOpenBook: (String) -> Unit,
    onOpenShelf: (String) -> Unit,
    onRetry: () -> Unit,
    onEditProfile: () -> Unit,
    /** Opens the reader's own listening history, offered on their own profile only. */
    onOpenHistory: () -> Unit,
) {
    Div(attrs = { classes("prof") }) {
        when (state) {
            is UserProfileUiState.Ready -> {
                ReadyContent(state, onOpenBook, onOpenShelf, onEditProfile, onOpenHistory)
            }

            is UserProfileUiState.Error -> {
                PageHeader(title = PROFILE)
                EmptyState(title = "This profile can't be shown", body = state.message) {
                    Button(kind = ButtonKind.Primary, onClick = { onRetry() }) { Text("Try again") }
                }
            }

            UserProfileUiState.Loading, UserProfileUiState.Idle -> {
                PageHeader(title = PROFILE, pending = true)
                SkeletonRegion { Div(attrs = { classes("skel", "prof-skel") }) }
            }
        }
    }
}

@Composable
private fun ReadyContent(
    state: UserProfileUiState.Ready,
    onOpenBook: (String) -> Unit,
    onOpenShelf: (String) -> Unit,
    onEditProfile: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    Hero(state, onEditProfile)
    if (state.isOwnProfile) {
        HistoryLinkRow(HistoryWords.TITLE, detail = null, route = Routes.history, onOpen = onOpenHistory)
    }

    // en.json's `profile.recently_listened_own` / `profile.recently_listened`.
    if (state.recentBooks.isNotEmpty()) {
        Panel(title = if (state.isOwnProfile) "What you've been listening to" else "Recently listened") {
            Div(attrs = { classes("prof-books") }) {
                state.recentBooks.forEach { book ->
                    key(book.bookId) {
                        RecentBook(book, onOpenBook)
                    }
                }
            }
        }
    }

    if (state.publicShelves.isNotEmpty()) {
        Panel(title = if (state.isOwnProfile) "Your shelves" else "Shelves") {
            Div(attrs = { classes("prof-shelves") }) {
                state.publicShelves.forEach { shelf ->
                    key(shelf.id) {
                        ShelfRow(shelf, onOpenShelf)
                    }
                }
            }
        }
    }

    // Both panels absent is a real, common state — a new account. Saying so beats a page that
    // stops after the header and looks like it failed to finish loading.
    if (state.recentBooks.isEmpty() && state.publicShelves.isEmpty()) {
        NothingYet(state.isOwnProfile)
    }
}

/** Who this is, the four numbers that describe how they listen, and — if it is you — the pencil. */
@Composable
private fun Hero(
    state: UserProfileUiState.Ready,
    onEditProfile: () -> Unit,
) {
    Div(attrs = { classes("prof-hero") }) {
        UserAvatar(
            userId = state.userId,
            name = state.displayName,
            size = AVATAR_SIZE,
            avatarColor = state.avatarColor.takeIf { it.isNotBlank() },
        )
        Div(attrs = { classes("prof-idblock") }) {
            // Absent, not an empty line: a tagline nobody has written is not a blank one.
            PageHeader(
                title = state.displayName,
                subtitle = state.tagline?.takeIf { it.isNotBlank() },
                display = true,
            )
            Div(attrs = { classes("prof-stats") }) {
                Stat(formatListenTime(state.totalListenTimeMs), "listened")
                Stat(
                    state.booksFinished.toString(),
                    if (state.booksFinished ==
                        1
                    ) {
                        "book finished"
                    } else {
                        "books finished"
                    },
                )
                // A streak of zero is not a streak. Printing "0 day streak" invents a fact about
                // someone who simply has not listened lately.
                // "1 day streak" and "9 day streak" both read correctly — the noun is attributive
                // here, so unlike "books finished" there is no plural to agree with.
                if (state.currentStreak > 0) Stat(state.currentStreak.toString(), "day streak")
                if (state.longestStreak > 0) Stat(state.longestStreak.toString(), "day record")
            }
        }
        if (state.isOwnProfile) {
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Sm,
                onClick = { onEditProfile() },
                label = "Edit profile",
                attrs = {
                    classes("prof-edit")
                },
            ) { Icon(WebIcon.Pencil, size = EDIT_ICON_SIZE) }
        }
    }
}

/** A profile with nothing on it — a new account, or someone who shares nothing. */
@Composable
private fun NothingYet(isOwnProfile: Boolean) {
    EmptyState(
        title = if (isOwnProfile) "Nothing here yet" else "Nothing shared yet",
        body =
            if (isOwnProfile) {
                "Books you listen to and shelves you make public will show up here."
            } else {
                "This listener hasn't shared any books or shelves."
            },
    )
}

@Composable
private fun Stat(
    value: String,
    label: String,
) {
    Div(attrs = { classes("prof-stat") }) {
        Span(attrs = { classes("prof-stat-v") }) { Text(value) }
        Span(attrs = { classes("prof-stat-l") }) { Text(label) }
    }
}

@Composable
private fun RecentBook(
    book: ProfileRecentBook,
    onOpenBook: (String) -> Unit,
) {
    Button(attrs = {
        classes("prof-book")
        attr("type", VALUE_BUTTON)
        attr("aria-label", book.title)
        onClick { onOpenBook(book.bookId) }
    }) {
        // The cover hash busts the cache, so a re-covered book shows its new art here too.
        Cover(
            title = book.title,
            imageUrl = coverUrl(book.bookId, book.coverHash, BOOK_RUNG),
            size = BOOK_SIZE,
            radius = BOOK_RADIUS,
            decorative = true,
            overlay = { RestrictedMarker(book.bookId) },
        )
        Span(attrs = { classes("prof-book-t") }) { Text(book.title) }
    }
}

@Composable
private fun ShelfRow(
    shelf: ProfileShelfSummary,
    onOpenShelf: (String) -> Unit,
) {
    Button(attrs = {
        classes("prof-shelf")
        attr("type", VALUE_BUTTON)
        onClick { onOpenShelf(shelf.id) }
    }) {
        Span(attrs = { classes("prof-shelf-n") }) { Text(shelf.name) }
        Span(attrs = { classes("prof-shelf-c") }) {
            Text(if (shelf.bookCount == 1) "1 book" else "${shelf.bookCount} books")
        }
    }
}

/** "92h 14m", or "None yet" for a listener who has not started — never a bare "0m". */
internal fun formatListenTime(totalMs: Long): String =
    if (totalMs <= 0) "None yet" else DurationFormatter.hoursMinutes(totalMs.milliseconds)

private const val AVATAR_SIZE = 96

private const val BOOK_SIZE = 104

private const val BOOK_RADIUS = 12

private const val BOOK_RUNG = 300

/** The pencil reads as an action, not a heading, so it sits below the name's weight. */
private const val EDIT_ICON_SIZE = 18

/** Every button here is an action, never a form submit. Named for the reason `TransportBar`
 *  names its own: four identical literals in one file is what the duplication rule is about. */
private const val VALUE_BUTTON = "button"

private const val PROFILE = "Profile"
