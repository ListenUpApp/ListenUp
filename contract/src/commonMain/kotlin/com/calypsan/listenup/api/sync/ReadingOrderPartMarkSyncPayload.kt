package com.calypsan.listenup.api.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What someone said by hand about one part in a reading order (#1728). User-scoped: only its owner receives it. How far
 * they are in a part otherwise follows from their listening and isn't stored. [id] is the deterministic
 * "<userId>:<entryId>", so two devices write the same row.
 */
@Serializable
@SerialName("ReadingOrderPartMarkSyncPayload")
data class ReadingOrderPartMarkSyncPayload(
    /** "<userId>:<entryId>". */
    @SerialName("id") override val id: String,
    /** The part's entry id. It may be gone: its marks stay, and count again when it is put back. */
    @SerialName("entryId") val entryId: String,
    /** When they marked the part as finished, epoch ms; null when they haven't. */
    @SerialName("finishedAt") val finishedAt: Long? = null,
    /**
     * Only listening from here on counts for the part, epoch ms; null when all of it does. A finish of the book made
     * at that time or later clears it, whichever of the two reaches the server first.
     */
    @SerialName("countsFrom") val countsFrom: Long? = null,
    /** Sync revision counter — bumped on every write. */
    @SerialName("revision") override val revision: Long,
    /** Epoch millis of the last server-side write. */
    @SerialName("updatedAt") val updatedAt: Long,
    /** Epoch millis when the part was first marked. */
    @SerialName("createdAt") val createdAt: Long,
    @SerialName("deletedAt") override val deletedAt: Long? = null,
) : SyncPayload
