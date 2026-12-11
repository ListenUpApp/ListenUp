package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.scanner.AnalyzedBook
import com.calypsan.listenup.api.dto.scanner.CandidateBook
import com.calypsan.listenup.api.dto.scanner.FileEntry
import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.api.dto.scanner.SeriesEntry
import com.calypsan.listenup.api.dto.scanner.TrackEntry
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.domain.embeddedmeta.AudioFormat
import com.calypsan.listenup.domain.embeddedmeta.AudioStreamInfo
import com.calypsan.listenup.domain.embeddedmeta.AudioTags
import com.calypsan.listenup.domain.embeddedmeta.Chapter
import com.calypsan.listenup.domain.embeddedmeta.ChapterSource
import com.calypsan.listenup.domain.embeddedmeta.EmbeddedAudioMetadata
import com.calypsan.listenup.server.testing.FixedClock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Instant

/**
 * Unit tests for the pure-function [AnalyzedBookMapper]. No database, no Koin —
 * just shape preservation across the AnalyzedBook → BookSyncPayload mapping that
 * was previously inline in [BookRepository.upsertFromAnalyzed].
 *
 * The repository's [BookRepositoryUpsertTest] / [BookRepositoryResolveTest]
 * exercise the same mapper indirectly through real DB writes; these tests pin
 * the construction logic where it lives now.
 */
