package com.calypsan.listenup.server.api

import com.calypsan.listenup.domain.readingorder.ReadingOrderName
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.ReadingOrderBooksQueries
import com.calypsan.listenup.server.db.sqldelight.ReadingOrderEntriesQueries
import com.calypsan.listenup.server.db.sqldelight.ReadingOrderFollowsQueries
import com.calypsan.listenup.server.db.sqldelight.ReadingOrderPartMarksQueries
import com.calypsan.listenup.server.db.sqldelight.ReadingOrderPartsQueries
import com.calypsan.listenup.server.db.sqldelight.ReadingOrdersQueries

/** The revision [landOrder] and [landDelete] store, so a test can see that nothing wrote the row again. */
internal const val LANDED_REVISION = 900L

/**
 * [db], with [landed] happening just before the [nth] time its reading-order tables are used: another request that
 * commits while the one under test is between two of its steps.
 */
internal class LandsBeforeRead(
    private val db: ListenUpDatabase,
    private val nth: Int,
    private val landed: ListenUpDatabase.() -> Unit,
) : ListenUpDatabase by db {
    private var reads = 0

    /** Whether the test got as far as the moment it is about. */
    val hasLanded: Boolean get() = reads >= nth

    override val readingOrdersQueries: ReadingOrdersQueries
        get() {
            countRead()
            return db.readingOrdersQueries
        }

    override val readingOrderBooksQueries: ReadingOrderBooksQueries
        get() {
            countRead()
            return db.readingOrderBooksQueries
        }

    override val readingOrderFollowsQueries: ReadingOrderFollowsQueries
        get() {
            countRead()
            return db.readingOrderFollowsQueries
        }

    override val readingOrderPartsQueries: ReadingOrderPartsQueries
        get() {
            countRead()
            return db.readingOrderPartsQueries
        }

    override val readingOrderPartMarksQueries: ReadingOrderPartMarksQueries
        get() {
            countRead()
            return db.readingOrderPartMarksQueries
        }

    override val readingOrderEntriesQueries: ReadingOrderEntriesQueries
        get() {
            countRead()
            return db.readingOrderEntriesQueries
        }

    private fun countRead() {
        if (++reads == nth) db.landed()
    }
}

/** Stores an order directly, as another request that got there first would have. */
internal fun ListenUpDatabase.landOrder(
    id: String,
    seriesId: String,
    createdBy: String,
    name: String = "URO",
    deletedAt: Long? = null,
) {
    val _ =
        readingOrdersQueries.insert(
            id = id,
            series_id = seriesId,
            name = name,
            normalized_name = ReadingOrderName.normalize(name),
            created_by = createdBy,
            created_at = 1,
            updated_at = 1,
            revision = LANDED_REVISION,
            deleted_at = deletedAt,
            client_op_id = null,
        )
}

/** Deletes order [id] directly, as another request that got there first would have. */
internal fun ListenUpDatabase.landDelete(id: String) {
    val _ =
        readingOrdersQueries.softDeleteById(
            revision = LANDED_REVISION,
            updated_at = 2,
            deleted_at = 2,
            client_op_id = null,
            id = id,
        )
}
