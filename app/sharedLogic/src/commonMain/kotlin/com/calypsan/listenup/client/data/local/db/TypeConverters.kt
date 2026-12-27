package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.api.dto.partOpeningNamed
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.dto.image.ImageFraming
import androidx.room3.ColumnTypeConverter
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.dto.match.LastMatch
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldProvenanceMapSerializer
import com.calypsan.listenup.api.sync.EntityKind
import com.calypsan.listenup.api.sync.WorldEventType
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.core.appJson
import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.client.download.DownloadStopReason
import com.calypsan.listenup.client.download.DownloadTransport
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Room type converters for value classes.
 *
 * Converts inline value classes (BookId, Timestamp) to/from their underlying
 * primitive types for database storage. These converters enable type-safe
 * value classes with zero runtime overhead while maintaining Room compatibility.
 */
internal class ValueClassConverters {
    /**
     * Convert BookId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun fromBookId(value: BookId): String = value.value

    /**
     * Convert String from database to BookId value class.
     */
    @ColumnTypeConverter
    fun toBookId(value: String): BookId = BookId(value)

    /**
     * Convert Timestamp value class to Long for database storage.
     */
    @ColumnTypeConverter
    fun fromTimestamp(value: Timestamp): Long = value.epochMillis

    /**
     * Convert Long from database to Timestamp value class.
     */
    @ColumnTypeConverter
    fun toTimestamp(value: Long): Timestamp = Timestamp(value)

    /**
     * Convert nullable Timestamp value class to nullable Long for database storage.
     */
    @ColumnTypeConverter
    fun fromNullableTimestamp(value: Timestamp?): Long? = value?.epochMillis

    /**
     * Convert nullable Long from database to nullable Timestamp value class.
     */
    @ColumnTypeConverter
    fun toNullableTimestamp(value: Long?): Timestamp? = value?.let { Timestamp(it) }

    /**
     * Convert SeriesId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun seriesIdToString(id: SeriesId?): String? = id?.value

    /**
     * Convert String from database to SeriesId value class.
     */
    @ColumnTypeConverter
    fun stringToSeriesId(value: String?): SeriesId? = value?.let { SeriesId(it) }

    /**
     * Convert ContributorId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun contributorIdToString(id: ContributorId?): String? = id?.value

    /**
     * Convert String from database to ContributorId value class.
     */
    @ColumnTypeConverter
    fun stringToContributorId(value: String?): ContributorId? = value?.let { ContributorId(it) }

    /**
     * Convert UserId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun userIdToString(id: UserId?): String? = id?.value

    /**
     * Convert String from database to UserId value class.
     */
    @ColumnTypeConverter
    fun stringToUserId(value: String?): UserId? = value?.let { UserId(it) }

    /**
     * Convert LibraryId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun libraryIdToString(id: LibraryId): String = id.value

    /**
     * Convert String from database to LibraryId value class.
     */
    @ColumnTypeConverter
    fun stringToLibraryId(value: String): LibraryId = LibraryId(value)

    /**
     * Convert FolderId value class to String for database storage.
     */
    @ColumnTypeConverter
    fun folderIdToString(id: FolderId): String = id.value

    /**
     * Convert String from database to FolderId value class.
     */
    @ColumnTypeConverter
    fun stringToFolderId(value: String): FolderId = FolderId(value)
}

/**
 * Room type converters for the sync-state, download-state and pause-reason enums.
 *
 * Stores enums by their declared `name` instead of their ordinal index — ordinal
 * storage silently corrupts data when an enum constant is inserted, reordered,
 * or removed, since previously-written rows then map to the wrong case.
 * Storing by name is resilient to reorderings and makes the
 * SQLite column human-readable in ad-hoc inspection. `valueOf` throws on an
 * unknown value, which is what we want: the app refuses to interpret a state
 * it no longer understands rather than silently remap it.
 */
internal class Converters {
    @ColumnTypeConverter
    fun fromSyncState(value: SyncState): String = value.name

    @ColumnTypeConverter
    fun toSyncState(value: String): SyncState = SyncState.valueOf(value)

    @ColumnTypeConverter
    fun fromDownloadState(state: DownloadState): String = state.name

    @ColumnTypeConverter
    fun toDownloadState(value: String): DownloadState = DownloadState.valueOf(value)

    @ColumnTypeConverter
    fun fromDownloadPauseReason(reason: DownloadPauseReason): String = reason.name

    @ColumnTypeConverter
    fun toDownloadPauseReason(value: String): DownloadPauseReason = DownloadPauseReason.valueOf(value)

    @ColumnTypeConverter
    fun fromDownloadStopReason(reason: DownloadStopReason): String = reason.name

    // A name a newer build wrote and this one does not know reads as UNKNOWN rather than crashing the read.
    @ColumnTypeConverter
    fun toDownloadStopReason(value: String): DownloadStopReason =
        DownloadStopReason.entries.firstOrNull { reason -> reason.name == value } ?: DownloadStopReason.UNKNOWN

    @ColumnTypeConverter
    fun fromPartOpening(opening: PartOpening): String = opening.name

    @ColumnTypeConverter
    fun toPartOpening(value: String): PartOpening = partOpeningNamed(value) ?: PartOpening.AUTOMATIC

    @ColumnTypeConverter
    fun fromDownloadTransport(transport: DownloadTransport): String = transport.name

