package com.calypsan.listenup.client.navigation

import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.domain.model.FacetKind
import com.calypsan.listenup.client.features.admin.AdminFocus
import com.calypsan.listenup.client.features.settings.search.SettingLanding
import kotlinx.serialization.Serializable

/**
 * Type-safe navigation routes for ListenUp Android app.
 *
 * Using Navigation 3 with Kotlinx Serialization for compile-time
 * safety and automatic argument passing.
 *
 * All routes must implement the sealed [Route] interface to ensure
 * type safety in the navigation graph.
 *
 * Auth-related routes (ServerSelect, ServerSetup, Setup, Login, Register)
 * are defined in commonMain/AuthRoutes.kt as AuthRoute subtypes.
 */
@Serializable
sealed interface Route : NavKey

/**
 * App shell - main authenticated container.
 *
 * Contains the bottom navigation bar with Home, Library, and Discover tabs.
 * Tab switching is handled internally within the shell.
 */
@Serializable
data object Shell : Route

/**
 * Book detail screen - displays full book info and chapters.
 *
 * @property bookId The unique ID of the book to display.
 * @property focus Where the screen lands, if not at its top: Home's finishers line opens it on Readers (spec §6.4).
 *   Defaulted, so a back stack saved before it existed still decodes.
 */
@Serializable
data class BookDetail(
    val bookId: String,
    val focus: BookDetailFocus? = null,
) : Route

/** A place inside Book Detail a link can land on (spec §6.4). */
@Serializable
enum class BookDetailFocus {
    /** The Readers section: who is reading it and who finished it. */
    Readers,
}

/**
 * Book readers screen - the full "See all" list of everyone reading or who has finished a book.
 *
 * Reached from the Readers section's "See all" affordance on [BookDetail]. Renders the uncapped
 * flattened reader list (the section caps at five).
 *
 * @property bookId The unique ID of the book whose readers to display.
 */
@Serializable
data class BookReaders(
    val bookId: String,
) : Route

/**
 * Listening history screen - what the signed-in listener has listened to, day by day.
 *
 * Reached from Home's week chart and its History link, from the listener's own profile, and from a book's page.
 *
 * @property bookId The one book whose history to show, or null for every book.
 * @property openAt The day to open at, ISO-8601, or null for the newest.
 */
@Serializable
data class ListeningHistory(
    val bookId: String? = null,
    val openAt: String? = null,
) : Route

/**
 * Book edit screen - edit book metadata and contributors.
 *
 * Allows editing title, subtitle, description, series info, publish year,
 * and managing contributors (authors/narrators) with autocomplete search.
 *
 * @property bookId The unique ID of the book to edit.
 */
@Serializable
data class BookEdit(
    val bookId: String,
) : Route

/**
 * Chapter editor - correct a book's chapter boundaries and titles.
 *
 * @property bookId The unique ID of the book whose chapters are being edited.
 */
@Serializable
data class ChapterEditor(
    val bookId: String,
) : Route

/**
 * Bulk metadata editor - apply one set of changes across a selection of books.
 *
 * Reached from the multi-select toolbar on any books-bearing screen. The selection travels in the
 * route itself rather than in shared state, so the editor works on the books that were chosen and
 * survives the selection being cleared behind it.
 *
 * @property bookIds The unique IDs of the books being edited together.
 */
@Serializable
data class BulkEdit(
    val bookIds: List<String>,
) : Route

/**
 * Match details for a book or a person: Find and Review in one screen, one ViewModel, one Apply. After Apply it
 * returns to the subject's page — Book Detail or the contributor page — which shows the receipt.
 *
 * @property subject What is being matched.
 */
@Serializable
data class MatchDetails(
    val subject: MatchSubject,
) : Route

/** What a [MatchDetails] screen matches. */
@Serializable
sealed interface MatchSubject {
    /** A book, by its unique ID. */
    @Serializable
    data class Book(
        val bookId: String,
    ) : MatchSubject

    /**
     * A person (an author or a narrator), by their contributor ID. The starting role is the one they are
     * credited with most here; the screen switches between roles itself.
     */
    @Serializable
    data class Person(
        val contributorId: String,
    ) : MatchSubject
}

/**
 * Series detail screen - displays series info and its books.
 *
 * @property seriesId The unique ID of the series to display.
 * @property lookAtOrderId A reading order to show without following it; null for the one the reader follows here.
 * @property visit Sets this look apart from an earlier one at the same order that is still on the back stack, so that
 *   each has a page of its own. Null when the page isn't opened to look at an order.
 */
