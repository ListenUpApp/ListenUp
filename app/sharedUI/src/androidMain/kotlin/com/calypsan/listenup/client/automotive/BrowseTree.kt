package com.calypsan.listenup.client.automotive

/**
 * Constants for Android Auto browse tree media IDs.
 *
 * The browse tree structure — this is what [BrowseTreeProvider] actually serves, and the two
 * are meant to stay in step. It previously also listed COLLECTIONS and BOOKMARKS nodes, which
 * no code ever built: bookmarks are not a feature ListenUp has, and collections are an
 * admin-side access-control mechanism rather than something to browse by in a car.
 *
 * ROOT children render as tabs on the head unit. CONTINUE_LISTENING is omitted entirely when
 * nothing is in progress — an empty tab that opens onto "no content" is worse than no tab.
 * ```
 * ROOT
 * ├── CONTINUE_LISTENING (browsable) - in-progress books, omitted when empty
 * └── LIBRARY (browsable)
 *     ├── DOWNLOADED - offline-available books
 *     ├── SERIES - series list
 *     └── AUTHORS - author list
 * ```
 */
object BrowseTree {
    // Root nodes
    const val ROOT = "/__root__"
    const val CONTINUE_LISTENING = "/__continue__"
    const val LIBRARY = "/__library__"

    // Library sub-nodes
    const val LIBRARY_DOWNLOADED = "/__library__/downloaded"
    const val LIBRARY_SERIES = "/__library__/series"
    const val LIBRARY_AUTHORS = "/__library__/authors"

    // Dynamic node prefixes
    const val PREFIX_SERIES = "/__library__/series/"
    const val PREFIX_AUTHOR = "/__library__/authors/"
    const val PREFIX_BOOK = "/__book__/"

    /**
     * Every statically-known browsable node — the set a browse-tree refresh notifies (#1245).
     *
     * Notifying only [ROOT] would refresh the tabs while leaving a head unit parked on, say,
     * By Series still showing the sign-in error it cached. Dynamic series/author nodes are
     * deliberately absent: they are unbounded, and reaching one means passing through a static
     * parent that this list already refreshes.
     */
    val BROWSABLE_NODES =
        [ROOT, CONTINUE_LISTENING, LIBRARY, LIBRARY_DOWNLOADED, LIBRARY_SERIES, LIBRARY_AUTHORS]

    /** Whether [mediaId] is a node with children: one of [BROWSABLE_NODES], a series or an author. */
    fun isBrowsable(mediaId: String): Boolean =
        mediaId in BROWSABLE_NODES ||
            !extractSeriesId(mediaId).isNullOrEmpty() ||
            !extractAuthorId(mediaId).isNullOrEmpty()

    /**
     * Extract book ID from a media ID.
     * @return Book ID or null if not a book media ID
     */
    fun extractBookId(mediaId: String): String? =
        ifOrNull(mediaId.startsWith(PREFIX_BOOK)) {
            mediaId.removePrefix(PREFIX_BOOK)
        }

    /**
     * Extract series ID from a media ID.
     * @return Series ID or null if not a series media ID
     */
    fun extractSeriesId(mediaId: String): String? =
        ifOrNull(mediaId.startsWith(PREFIX_SERIES)) {
            mediaId.removePrefix(PREFIX_SERIES)
        }

    /**
     * Extract author/contributor ID from a media ID.
     * @return Author ID or null if not an author media ID
     */
    fun extractAuthorId(mediaId: String): String? =
        ifOrNull(mediaId.startsWith(PREFIX_AUTHOR)) {
            mediaId.removePrefix(PREFIX_AUTHOR)
        }

    /**
     * Create a book media ID.
     */
    fun bookId(bookId: String): String = "$PREFIX_BOOK$bookId"

    /**
     * Create a series media ID.
     */
    fun seriesId(seriesId: String): String = "$PREFIX_SERIES$seriesId"

    /**
     * Create an author media ID.
     */
    fun authorId(authorId: String): String = "$PREFIX_AUTHOR$authorId"
}