    @ColumnTypeConverter
    fun toDownloadTransport(value: String): DownloadTransport? =
        DownloadTransport.entries.firstOrNull { transport -> transport.name == value }
}

/**
 * Download state for tracking individual audio file downloads.
 *
 * Stored by name (not ordinal), so member order is not a wire concern.
 */
internal enum class DownloadState {
    QUEUED, // Waiting to start
    DOWNLOADING, // In progress
    PAUSED, // User paused or interrupted
    COMPLETED, // Successfully downloaded
    FAILED, // Error occurred
    DELETED, // User explicitly deleted - files removed, don't auto-download
    CANCELLED, // User cancelled; distinct from PAUSED so resumeIncompleteDownloads skips it
}

/**
 * Room type converter for the per-field provenance map on [BookEntity].
 *
 * Stores the map as a JSON object keyed by [BookField] name (`{"TITLE":{"kind":"USER",...}}`) via
 * [appJson] — the same wire codec the server column uses, so a value survives the round-trip
 * client → server → client byte-for-byte. A row stays readable after the field vocabulary evolves
 * because [FieldProvenanceMapSerializer] drops an unrecognised key; `ignoreUnknownKeys` never
 * reached map keys, so without it one new [BookField] made the whole row — and a user's rescan
 * protection with it — undecodable.
 */
internal class FieldProvenanceConverter {
    @ColumnTypeConverter
    fun fromMap(value: Map<BookField, FieldProvenance>): String = appJson.encodeToString(serializer, value)

    @ColumnTypeConverter
    fun toMap(value: String): Map<BookField, FieldProvenance> =
        if (value.isBlank()) emptyMap() else appJson.decodeFromString(serializer, value)

    private companion object {
        val serializer: KSerializer<Map<BookField, FieldProvenance>> = FieldProvenanceMapSerializer
    }
}

/**
 * Room type converter for [BookEntity.lastMatch]: the book's live match receipt as JSON via [appJson], the
 * same codec the wire uses. Null is a null column. A value an older build can't read decodes as null — the
 * Undo row just doesn't show — rather than making the whole book row unreadable.
 */
internal class LastMatchConverter {
    @ColumnTypeConverter
    fun fromLastMatch(value: LastMatch?): String? = value?.let { appJson.encodeToString(LastMatch.serializer(), it) }

    @ColumnTypeConverter
    fun toLastMatch(value: String?): LastMatch? =
        value?.takeIf { it.isNotBlank() }?.let { json ->
            try {
                appJson.decodeFromString(LastMatch.serializer(), json)
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
        }
}

/**
 * Room type converter for a photo's frame ([ContributorEntity.imageFrame], [PublicProfileEntity.avatarFrame]): JSON via
 * [appJson], the codec the wire uses. Null is a null column. A value this build cannot read decodes as null — the photo
 * shows centred — rather than making the whole row unreadable.
 */
internal class ImageFramingConverter {
    @ColumnTypeConverter
    fun fromFraming(value: ImageFraming?): String? =
        value?.let { appJson.encodeToString(ImageFraming.serializer(), it) }

    @ColumnTypeConverter
    fun toFraming(value: String?): ImageFraming? =
        value?.takeIf { it.isNotBlank() }?.let { json ->
            try {
                appJson.decodeFromString(ImageFraming.serializer(), json)
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
        }
}

/**
 * Round-trips a small `List<String>` as a JSON array using [appJson].
 *
 * Replaces the deleted `StringListConverter`: the old split-on-`|||`
 * approach silently corrupted any entry that happened to contain the literal
 * delimiter. JSON has no such collision surface and is human-readable in ad-hoc
 * database inspection.
 *
 * Intended for short, bounded lists (shelf cover previews, etc.) where a
 * columnar approach or junction table would be over-engineering. Do not use
 * for unbounded collections — those still belong in a separate table.
 */
internal class StringListJsonConverter {
    @ColumnTypeConverter
    fun fromList(value: List<String>): String = appJson.encodeToString(ListSerializer(String.serializer()), value)

    @ColumnTypeConverter
    fun toList(value: String): List<String> =
        if (value.isEmpty()) {
            []
        } else {
            appJson.decodeFromString(ListSerializer(String.serializer()), value)
        }
}

/**
 * Stores [EntityKind] by name and reads it back through [EntityKind.fromName], so a kind written by a newer
 * build (or a newer server's row) reads as [EntityKind.UNKNOWN] rather than throwing — unlike [Converters],
 * whose `valueOf` deliberately refuses unknown sync states. An entity is content, not engine state.
 */
internal class EntityKindConverter {
    @ColumnTypeConverter
    fun fromEntityKind(kind: EntityKind): String = kind.name

    @ColumnTypeConverter
    fun toEntityKind(value: String): EntityKind = EntityKind.fromName(value)
}

/**
 * Stores [WorldEventType] by name and reads it back through [WorldEventType.fromName], so a type written by a
 * newer build (or a newer server's row) reads as [WorldEventType.UNKNOWN] rather than throwing — the
 * [EntityKindConverter] rule. An event is content, not engine state.
 */
internal class WorldEventTypeConverter {
    @ColumnTypeConverter
    fun fromWorldEventType(type: WorldEventType): String = type.name

    @ColumnTypeConverter
    fun toWorldEventType(value: String): WorldEventType = WorldEventType.fromName(value)
}