@Serializable
data class SeriesDetail(
    val seriesId: String,
    val lookAtOrderId: String? = null,
    val visit: String? = null,
) : Route

/**
 * Series edit screen - edit series metadata and cover.
 *
 * Allows editing name, description, and cover image for a series.
 *
 * @property seriesId The unique ID of the series to edit.
 */
@Serializable
data class SeriesEdit(
    val seriesId: String,
) : Route

/**
 * Reading-order editor: name, fill, rearrange or delete one reading order.
 *
 * @property orderId The unique ID of the order to edit.
 */
@Serializable
data class ReadingOrderEdit(
    val orderId: String,
) : Route

/**
 * Contributor detail screen - displays contributor info and books by role.
 *
 * A contributor is a person who may have multiple roles (author, narrator, etc.)
 * across different books. This screen shows all their work grouped by role.
 *
 * @property contributorId The unique ID of the contributor to display.
 */
@Serializable
data class ContributorDetail(
    val contributorId: String,
) : Route

/**
 * Contributor books screen - displays all books for a contributor in a specific role.
 *
 * Shows books grouped by series with standalone books at the bottom.
 * Accessed via "View All" from the contributor detail screen.
 *
 * @property contributorId The contributor's unique ID.
 * @property role The role to filter by (e.g., "author", "narrator").
 */
@Serializable
data class ContributorBooks(
    val contributorId: String,
    val role: String,
) : Route

/**
 * Contributor edit screen - edit contributor metadata and manage aliases.
 *
 * Allows editing name, biography, website, dates, and adding/removing aliases.
 * Adding an alias from search results triggers a merge operation.
 *
 * @property contributorId The unique ID of the contributor to edit.
 */
@Serializable
data class ContributorEdit(
    val contributorId: String,
) : Route

// Admin Routes

/**
 * Admin screen - combined users and invites management.
 *
 * Shows users list, pending invites, and invite action.
 * Only accessible to admin users (root or role=admin). [focus] is where it opens: the top, or the
 * pending registrations a "Someone wants to join" tap is about.
 * @property landing The setting to open at, when it was chosen in Search in Settings.
 */
@Serializable
data class Admin(
    val focus: AdminFocus = AdminFocus.TOP,
    val landing: SettingLanding? = null,
) : Route

/**
 * Create invite screen - create a new invite.
 *
 * Form for name, email, role, and expiration.
 */
@Serializable
data object CreateInvite : Route

/**
 * Admin collections screen - manage collections.
 *
 * Shows list of collections with create/delete functionality.
 * Only accessible to admin users (root or role=admin).
 */
@Serializable
data object AdminCollections : Route

/**
 * Admin collection detail screen - view and edit a collection.
 *
 * Shows collection details, allows name editing, and displays books.
 *
 * @property collectionId The unique ID of the collection to display.
 */
@Serializable
data class AdminCollectionDetail(
    val collectionId: String,
) : Route

/**
 * Admin inbox screen - review newly scanned books.
 *
 * Shows books waiting for admin review before becoming visible.
 * Supports batch selection and release operations.
 */
@Serializable
data object AdminInbox : Route

/**
 * Admin categories screen - view the genre hierarchy tree.
 *
 * Shows all system genres in a hierarchical tree view with
 * expandable/collapsible nodes and book counts.
 */
@Serializable
data object AdminCategories : Route

/**
 * Facet-browse screen — every book carrying a flat facet (a Tag or a Mood), reached by tapping a
 * tag/mood chip on Book Detail (or a tag hit in Search). One parameterized route over both flat
 * axes; genres keep [GenreDestination]. The [facetName] travels on the route so the hero renders
 * immediately while the Room observation hydrates the authoritative name and book set.
 *
 * @property kind Which flat classification axis this browse lists.
 * @property facetId The tag or mood ID to list books for.
 * @property facetName The facet's display name, for the immediate hero label.
 */
@Serializable
data class BrowseFacet(
    val kind: FacetKind,
    val facetId: String,
    val facetName: String,
) : Route

/**
 * Genre destination page — the standalone landing screen for a single genre, reached by tapping a
 * genre chip on Book Detail (or a sub-genre/breadcrumb crumb on this very screen). Combines the
 * genre's curated identity, its position in the genre hierarchy, and its book set, with a toggle
 * to widen/narrow the book scope across the subtree.
 *
 * @property genreId The genre to display.
 */