class AnalyzedBookMapperTest :
    FunSpec({

        val fixedNow = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        val mapper = AnalyzedBookMapper(clock = FixedClock(fixedNow))

        test("should populate identity and defaults when AnalyzedBook is minimal") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/minimal",
                            isFile = false,
                            files = [],
                        ),
                    title = "Minimal Book",
                )

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-minimal"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )

            payload.id shouldBe "b-minimal"
            payload.libraryId shouldBe LibraryId("lib-1")
            payload.folderId shouldBe FolderId("folder-1")
            payload.title shouldBe "Minimal Book"
            payload.sortTitle shouldBe "Minimal Book"
            payload.subtitle shouldBe null
            payload.description shouldBe null
            payload.publishYear shouldBe null
            payload.abridged shouldBe false
            payload.explicit shouldBe false
            payload.hasScanWarning shouldBe false
            payload.totalDuration shouldBe 0L
            payload.cover shouldBe null
            payload.rootRelPath shouldBe "books/minimal"
            payload.inode shouldBe null
            payload.scannedAt shouldBe fixedNow.toEpochMilliseconds()
            payload.contributors shouldBe []
            payload.series shouldBe []
            payload.audioFiles shouldBe []
            payload.chapters shouldBe []
            payload.revision shouldBe 0L
            payload.updatedAt shouldBe 0L
            payload.createdAt shouldBe 0L
            payload.deletedAt shouldBe null
        }

        test("should carry normalizationGainDb from AnalyzedBook onto the payload") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/gain",
                            isFile = false,
                            files = [],
                        ),
                    title = "Gain Book",
                    normalizationGainDb = -6.48f,
                )

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-gain"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )

            payload.normalizationGainDb shouldBe -6.48f
        }

        test("should reflect the resolved contributor list when AnalyzedBook has one contributor") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/sanderson",
                            isFile = false,
                            files = [],
                        ),
                    title = "Way of Kings",
                    authors = ["Brandon Sanderson"],
                )

            // Caller-supplied resolved list — mimics what BookRepository overlays
            // after resolving names through ContributorRepository.
            val resolvedContributors =
                [
                    BookContributorPayload(
                        id = "contributor-1",
                        name = "Brandon Sanderson",
                        sortName = null,
                        role = "author",
                        creditedAs = null,
                    ),
                ]

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-sanderson"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = resolvedContributors,
                    resolvedSeries = [],
                )

            payload.contributors shouldBe resolvedContributors
        }

        test("should tag authors and narrators with correct roles when contributors list is non-empty") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/x",
                            isFile = false,
                            files = [],
                        ),
                    title = "X",
                    authors = ["Author One", "Author Two"],
                    narrators = ["Narrator One"],
                )

            mapper.buildContributors(analyzed) shouldBe
                [
                    BookContributorPayload(
                        id = "",
                        name = "Author One",
                        sortName = "One, Author",
                        role = "author",
                        creditedAs = null,
                    ),
                    BookContributorPayload(
                        id = "",
                        name = "Author Two",
                        sortName = "Two, Author",
                        role = "author",
                        creditedAs = null,
                    ),
                    BookContributorPayload(
                        id = "",
                        name = "Narrator One",
                        sortName = "One, Narrator",
                        role = "narrator",
                        creditedAs = null,
                    ),
                ]
        }

        test("buildContributors splits multi-person strings and extracts roles") {
            val analyzed =
                analyzedBook(
                    authors = ["Stephen King; Joe Hill - Introduction"],
                    narrators = ["Michael Kramer; Kate Reading"],
                )

            val contributors = mapper.buildContributors(analyzed)

            contributors.map { it.name to it.role } shouldBe
                [
                    "Stephen King" to "author",
                    "Joe Hill" to "introduction",
                    "Michael Kramer" to "narrator",
                    "Kate Reading" to "narrator",
                ]
        }

        test("buildContributors keeps a person credited as both author and narrator as two rows") {
            val analyzed = analyzedBook(authors = ["Brandon Sanderson"], narrators = ["Brandon Sanderson"])

            mapper.buildContributors(analyzed).map { it.name to it.role } shouldBe
                ["Brandon Sanderson" to "author", "Brandon Sanderson" to "narrator"]
        }

        test("buildContributors de-dupes an identical name and role") {
            val analyzed = analyzedBook(authors = ["Stephen King, Stephen King"])

            mapper.buildContributors(analyzed).map { it.name to it.role } shouldBe
                ["Stephen King" to "author"]
        }

        test("contributor sortName uses embedded authorsSort zipped by index") {
            val a = analyzedBook(authors = ["Brandon Sanderson"], authorsSort = "Sanderson, Brandon")
            val c = mapper.buildContributors(a).single()
            c.name shouldBe "Brandon Sanderson"
            c.sortName shouldBe "Sanderson, Brandon"
        }

        test("contributor sortName falls back to derivation when no tag") {
            val c = mapper.buildContributors(analyzedBook(authors = ["Brandon Sanderson"])).single()
            c.sortName shouldBe "Sanderson, Brandon"
        }

        test("count mismatch between authors and authorsSort falls back to derivation for all") {
            val a =
                analyzedBook(
                    authors = ["Brandon Sanderson", "Stephen King"],
                    authorsSort = "Sanderson, Brandon",
                )
            mapper.buildContributors(a).map { it.sortName } shouldBe ["Sanderson, Brandon", "King, Stephen"]
        }

        test("narrators get derived sortName") {
            val c =
                mapper
                    .buildContributors(analyzedBook(narrators = ["Kate Reading"]))
                    .single { it.role == "narrator" }
            c.sortName shouldBe "Reading, Kate"
        }

        test("should map series entries to payloads with blank ids") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/x",
                            isFile = false,
                            files = [],
                        ),
                    title = "X",
                    series = [SeriesEntry(name = "Stormlight Archive", sequence = "1")],
                )

            mapper.buildSeries(analyzed) shouldBe
                [
                    BookSeriesPayload(id = "", name = "Stormlight Archive", sequence = 1.0),
                ]
        }

        test("should assign each track its own duration and sum them for the book total when multiple tracks are present") {
            val firstFile =
                FileEntry(
                    relPath = "books/x/01.m4b",
                    name = "01.m4b",
                    ext = "m4b",
                    size = 1024L,
                    mtimeMs = 0L,
                    inode = 42L,
                    fileType = FileType.AUDIO,
                )
            val secondFile =
                FileEntry(
                    relPath = "books/x/02.m4b",
                    name = "02.m4b",
                    ext = "m4b",
                    size = 2048L,
                    mtimeMs = 0L,
                    inode = 43L,
                    fileType = FileType.AUDIO,
                )
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/x",
                            isFile = false,
                            files = [firstFile, secondFile],
                        ),
                    title = "X",
                    tracks =
                        [
                            TrackEntry(file = firstFile, durationMs = 12_345L),
                            TrackEntry(file = secondFile, durationMs = 67_890L),
                        ],
                    // Primary-only embedded duration is no longer the source of truth for a
                    // multi-file book; per-track durations are.
                    embedded = embeddedMeta(durationMs = 12_345L),
                )

            val audioFiles = mapper.buildAudioFiles(analyzed)
            audioFiles.size shouldBe 2
            audioFiles[0].index shouldBe 0
            audioFiles[0].filename shouldBe "01.m4b"
            audioFiles[0].format shouldBe "m4b"
            audioFiles[0].codec shouldBe ""
            audioFiles[0].duration shouldBe 12_345L
            audioFiles[0].size shouldBe 1024L
            audioFiles[1].index shouldBe 1
            audioFiles[1].filename shouldBe "02.m4b"
            audioFiles[1].duration shouldBe 67_890L
            audioFiles[1].size shouldBe 2048L

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-x"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )
            payload.totalDuration shouldBe 12_345L + 67_890L
        }

        test("should compute chapter duration as end minus start") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/x",
                            isFile = false,
                            files = [],
                        ),
                    title = "X",
                    chapters =
                        [
                            Chapter(index = 1, title = "Prologue", startMs = 0L, endMs = 60_000L),
                            Chapter(index = 2, title = "Chapter 1", startMs = 60_000L, endMs = 180_000L),
                        ],
                )

            val chapters = mapper.buildChapters(analyzed)
            chapters.size shouldBe 2
            chapters[0].title shouldBe "Prologue"
            chapters[0].startTime shouldBe 0L
            chapters[0].duration shouldBe 60_000L
            chapters[1].title shouldBe "Chapter 1"
            chapters[1].startTime shouldBe 60_000L
            chapters[1].duration shouldBe 120_000L
        }

        test("sortTitle strips a leading article when no embedded sort tag") {
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/hobbit",
                            isFile = false,
                            files = [],
                        ),
                    title = "The Hobbit",
                )

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-hobbit"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )

            payload.sortTitle shouldBe "Hobbit"
        }

        test("embedded titleSort tag wins over article stripping") {
            val file =
                FileEntry(
                    relPath = "books/hobbit/01.m4b",
                    name = "01.m4b",
                    ext = "m4b",
                    size = 1024L,
                    mtimeMs = 0L,
                    inode = 1L,
                    fileType = FileType.AUDIO,
                )
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/hobbit",
                            isFile = false,
                            files = [file],
                        ),
                    title = "The Hobbit",
                    tracks = [TrackEntry(file = file)],
                    embedded = embeddedMeta(durationMs = 1_000L, titleSort = "Hobbit, The"),
                )

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-hobbit"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )

            payload.sortTitle shouldBe "Hobbit, The"
        }

        test("should carry inode from the first track file") {
            val file =
                FileEntry(
                    relPath = "books/x/01.m4b",
                    name = "01.m4b",
                    ext = "m4b",
                    size = 1024L,
                    mtimeMs = 0L,
                    inode = 999L,
                    fileType = FileType.AUDIO,
                )
            val analyzed =
                AnalyzedBook(
                    candidate =
                        CandidateBook(
                            rootRelPath = "books/x",
                            isFile = false,
                            files = [file],
                        ),
                    title = "X",
                    tracks = [TrackEntry(file = file)],
                    embedded = embeddedMeta(durationMs = 7_777L),
                    hasScanWarning = true,
                )

            val payload =
                mapper.toBookSyncPayload(
                    bookId = BookId("b-1"),
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    analyzed = analyzed,
                    resolvedContributors = [],
                    resolvedSeries = [],
                )

            payload.inode shouldBe 999L
            payload.totalDuration shouldBe 7_777L
            payload.hasScanWarning shouldBe true
        }

        test("primary audio file carries embedded audioStream; secondary files do not") {
            val f0 =
                FileEntry(
                    relPath = "b/01.m4b",
                    name = "01.m4b",
                    ext = "m4b",
                    size = 1024L,
                    mtimeMs = 0L,
                    inode = 1L,
                    fileType = FileType.AUDIO,
                )
            val f1 =
                FileEntry(
                    relPath = "b/02.m4b",
                    name = "02.m4b",
                    ext = "m4b",
                    size = 2048L,
                    mtimeMs = 0L,
                    inode = 2L,
                    fileType = FileType.AUDIO,
                )
            val analyzed =
                AnalyzedBook(
                    candidate = CandidateBook(rootRelPath = "b", isFile = false, files = [f0, f1]),
                    title = "B",
                    tracks = [TrackEntry(file = f0), TrackEntry(file = f1)],
                    embedded =
                        embeddedMeta(durationMs = 100L).copy(
                            audioStream =
                                AudioStreamInfo(
                                    codec = "ac4",
                                    codecProfile = null,
                                    spatial = "atmos",
                                    bitrate = 320000,
                                    sampleRate = 48000,
                                    channels = 2,
                                ),
                        ),
                )

            val audioFiles = mapper.buildAudioFiles(analyzed)

            audioFiles[0].codec shouldBe "ac4"
            audioFiles[0].spatial shouldBe "atmos"
            audioFiles[0].bitrate shouldBe 320000
            audioFiles[0].sampleRate shouldBe 48000
            audioFiles[0].channels shouldBe 2
            audioFiles[1].codec shouldBe ""
            audioFiles[1].spatial shouldBe null
            audioFiles[1].bitrate shouldBe null
        }
    })

private fun analyzedBook(
    authors: List<String> = [],
    narrators: List<String> = [],
    authorsSort: String? = null,
): AnalyzedBook =
    AnalyzedBook(
        candidate =
            CandidateBook(
                rootRelPath = "books/x",
                isFile = false,
                files = [],
            ),
        title = "X",
        authors = authors,
        narrators = narrators,
        embedded = authorsSort?.let { embeddedMeta(durationMs = 0L, authorsSort = it) },
    )

private fun embeddedMeta(
    durationMs: Long,
    titleSort: String? = null,
    authorsSort: String? = null,
): EmbeddedAudioMetadata =
    EmbeddedAudioMetadata(
        format = AudioFormat.Mp3,
        durationMs = durationMs,
        tags =
            AudioTags(
                title = null,
                subtitle = null,
                authors = [],
                narrators = [],
                series = [],
                genres = [],
                description = null,
                publisher = null,
                publishedYear = null,
                asin = null,
                isbn = null,
                language = null,
                trackNumber = null,
                discNumber = null,
                custom = emptyMap(),
                titleSort = titleSort,
                authorsSort = authorsSort,
            ),
        chapters = [],
        chaptersSource = ChapterSource.None,
        artwork = null,
    )
