package com.calypsan.listenup.api.sync

import com.calypsan.listenup.api.dto.match.ExternalRef
import com.calypsan.listenup.api.dto.match.LastMatch
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldProvenanceMapSerializer
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Fat-snapshot wire DTO for a single book and all of its child rows
 * (contributors, series memberships, chapters, audio files).
 *
 * One payload carries the whole aggregate — clients don't issue follow-up
 * fetches per child. Implements [Tombstoned] so the substrate's soft-delete
 * routing applies uniformly.
 *
 * Wire-stable: `@SerialName("BookSyncPayload")` is the polymorphic discriminator
 * used by firehose events and catch-up pages. Field renames break wire compatibility;
 * additions are forward-compatible thanks to `contractJson { ignoreUnknownKeys = true }`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("BookSyncPayload")
data class BookSyncPayload(
    override val id: String,
    /** The library this book belongs to. */
    val libraryId: LibraryId,
    /** The folder within [libraryId] where this book's files were discovered. */
    val folderId: FolderId,
    val title: String,
    val sortTitle: String?,
    val subtitle: String?,
    val description: String?,
    val publishYear: Int?,
    val publisher: String?,
    val language: String?,
    val isbn: String?,
    val asin: String?,
    val abridged: Boolean,
    val explicit: Boolean,
    val hasScanWarning: Boolean = false,
    val totalDuration: Long,
    val cover: CoverPayload?,
    val rootRelPath: String,
    val inode: Long?,
    val scannedAt: Long,
    val contributors: List<BookContributorPayload>,
    val series: List<BookSeriesPayload>,
    @SerialName("genres") val genres: List<BookGenrePayload> = [],
    val audioFiles: List<BookAudioFilePayload>,
    val documents: List<BookDocumentPayload> = [],
    val chapters: List<BookChapterPayload>,
    /**
     * Provenance of [chapters]; [ChapterSource.USER] is rescan-protected. Defaults to EMBEDDED for forward-compat.
     * Always encoded, so an app built before this default existed still finds the key.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val chapterSource: ChapterSource = ChapterSource.EMBEDDED,
    /**
     * The book's own name for its OUTER chapter-grouping tier — "Book", "Volume", whatever this
     * work calls it. Pairs with the per-chapter [BookChapterPayload.bookTitle], which names the
     * individual groups. Null means the tier is unnamed: the UI shows each group's own title with
     * no type chip rather than inventing a word the author never used. Defaults to null so a
     * payload from a server that predates tiers still decodes.
     */
    @SerialName("bookTierLabel") val bookTierLabel: String? = null,
    /**
     * The book's own name for its INNER chapter-grouping tier — "Part", "Sequence". Pairs with
     * [BookChapterPayload.partTitle]. Same null semantics as [bookTierLabel].
     */
    @SerialName("partTierLabel") val partTierLabel: String? = null,
    /**
     * Per-field provenance — the authority that wrote each metadata field's current value, keyed by
     * [BookField]. Governs rescan safety via the tier rule: a write may replace a field iff its tier
     * is `>=` the stored provenance's tier (scan `0` < enrichment `1` < user `2`). A scanner-produced
     * payload carries scan-tier entries for the fields it derived; the edit API stamps
     * [com.calypsan.listenup.api.metadata.FieldSourceKind.USER]; a provider apply stamps
     * [com.calypsan.listenup.api.metadata.FieldSourceKind.ENRICHMENT]. The persisted map is the
     * per-field max-tier union — sticky, so a rescan never demotes an enriched/edited field. Defaults
     * to empty for forward-compat. Chapters and covers carry their own provenance
     * ([ChapterSource.USER] / [CoverSource.UPLOADED]) and are not keyed here.
     */
    @Serializable(with = FieldProvenanceMapSerializer::class)
    val fieldProvenance: Map<BookField, FieldProvenance> = emptyMap(),
    /** Server-scanned loudness-tag gain in dB; null when the file carries no gain tag. */
    @SerialName("normalizationGainDb") val normalizationGainDb: Float? = null,
    override val revision: Long,
    val updatedAt: Long,
    val createdAt: Long,
    override val deletedAt: Long?,
    /**
     * Every catalogue that knows this book, one ref per provider. The `audible` ref always mirrors [asin]:
     * the server reconciles it on every write, so an older client editing [asin] moves it too.
     */
    @SerialName("externalRefs") val externalRefs: List<ExternalRef> = [],
    /**
     * The full release date (ISO `yyyy-mm-dd`) when a catalogue supplied one. Its year always equals
     * [publishYear]; a write that changes the year without a date clears it. Clients display the year only.
     */
    @SerialName("releaseDate") val releaseDate: String? = null,
    /**
     * The book's live metadata match, when one can still be undone: the server fills it from the match receipt.
     * Clients show "Undo last match" only while [LastMatch.revision] equals [revision].
     */
    @SerialName("lastMatch") val lastMatch: LastMatch? = null,
    /**
     * Whether AI reads this book. Then [contributors] holds no narrator: a book is read by people or by AI, never
     * both. Its provenance is [BookField.NARRATORS]'s. False from a server that predates it.
     */
    @SerialName("narratedByAi") val narratedByAi: Boolean = false,
) : SyncPayload

