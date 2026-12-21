package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder

/**
 * Whether the reader may change [order]: an admin always may, its maker while they still hold the permission to
 * make reading orders ([canMake]). The server applies the same rule.
 */
internal fun canEdit(
    order: ReadingOrder,
    userId: String?,
    isAdmin: Boolean,
    canMake: Boolean,
): Boolean = isAdmin || (canMake && isMaker(order, userId))

/**
 * The books that came to the library after [order] was last changed and are not in it, for the nudge its maker
 * sees. Empty for anyone else, and for a maker who can no longer edit the order.
 *
 * @param subtreeBooks the books the reader can see in the order's own series and everything below it. Held books
 *   are not among them.
 */
internal fun newBooksSince(
    order: ReadingOrder,
    subtreeBooks: List<BookListItem>,
    userId: String?,
    isAdmin: Boolean,
    canMake: Boolean,
): List<BookListItem> {
    val mayEdit = canEdit(order = order, userId = userId, isAdmin = isAdmin, canMake = canMake)
    if (!mayEdit || !isMaker(order, userId)) return []
    val inOrder = order.entries.mapTo(HashSet()) { it.bookId }
    return subtreeBooks.filter { it.addedAt.epochMillis > order.lastChangedAt && it.id !in inOrder }
}

private fun isMaker(
    order: ReadingOrder,
    userId: String?,
): Boolean = order.createdBy == userId
