@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import kotlinx.coroutines.flow.Flow

/** The books that lists outside the app offer: the launcher's shortcuts, iOS's quick actions, a car's open list. */
interface RecentBooks {
    /**
     * Up to [limit] "continue listening" books, most recent first: now, and again once it would list, name or picture
     * them differently. Playing on within one costs nothing: the library is read only when something else is played.
     */
    fun observe(limit: Int): Flow<List<ContinueListeningBook>>
}
