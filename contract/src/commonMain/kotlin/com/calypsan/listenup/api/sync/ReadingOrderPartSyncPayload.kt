package com.calypsan.listenup.api.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One part of a book as an entry in a reading order (#1728). A list of its own, beside [ReadingOrderBookSyncPayload],
 * so an app that doesn't know parts never receives one and can't take it for a whole book. The two lists share one
 * sequence of [position]s. Per-row access-gated on [bookId]; a tombstone ships with everything but its identity blanked.
 */
@Serializable
@SerialName("ReadingOrderPartSyncPayload")
data class ReadingOrderPartSyncPayload(
    /** The entry id, as opaque as a whole book's, and never the same as one. */
    @SerialName("id") override val id: String,
    /** The order this entry is in. */
    @SerialName("readingOrderId") val readingOrderId: String,
    /** The book it is a part of. */
    @SerialName("bookId") val bookId: String,
    /** Place in the order, among whole books and parts together, lowest first; sparse. */
    @SerialName("position") val position: Int,
    /** What the part is called. */
    @SerialName("name") val name: String,
    /** The chapter it starts with, as the book has it now. */
    @SerialName("first") val first: ReadingOrderPartChapter,
    /** The chapter it ends with, as the book has it now. */
    @SerialName("last") val last: ReadingOrderPartChapter,
    /** Where [last] ends, in the time of the whole book. */
    @SerialName("endMs") val endMs: Long,
    /**
     * True when the book's chapters changed so much that both ends couldn't be found again. The part then still says
     * where it was before, so it goes on playing, and someone who may edit the order has to choose again.
     */
    @SerialName("chaptersLost") val chaptersLost: Boolean = false,
    /** Sync revision counter — bumped on every write. */
    @SerialName("revision") override val revision: Long,
    /** Epoch millis of the last server-side write. */
    @SerialName("updatedAt") val updatedAt: Long,
    /** Epoch millis when the part was added. */
    @SerialName("createdAt") val createdAt: Long,
    @SerialName("deletedAt") override val deletedAt: Long? = null,
) : SyncPayload
