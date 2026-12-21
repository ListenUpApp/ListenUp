package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Who the reader is, as far as reading orders care.
 *
 * @property canMake whether they hold the permission to make reading orders. Admins always do.
 */
internal data class ReadingOrderAccess(
    val userId: String?,
    val isAdmin: Boolean,
    val canMake: Boolean,
) {
    /** Whether the reader may change [order]. */
    fun mayEdit(order: ReadingOrder): Boolean =
        canEdit(order = order, userId = userId, isAdmin = isAdmin, canMake = canMake)

    /** Those of [subtreeBooks] to tell the reader about as new since [order] last changed. */
    fun newBooks(
        order: ReadingOrder,
        subtreeBooks: List<BookListItem>,
    ): List<BookListItem> =
        newBooksSince(
            order = order,
            subtreeBooks = subtreeBooks,
            userId = userId,
            isAdmin = isAdmin,
            canMake = canMake,
        )
}

/** The reader's access, live: it follows the user's own row as sync updates it. */
internal fun observeReadingOrderAccess(
    userRepository: UserRepository,
    permissionsRepository: PermissionsRepository,
): Flow<ReadingOrderAccess> =
    combine(
        userRepository.observeCurrentUser(),
        permissionsRepository.observeCan(Permission.MAKE_READING_ORDERS),
    ) { user, canMake ->
        ReadingOrderAccess(userId = user?.idString, isAdmin = user?.isAdmin == true, canMake = canMake)
    }.distinctUntilChanged()