/**
 * Contributor credit on a book — author, narrator, translator, etc.
 *
 * `id` resolves to a server-side `ContributorTable` row; `creditedAs` allows
 * one-off display variants ("J.K. Rowling writing as Robert Galbraith") without
 * forking the contributor identity.
 */
@Serializable
@SerialName("BookContributorPayload")
data class BookContributorPayload(
    val id: String,
    val name: String,
    val sortName: String?,
    val role: String,
    val creditedAs: String?,
)

/**
 * Series membership for a book — at most one row per series per book.
 *
 * [sequence] is a number, not the free-form string it used to be. Every consumer already treated it
 * as one — the write side takes a `Double?` ([com.calypsan.listenup.api.dto.BookSeriesInput.position]),
 * and the client parsed the string back to a float to sort the library, to answer voice queries, and
 * to save an edit. A string that is cast at every use is not a string; it is a number wearing a
 * costume, and the costume cost real correctness: the client ordered series lexicographically, so
 * book 10 sorted before book 2, and saving an edit ran the value through `toDoubleOrNull()`, silently
 * discarding anything that did not parse.
 *
 * Free-form text still exists — it just lives at the ingest edge, where it belongs.
 * [com.calypsan.listenup.domain.embeddedmeta.SeriesEntry] and
 * [com.calypsan.listenup.api.dto.scanner.SeriesEntry] stay `String?` because they carry what a file's
 * tags or a metadata provider literally said. That text is parsed to a number exactly once, when the
 * membership is persisted. Half-numbered entries ("1.5") are why this is `Double` and not `Int`.
 */
@Serializable
@SerialName("BookSeriesPayload")
data class BookSeriesPayload(
    val id: String,
    val name: String,
    @Serializable(with = SeriesSequenceSerializer::class)
    val sequence: Double?,
)

/**
 * One audio file on disk that contributes to a book's playback.
 *
 * `index` mirrors the on-disk order so multi-file books play correctly.
 * `filename` is the book-root-relative path: a plain name (`01.mp3`), or one with its
 * disc folder (`CD1/01.mp3`). Clients display it whole, since discs repeat leaf names.
 * `format` and `codec` are informational source-file metadata surfaced to the
 * playback pipeline. The optional audio-stream fields (`codecProfile`, `spatial`,
 * `bitrate`, `sampleRate`, `channels`) default to null for back-compat with
 * payloads produced by older server versions.
 */
@Serializable
@SerialName("BookAudioFilePayload")
data class BookAudioFilePayload(
    val id: String,
    val index: Int,
    val filename: String,
    val format: String,
    val codec: String,
    val duration: Long,
    val size: Long,
    /** AAC profile token (`lc`/`he`/`hev2`/`xhe`); null for non-AAC or when undetermined. */
    val codecProfile: String? = null,
    /** Spatial-audio marker (e.g. `atmos`); null when not spatial. */
    val spatial: String? = null,
    /** Average bitrate in bits/sec; null when undetermined. */
    val bitrate: Int? = null,
    /** Sample rate in Hz; null when undetermined. */
    val sampleRate: Int? = null,
    /** Channel count; null when undetermined. */
    val channels: Int? = null,
)