@Serializable
data class GenreDestination(
    val genreId: String,
) : Route

/**
 * Admin user detail screen - view a user's details, and open their role and permissions.
 *
 * @property userId The unique ID of the user to display.
 */
@Serializable
data class AdminUserDetail(
    val userId: String,
) : Route

/**
 * Admin → one user's role and permissions, edited as a draft and saved together.
 *
 * @property userId The user whose permissions to edit.
 */
@Serializable
data class AdminUserPermissions(
    val userId: String,
) : Route

/**
 * Admin library settings screen — manage the library's scan folders.
 *
 * Operates on THE singleton library — no id parameter required. (Inbox quarantine
 * is a server-wide Admin Setting, not a per-library toggle.)
 */
@Serializable
data object AdminLibrarySettings : Route

/**
 * Admin file-organization settings screen — enable the organizer, pick the folder schema,
 * preview + run the full-library reorganization.
 */
@Serializable
data object AdminOrganizeSettings : Route

// Admin Backup Routes

/**
 * Admin backups screen - manage server backups.
 *
 * Shows list of backups with create/delete/restore functionality.
 * Only accessible to admin users (root or role=admin).
 */
@Serializable
data object AdminBackups : Route

/**
 * Create backup screen - create a new server backup.
 *
 * Form for backup options (include images, include events).
 */
@Serializable
data object CreateBackup : Route

/**
 * Restore backup screen - restore from a specific backup.
 *
 * Multi-step flow for choosing mode, strategy, and confirmation.
 *
 * @property backupId The ID of the backup to restore from.
 */
@Serializable
data class RestoreBackup(
    val backupId: String,
) : Route

/**
 * Restore-from-file screen — pick a `.listenup.zip`, upload it, then continue into [RestoreBackup].
 *
 * The upload step lives here; the destructive restore-confirmation flow is handled by [RestoreBackup].
 */
@Serializable
data object RestoreFromFile : Route

/**
 * Rebuilt ABS import flow screen — single-screen host for the full import pipeline.
 *
 * Drives [com.calypsan.listenup.client.presentation.admin.imports.ImportFlowViewModel] through
 * Idle → Uploading → Analyzing → Review → Applying → Done (or Error). The file picker lives
 * inside the screen's Idle state, so no [FileSource] argument is needed here.
 */
@Serializable
data object ImportFlow : Route

/**
 * Upload books into the library from this device — folder or loose files, admin only.
 *
 * Drives [com.calypsan.listenup.client.presentation.admin.upload.UploadBooksViewModel] through
 * Idle → Uploading → Finalizing → Finished (or Error). The picker lives inside the screen's Idle
 * state, so no argument is needed here.
 */
@Serializable
data object UploadBooks : Route

/**
 * Notifications screen - the in-app notification inbox.
 */
@Serializable
data object Notifications : Route

/**
 * Notification settings screen - per-type In-app/Push delivery preferences.
 *
 * @property landing The setting to open at, when it was chosen in Search in Settings.
 */
@Serializable
data class NotificationSettings(
    val landing: SettingLanding? = null,
) : Route

/**
 * Hardcover settings screen - connect, watch, disconnect or reconnect a Hardcover account.
 *
 * @property landing The setting to open at, when it was chosen in Search in Settings.
 */
@Serializable
data class HardcoverSettings(
    val landing: SettingLanding? = null,
) : Route

/**
 * Find on Hardcover for [bookId] — search Hardcover's catalog, pick the right book, or remove the match.
 */
@Serializable
data class HardcoverMatch(
    val bookId: String,
) : Route

/**
 * The books kept off Hardcover (#1541), each with Sync again.
 */
@Serializable
data object HardcoverKeptOff : Route

/**
 * Settings screen - app preferences and configuration.
 */
@Serializable
data object Settings : Route

/**
 * Devices screen - lists the caller's active sessions with per-device sign-out.
 *
 * @property landing The setting to open at, when it was chosen in Search in Settings.
 */
@Serializable
data class Devices(
    val landing: SettingLanding? = null,
) : Route

/**
 * Settings → Listening stats → Time zone: whether listening days follow this device, and which zone they're counted in.
 *
 * @property landing The setting to open at, when it was chosen in Search in Settings.
 */
