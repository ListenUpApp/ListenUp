package com.calypsan.listenup.server.sidecar

import com.calypsan.listenup.api.metadata.FieldProvenance
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The `listenup.json` disk format (Foundation Trio Phase 2, spec §5) — a versioned,
 * self-contained snapshot of a book's curated metadata that ListenUp writes beside the
 * book's audio files. Written by [SidecarWriter] whenever curation changes; read back at
 * the highest [com.calypsan.listenup.server.scanner.metadata.MetadataPrecedenceSource]
 * slot by [com.calypsan.listenup.server.scanner.sidecar.ListenUpSidecarReader] so a
 * database wipe (or a friend copying the folder) restores the user's curation on rescan.
 *
 * Field names ARE the disk format — chosen once, never casually renamed; a rename breaks
 * every `listenup.json` already written into someone's library. Unknown fields are
 * ignored on read (forward compat: an older server reading a file a newer server wrote).
 */
@Serializable
data class ListenUpSidecar(
    @SerialName("schemaVersion") val schemaVersion: Int = 1,
    @SerialName("identity") val identity: SidecarIdentity,
    @SerialName("metadata") val metadata: SidecarCuratedMetadata,
    /**
     * Per-field provenance, keyed by [com.calypsan.listenup.api.metadata.BookField] *name* — a
     * plain string on disk, never the enum ordinal, so reordering the enum can never re-point an
     * entry. Unknown names are dropped on read (forward compat).
     *
     * Only entries above the scan tier are written: scan provenance records which on-disk source
     * won *within one scan pass* and is re-derived from scratch on the next one, so persisting it
     * would restore nothing. Restoring each field at its recorded tier is what lets the one write
     * rule (`writeTier >= storedTier`) arbitrate sidecar-vs-database with no extra logic.
     */
    @SerialName("fieldProvenance") val fieldProvenance: Map<String, FieldProvenance> = emptyMap(),
    /** Only present when the book's chapter source is USER — see [SidecarChapters]. */
    @SerialName("chapters") val chapters: SidecarChapters? = null,
    /** Opaque stubs reserved for the Story World reading-orders artifact (#962). */
    @SerialName("readingOrders") val readingOrders: List<JsonObject> = [],
)

/**
 * Identity signals a re-import uses to match this sidecar back to a book on disk, per the
 * fallback chain in the Integration Foundations spec §7.4: ASIN when present, else the
 * edition-tolerant [chapterFingerprint], else [titleAuthor] fuzzy match.
 */
@Serializable
data class SidecarIdentity(
    @SerialName("asin") val asin: String? = null,
    /**
     * Canonical v1 chapter-snapshot fingerprint: `sha256Hex(chapters.joinToString("|") {
     * "${it.title.trim().lowercase()}:${it.durationMs / 5000}" })` — title text (trimmed,
     * lowercased) plus each chapter's duration bucketed to 5-second resolution, so minor
     * re-encodes that shift chapter boundaries by a few hundred milliseconds still match.
     * This formula is the identity contract other tracks/tools inherit — changing it
     * invalidates every fingerprint already written into the wild.
     */
    @SerialName("chapterFingerprint") val chapterFingerprint: String? = null,
    /** `"<title> / <primary author>"`, the last-resort fuzzy-match key. */
    @SerialName("titleAuthor") val titleAuthor: String? = null,
)

/**
 * The user-curated metadata fields — the resolved values, not provenance (provenance lives
 * in [ListenUpSidecar.fieldProvenance]).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SidecarCuratedMetadata(
    @SerialName("title") val title: String? = null,
    @SerialName("subtitle") val subtitle: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("contributors") val contributors: List<SidecarContributor> = [],
    @SerialName("series") val series: List<SidecarSeriesEntry> = [],
    @SerialName("genres") val genres: List<String> = [],
    @SerialName("tags") val tags: List<String> = [],
    /**
     * Whether AI reads the book. False only where somebody said so by hand and named no narrator; left out where the
     * narrators say it all, so the files of books that never met this field stay as they are.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("narratedByAi")
    val narratedByAi: Boolean? = null,
)

/** One contributor credit — mirrors [com.calypsan.listenup.api.sync.BookContributorPayload]'s name+role. */
@Serializable
data class SidecarContributor(
    @SerialName("name") val name: String,
    @SerialName("role") val role: String,
)

/**
 * One series membership. [sequence] is a free-form string (e.g. `"1.5"`), mirroring
 * [com.calypsan.listenup.api.sync.BookSeriesPayload.sequence].
 */
@Serializable
data class SidecarSeriesEntry(
    @SerialName("name") val name: String,
    @SerialName("sequence") val sequence: String? = null,
)

/**
 * The book's hand-edited chapter set. Present only when the book's
 * [com.calypsan.listenup.api.sync.ChapterSource] is `USER` — scanner-derived chapters are
 * re-derived from the files on every scan and never written here.
 */
@Serializable
data class SidecarChapters(
    /** Always `"USER"` today — a literal string (not the enum) so the disk format never depends on enum ordinals. */
    @SerialName("source") val source: String,
    @SerialName("entries") val entries: List<SidecarChapter>,
    /**
     * The book's own name for its outer grouping tier ("Book", "Volume"), or null when unnamed.
     * Lives beside the entries because it names the structure they describe — a tier vocabulary
     * without the chapters it groups would restore into nothing.
     */
    @SerialName("bookTierLabel") val bookTierLabel: String? = null,
    /** The book's own name for its inner grouping tier ("Part", "Sequence"), or null when unnamed. */
    @SerialName("partTierLabel") val partTierLabel: String? = null,
)

/** One user-edited chapter: a title, its start offset from the start of the book, and any group it opens. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SidecarChapter(
    @SerialName("title") val title: String,
    @SerialName("startMs") val startMs: Long,
    /** The name of the Part this chapter opens, or null. */
    @SerialName("partTitle") val partTitle: String? = null,
    /** The name of the Book this chapter opens, or null. */
    @SerialName("bookTitle") val bookTitle: String? = null,
    /**
     * "MERGED" when the chapter was chosen by hand to be its part's header, "SEPARATE" when it was chosen to stay a
     * chapter. Left out while nobody has chosen, so the files of books without a choice stay as they are.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("partOpening") val partOpening: String? = null,
)