/**
 * A supplementary document (ebook) that ships with a book — served at
 * `GET /books/{bookId}/documents/{id}`.
 *
 * `filename` is the book-root-relative path; clients display its basename.
 * `format` is the file extension in lowercase (e.g. "pdf", "epub").
 * `hash` is the SHA-256 hex digest of the file contents, used for cache-busting
 * and integrity checks.
 */
@Serializable
@SerialName("BookDocumentPayload")
data class BookDocumentPayload(
    val id: String,
    val index: Int,
    val filename: String,
    val format: String,
    val size: Long,
    val hash: String,
)

/**
 * One chapter inside a book.
 *
 * `startTime` is offset from the start of the book (not the start of any
 * individual audio file). `duration` lets clients render progress bars without
 * computing the next chapter's `startTime`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("BookChapterPayload")
data class BookChapterPayload(
    val id: String,
    val title: String,
    val duration: Long,
    val startTime: Long,
    /**
     * The name of the Part this chapter OPENS, or null when it opens none. A header, not a
     * membership pointer: grouping is derived by reading the ordered list and starting a new group
     * wherever a title appears, so nothing has to be renumbered when a chapter moves. Free text —
     * the server never synthesizes it.
     */
    @SerialName("partTitle") val partTitle: String? = null,
    /** The name of the Book this chapter OPENS, or null. May co-occur with [partTitle]. */
    @SerialName("bookTitle") val bookTitle: String? = null,
    /**
     * How this chapter is shown when it opens a part. Left out while nobody has chosen, as for nearly every chapter
     * of a library; no app ever required the key.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("partOpening") val partOpening: PartOpening = PartOpening.AUTOMATIC,
)

/**
 * Cover semantics on the wire — source + content hash.
 *
 * The URL is constructed client-side from the server base URL + book ID + hash.
 * This keeps the wire portable across server URL changes (mDNS local vs
 * remote, port changes, container migrations) and bakes cache-busting into the
 * resource address: different `hash` → different URL → image loader fetches
 * fresh bytes naturally.
 */
@Serializable
@SerialName("CoverPayload")
data class CoverPayload(
    /**
     * Where the bytes live on the server, or `null` when the server named a source this build does
     * not know (an additive [CoverSource] member on a newer server). Clients render every source
     * identically via the cover route, so a null source costs nothing but a diagnostic label — and
     * [CoverSource] has no honest catch-all member to fall back to instead.
     */
    @SerialName("source") val source: CoverSource? = null,
    val hash: String,
)

/**
 * Where a book's chapter set came from — the provenance that makes user edits
 * rescan-safe.
 *
 * [EMBEDDED] chapters were parsed from audio-file metadata at scan time.
 * [AUDNEXUS] chapters were looked up from Audible/Audnexus.
 * [USER] chapters were hand-edited in the chapter editor. A book whose source is
 * [USER] is never overwritten by a rescan — the scanner preserves the existing
 * chapter set. Re-import is an explicit user action.
 */
@Serializable
enum class ChapterSource {
    EMBEDDED,
    AUDNEXUS,
    USER,
}

/**
 * Where the cover bytes live on the server.
 *
 * [FILESYSTEM] covers are standalone image files in the book's folder.
 * [EMBEDDED] covers are artwork embedded inside an audio file.
 * [UPLOADED] covers are user-supplied custom images uploaded via the API.
 * [ENRICHED] covers are auto-downloaded from a metadata provider.
 * Clients render all sources identically via the `/api/v1/books/{id}/cover`
 * route — the server resolves the source transparently.
 */
@Serializable
enum class CoverSource {
    FILESYSTEM,
    EMBEDDED,
    UPLOADED,
    ENRICHED,
}