@Serializable
data class TimeZoneSettings(
    val landing: SettingLanding? = null,
) : Route

/**
 * The zone list behind the Time zone screen, searchable by city, region or GMT offset.
 */
@Serializable
data object TimeZonePicker : Route

/**
 * Licenses screen - open source library acknowledgements.
 */
@Serializable
data object Licenses : Route

/**
 * License detail screen - displays license text or link for a specific library.
 *
 * @property uniqueId The AboutLibraries unique ID of the library.
 */
@Serializable
data class LicenseDetail(
    val uniqueId: String,
) : Route

/**
 * Search on a television, which has a page of its own for it. Elsewhere search opens over the shell.
 *
 * @property words What to search for at once, or nothing to begin with an empty field.
 */
@Serializable
data class TvSearch(
    val words: String = "",
) : Route

/**
 * Storage screen - manage downloaded audiobook files.
 */
@Serializable
data object Storage : Route

// Shelf Routes

/**
 * The My shelves list (spec §3.2 H24): every shelf the reader owns, reached from Home's See all.
 */
@Serializable
data object MyShelves : Route

/**
 * Shelf detail screen - displays shelf info and its books.
 *
 * Shows the shelf name, description, owner info, and list of books.
 * Owners can edit the shelf, add/remove books.
 *
 * @property shelfId The unique ID of the shelf to display.
 */
@Serializable
data class ShelfDetail(
    val shelfId: String,
) : Route

/** See all activity: the full community feed (spec X33). */
@Serializable
data object DiscoverActivity : Route

/**
 * Create shelf screen - create a new personal shelf.
 *
 * Form for name and optional description.
 */
@Serializable
data object CreateShelf : Route

/**
 * Edit shelf screen - edit an existing shelf.
 *
 * Form for name and description. Owner only.
 *
 * @property shelfId The unique ID of the shelf to edit.
 */
@Serializable
data class ShelfEdit(
    val shelfId: String,
) : Route

// Library Setup Route

/**
 * Library setup screen - configure library scan paths.
 *
 * Shown to admin users after login when the server needs a library configured.
 * Admin browses the server filesystem to select audiobook folders.
 */
@Serializable
data object LibrarySetup : Route

// Profile Routes

/**
 * User profile screen - displays a user's full profile with stats and activity.
 *
 * Shows avatar, display name, tagline, listening stats, recent books,
 * and public shelves. If viewing own profile, shows edit option.
 *
 * @property userId The unique ID of the user to display.
 */
@Serializable
data class UserProfile(
    val userId: String,
) : Route

/**
 * Edit profile screen - edit own profile settings.
 *
 * Allows changing tagline and avatar (upload image or revert to auto).
 */
@Serializable
data object EditProfile : Route

/**
 * The signed-in person's own PIN.
 *
 * @property toAddSomeone Whether it is on the way to letting someone else join this device.
 */
@Serializable
data class PinSetup(
    val toAddSomeone: Boolean,
) : Route

/**
 * In-app PDF document viewer — renders a local file using [android.graphics.pdf.PdfRenderer].
 *
 * [localPath] is the absolute filesystem path to the cached PDF file. It is carried as a
 * [Route] property (Navigation 3 serialisation) rather than URL-encoded in a string template,
 * so the path survives round-trips through the back-stack without encoding issues.
 *
 * @property localPath Absolute path to the local PDF file to display.
 * @property title The reader's title: the book's, as iOS titles its reader — the file's own name is an id.
 * @property opensFromNowPlaying Opened from the expanded Now Playing, which collapsed to show it; leaving the reader
 *   expands it again ([reexpandsNowPlaying]).
 */
@Serializable
data class DocumentViewer(
    val localPath: String,
    val title: String,
    val opensFromNowPlaying: Boolean = false,
) : Route

/**
 * Whether Now Playing expands again now that the stack went from [previous] to [current]: only a plain Back out of a
 * reader opened from Now Playing does, i.e. [current] is [previous] with that reader removed from the top. A screen
 * pushed over the reader, or an outside navigation that replaced the stack, does not.
 */
internal fun reexpandsNowPlaying(
    previous: List<NavKey>,
    current: List<NavKey>,
): Boolean {
    val reader = previous.lastOrNull() as? DocumentViewer ?: return false
    return reader.opensFromNowPlaying && current == previous.dropLast(1)
}
