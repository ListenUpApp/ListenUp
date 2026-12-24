package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One prepared, signed audio file in a book's playback list. */
@Serializable
@SerialName("PreparedAudioFile")
data class PreparedAudioFile(
    val fileId: String,
    val index: Int,
    val url: String,
    val format: String,
    val durationMs: Long,
    val sizeBytes: Long,
    /**
     * Signed HLS master playlist for this file, present only when the server decided this client
     * needs a transcode. When set, play this instead of [url] — [url] stays valid and is what a
     * client falls back to if HLS fails.
     */
    val hlsUrl: String? = null,
)

/**
 * Everything the client player needs to start a book — one RPC call.
 * Returned by [com.calypsan.listenup.api.PlaybackService.prepare].
 */
@Serializable
@SerialName("PreparedPlayback")
data class PreparedPlayback(
    val bookId: String,
    val audioFiles: List<PreparedAudioFile>,
    val resumePosition: PlaybackPositionSyncPayload?,
    /** Server-relative, signature-authed cover URL a Cast receiver can fetch (no header). Null when not minted. */
    val coverUrl: String? = null,
    /**
     * True when this file would have been transcoded but the server has no working encoder. The
     * client still receives direct-play URLs; this lets it explain a failure to decode instead of
     * appearing broken.
     */
    val transcodeUnavailable: Boolean = false,
    /**
     * When the signed URLs in [audioFiles] stop working, epoch milliseconds; null from servers that predate the field.
     * A client holding a paused book past it prepares again instead of playing dead URLs.
     */
    val urlsExpireAt: Long? = null,
)

/**
 * A client→server playback-position write. The owning user is NOT carried —
 * the server takes it from the authenticated principal. `lastPlayedAt` is the
 * conflict key (server keeps the greatest).
 */
@Serializable
@SerialName("RecordPositionRequest")
data class RecordPositionRequest(
    val bookId: String,
    val positionMs: Long,
    val lastPlayedAt: Long,
    val finished: Boolean,
    val playbackSpeed: Float,
    val currentChapterId: String?,
    @SerialName("volumeBoostDb") val volumeBoostDb: Float = 0f,
    @SerialName("measuredGainDb") val measuredGainDb: Float? = null,
    /**
     * When this book was first completed, epoch ms; null when it was never finished. Null never
     * erases a stored finish date. See [PlaybackPositionSyncPayload.finishedAt].
     */
    @SerialName("finishedAt") val finishedAt: Long? = null,
    /**
     * True when the listener explicitly chose [playbackSpeed] for this book. Overwritten verbatim
     * server-side, because the listener can un-set it. See [PlaybackPositionSyncPayload.hasCustomSpeed].
     */
    @SerialName("hasCustomSpeed") val hasCustomSpeed: Boolean = false,
    /** True when the listener explicitly chose [volumeBoostDb] for this book. See [hasCustomSpeed]. */
    @SerialName("hasCustomBoost") val hasCustomBoost: Boolean = false,
    /**
     * The day the reader said they started, epoch ms — sent only with a finish whose start they picked
     * in "Mark as finished", and null otherwise. It dates the start of the read that finish records
     * (on Hardcover, live or as history); a server that predates it ignores it.
     */
    @SerialName("startedAt") val startedAt: Long? = null,
    /**
     * When the reader dismissed this book's "just finished" card on Home, epoch ms, or null when this write says
     * nothing about it. The server keeps the latest dismissal it has seen and null never erases one, whatever the
     * write's [lastPlayedAt] does: dismissing is not listening. See [PlaybackPositionSyncPayload.finishedCardDismissedAt].
     */
    @SerialName("finishedCardDismissedAt") val finishedCardDismissedAt: Long? = null,
    /**
     * True when this finish is an old one put back: the listener jumped into a finished book, which began a re-listen,
     * and has undone the jump. The re-listen never was, so the server takes back what it announced of it, unless
     * another device has really listened since. False for every other write; a server that predates it ignores it.
     */
    @SerialName("undoesRelisten") val undoesRelisten: Boolean = false,
    /**
     * With [undoesRelisten], the name of the device that undoes, as [RecordListeningEventRequest.deviceLabel] has it:
     * that is how its own listening is told from another device's. Null otherwise.
     */
    @SerialName("deviceLabel") val deviceLabel: String? = null,
    /**
     * The part in a reading order this place was reached in, by its entry id, or null when the book itself was played.
     * Stored exactly as sent with a place that is accepted. So a write from an app that doesn't know parts clears it,
     * which is right: that app plays the whole book. See [PlaybackPositionSyncPayload.readingOrderEntryId].
     */
    @SerialName("readingOrderEntryId") val readingOrderEntryId: String? = null,
    /**
     * Only listening from here on counts for the parts of this book, epoch ms, or null when this write says nothing
     * about it: discarding the book's progress sets it. Merged as [finishedCardDismissedAt] is.
     * See [PlaybackPositionSyncPayload.listeningCountsFrom].
     */
    @SerialName("listeningCountsFrom") val listeningCountsFrom: Long? = null,
    /**
     * When the reader answered whether finishing the parts finishes this book, epoch ms, or null when this write says
     * nothing about it. Merged as [finishedCardDismissedAt] is. See [PlaybackPositionSyncPayload.partsQuestionAt].
     */
    @SerialName("partsQuestionAt") val partsQuestionAt: Long? = null,
    /**
     * When the reader acted to finish the book, epoch ms, on a write that finishes it: not the day they gave the
     * finish ([finishedAt]). A later save that replaces the finishing one before it was sent keeps this time, or what
     * was said about a part in between would be lost. Null falls back to [lastPlayedAt]. See
     * [com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload.countsFrom].
     */
    @SerialName("finishRecordedAt") val finishRecordedAt: Long? = null,
)

/**
 * The server's answer to a [RecordPositionRequest]. Positions are `lastPlayedAt`-wins, so a write can
 * lose to the stored row and still get that row back; [accepted] says which happened, instead of
 * leaving a rejected write indistinguishable from success. [serverNowMs] lets the client measure its
 * own clock offset — a device whose clock runs behind is exactly the one whose writes lose.
 */
@Serializable
@SerialName("RecordPositionResult")
data class RecordPositionResult(
    /** The row the server holds after this call — the caller's write when [accepted], else the stored row. */
    @SerialName("position") val position: PlaybackPositionSyncPayload,
    /** False when an equal-or-newer stored `lastPlayedAt` won and this write changed nothing. */
    @SerialName("accepted") val accepted: Boolean,
    /** The server's clock when it decided, epoch ms. */
    @SerialName("serverNowMs") val serverNowMs: Long,
)

/**
 * A client→server listening-event write. The owning user is NOT carried — the
 * server takes it from the authenticated principal. `id` is client-assigned
 * (a `Uuid.random().toString()` matching the local tentative-span row's id);
 * re-recording the same id is a no-op on the substrate's `upsert` — safe for
 * the pending-operation queue to re-fire.
 */
@Serializable
@SerialName("RecordListeningEventRequest")
data class RecordListeningEventRequest(
    val id: String,
    val bookId: String,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val startedAt: Long,
    val endedAt: Long,
    val playbackSpeed: Float,
    val tz: String,
    val deviceLabel: String?,
)
