package com.calypsan.listenup.server.scanner.pipeline

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.scanner.AnalyzedBook
import com.calypsan.listenup.api.dto.scanner.CandidateBook
import com.calypsan.listenup.api.dto.scanner.FileEntry
import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.api.dto.scanner.SidecarCurationChapter
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.server.embeddedmeta.AudioFormatDetector
import com.calypsan.listenup.server.embeddedmeta.EmbeddedMetadataParser
import com.calypsan.listenup.server.io.hashBytesSha256
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.metadata.AbsMetadataReader
import com.calypsan.listenup.server.scanner.sidecar.ListenUpSidecarReader
import com.calypsan.listenup.server.sidecar.ListenUpSidecar
import com.calypsan.listenup.server.sidecar.SidecarChapter
import com.calypsan.listenup.server.sidecar.SidecarChapters
import com.calypsan.listenup.server.sidecar.SidecarContributor
import com.calypsan.listenup.server.sidecar.SidecarCuratedMetadata
import com.calypsan.listenup.server.sidecar.SidecarIdentity
import com.calypsan.listenup.server.sidecar.SidecarJson
import com.calypsan.listenup.server.sidecar.SidecarWriteStateRepository
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import kotlin.io.path.div
import kotlin.io.path.writeBytes
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path

/**
 * Analyzer integration for the `listenup.json` top-precedence slot: an External sidecar's
 * fields beat every other source (including `metadata.json`), a SelfWritten sidecar leaves
 * the compose result identical to no-sidecar, and External curation (provenance + USER
 * chapters) rides out on [AnalyzedBook.sidecarCuration].
 */
class AnalyzerListenUpSidecarTest :
    FunSpec({

        val metadataReader = AbsMetadataReader(contractJson)
        val emptyParser = EmbeddedMetadataParser(detector = AudioFormatDetector(), parsers = [])

        fun curatedSidecar(
            title: String,
            fieldProvenance: Map<String, FieldProvenance> = mapOf("TITLE" to FieldProvenance(FieldSourceKind.USER)),
            chapters: SidecarChapters? = null,
        ): ListenUpSidecar =
            ListenUpSidecar(
                identity = SidecarIdentity(titleAuthor = "$title / Author"),
                metadata = SidecarCuratedMetadata(title = title, tags = ["restored-tag"]),
                fieldProvenance = fieldProvenance,
                chapters = chapters,
            )

        test("an External listenup.json title beats a conflicting metadata.json title") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                        metadataJson("""{"title":"ABS Title"}""")
                    }
                }.use { fixture ->
                    runTest {
                        val bookDir = fixture.root / "Author/My Book"
                        (bookDir / "listenup.json").writeBytes(SidecarJson.serialize(curatedSidecar("Curated Title")))
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        book.title shouldBe "Curated Title"
                        book.tags shouldContainExactly ["restored-tag"]
                        val curation = book.sidecarCuration
                        curation.shouldNotBeNull()
                        curation.fieldProvenance shouldBe
                            mapOf(BookField.TITLE to FieldProvenance(FieldSourceKind.USER))
                        curation.userChapters.shouldBeNull()
                    }
                }
            }
        }

        test("a listenup.json that says who reads the book beats the narrators in other files, either way") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                        metadataJson("""{"title":"My Book","narrators":["Nora Vale"]}""")
                    }
                }.use { fixture ->
                    runTest {
                        val sidecarFile = fixture.root / "Author/My Book" / "listenup.json"
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        suspend fun narration(
                            narratedByAi: Boolean?,
                            vararg narrators: String,
                        ): Pair<Boolean?, List<String>> {
                            val metadata =
                                SidecarCuratedMetadata(
                                    title = "My Book",
                                    contributors = narrators.map { SidecarContributor(name = it, role = "narrator") },
                                    narratedByAi = narratedByAi,
                                )
                            val sidecar = curatedSidecar("My Book").copy(metadata = metadata)
                            sidecarFile.writeBytes(SidecarJson.serialize(sidecar))
                            return analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)
                                .run { this.narratedByAi to this.narrators }
                        }

                        narration(narratedByAi = true) shouldBe (true to [])
                        narration(narratedByAi = false) shouldBe (false to [])
                        narration(narratedByAi = null, "Theo Marsh") shouldBe (null to ["Theo Marsh"])
                        narration(narratedByAi = null) shouldBe (null to ["Nora Vale"])
                        // Both, in a file somebody edited: a book is read by people or by AI, never both.
                        narration(narratedByAi = true, "Theo Marsh") shouldBe (true to [])
                    }
                }
            }
        }

        test("an unknown fieldProvenance key is dropped, never fatal — a newer writer's field") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                    }
                }.use { fixture ->
                    runTest {
                        val bookDir = fixture.root / "Author/My Book"
                        val sidecar =
                            curatedSidecar(
                                title = "Curated Title",
                                fieldProvenance =
                                    mapOf(
                                        "TITLE" to FieldProvenance(FieldSourceKind.USER, at = 9L),
                                        "SOMETHING_FROM_THE_FUTURE" to FieldProvenance(FieldSourceKind.USER),
                                    ),
                            )
                        (bookDir / "listenup.json").writeBytes(SidecarJson.serialize(sidecar))
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        // The scan still succeeds and the known field survives with its recorded stamp.
                        book.title shouldBe "Curated Title"
                        val curation = book.sidecarCuration
                        curation.shouldNotBeNull()
                        curation.fieldProvenance shouldBe
                            mapOf(BookField.TITLE to FieldProvenance(FieldSourceKind.USER, at = 9L))
                    }
                }
            }
        }

        test("a restored field's provider and timestamp reach the analyzed book's provenance") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                    }
                }.use { fixture ->
                    runTest {
                        val bookDir = fixture.root / "Author/My Book"
                        val enriched =
                            FieldProvenance(FieldSourceKind.ENRICHMENT, provider = "audible", at = 1_700_000_000_000L)
                        val sidecar =
                            ListenUpSidecar(
                                identity = SidecarIdentity(titleAuthor = "Curated Title / Author"),
                                metadata =
                                    SidecarCuratedMetadata(
                                        title = "Curated Title",
                                        description = "An enriched blurb.",
                                    ),
                                fieldProvenance = mapOf("DESCRIPTION" to enriched),
                            )
                        (bookDir / "listenup.json").writeBytes(SidecarJson.serialize(sidecar))
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        book.description shouldBe "An enriched blurb."
                        // Not a flattened USER stamp: provider and timestamp survive the restore.
                        book.fieldProvenance[BookField.DESCRIPTION] shouldBe enriched
                        // A field the sidecar carries with no recorded provenance reads as a user edit.
                        book.fieldProvenance[BookField.TITLE] shouldBe FieldProvenance(FieldSourceKind.USER)
                    }
                }
            }
        }

        test("a SelfWritten listenup.json leaves the result identical to no-sidecar") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                        metadataJson("""{"title":"ABS Title"}""")
                    }
                }.use { fixture ->
                    runTest {
                        sql.seedTestLibraryAndFolder()
                        sql.seedTestBook(bookId = "book1")
                        val bookDir = fixture.root / "Author/My Book"
                        val bytes = SidecarJson.serialize(curatedSidecar("Curated Title"))
                        (bookDir / "listenup.json").writeBytes(bytes)
                        val writeState = SidecarWriteStateRepository(sql)
                        writeState.save("book1", hashBytesSha256(bytes), writtenAtMs = 1L)
                        val reader = ListenUpSidecarReader(writeState)

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        book.title shouldBe "ABS Title"
                        book.sidecarCuration.shouldBeNull()
                    }
                }
            }
        }

        test("External USER chapters ride out on sidecarCuration.userChapters") {
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                    }
                }.use { fixture ->
                    runTest {
                        val bookDir = fixture.root / "Author/My Book"
                        val sidecar =
                            curatedSidecar(
                                title = "Curated Title",
                                chapters =
                                    SidecarChapters(
                                        source = "USER",
                                        entries =
                                            [
                                                SidecarChapter(title = "Prelude", startMs = 0L),
                                                SidecarChapter(title = "Chapter One", startMs = 90_000L),
                                            ],
                                    ),
                            )
                        (bookDir / "listenup.json").writeBytes(SidecarJson.serialize(sidecar))
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        val curation = book.sidecarCuration
                        curation.shouldNotBeNull()
                        curation.userChapters shouldBe
                            [
                                SidecarCurationChapter(title = "Prelude", startMs = 0L),
                                SidecarCurationChapter(title = "Chapter One", startMs = 90_000L),
                            ]
                    }
                }
            }
        }

        test("a hand-edited sidecar's blank section names read back as unnamed, not as empty groups") {
            // Unlike the RPC path — where ChapterInput refuses a blank outright — this is a file
            // anyone may open in a text editor. Rejecting the book over one empty string would
            // discard the rest of its curation, so the reader normalizes instead.
            withSqlDatabase {
                audioLibrary {
                    book("Author/My Book") {
                        audio("01.mp3")
                    }
                }.use { fixture ->
                    runTest {
                        val bookDir = fixture.root / "Author/My Book"
                        val sidecar =
                            curatedSidecar(
                                title = "Curated Title",
                                chapters =
                                    SidecarChapters(
                                        source = "USER",
                                        entries =
                                            [
                                                SidecarChapter(
                                                    title = "Prelude",
                                                    startMs = 0L,
                                                    partTitle = "   ",
                                                    bookTitle = "Book One",
                                                    partOpening = "folded",
                                                ),
                                                SidecarChapter(
                                                    title = "Harbour",
                                                    startMs = 1L,
                                                    partTitle = "Part One",
                                                    partOpening = "merged",
                                                ),
                                            ],
                                        bookTierLabel = "",
                                        partTierLabel = "Sequence",
                                    ),
                            )
                        (bookDir / "listenup.json").writeBytes(SidecarJson.serialize(sidecar))
                        val reader = ListenUpSidecarReader(SidecarWriteStateRepository(sql))

                        val book = analyze(fixture.root.toString(), "Author/My Book", metadataReader, emptyParser, reader)

                        val curation = book.sidecarCuration
                        curation.shouldNotBeNull()
                        val userChapter = curation.userChapters.shouldNotBeNull().first()
                        userChapter.partTitle shouldBe null
                        userChapter.bookTitle shouldBe "Book One"
                        curation.userChapters?.map { it.partOpening } shouldBe [null, PartOpening.MERGED]
                        curation.bookTierLabel shouldBe null
                        curation.partTierLabel shouldBe "Sequence"
                    }
                }
            }
        }
    })

private suspend fun analyze(
    root: String,
    rel: String,
    metadataReader: AbsMetadataReader,
    parser: EmbeddedMetadataParser,
    reader: ListenUpSidecarReader,
): AnalyzedBook =
    Analyzer(
        rootPath = Path(root),
        metadataReader = metadataReader,
        embeddedMetadataParser = parser,
        listenUpSidecarReader = reader,
    ).analyze(flowOf(candidateFor(root, rel)))
        .toList()
        .single()
        .getOrThrow()

private fun candidateFor(
    root: String,
    rel: String,
): CandidateBook {
    val bookDir =
        java.nio.file.Path
            .of(root, rel)
    val files =
        Files
            .list(bookDir)
            .use { stream -> stream.map { it.fileName.toString() }.sorted().toList() }
            .map { name ->
                val ext = name.substringAfterLast('.', "").lowercase()
                FileEntry(
                    relPath = "$rel/$name",
                    name = name,
                    ext = ext,
                    size = Files.size(bookDir.resolve(name)),
                    mtimeMs = 0L,
                    fileType =
                        when (ext) {
                            "mp3", "m4b" -> FileType.AUDIO
                            "json" -> FileType.METADATA
                            else -> FileType.UNKNOWN
                        },
                )
            }
    return CandidateBook(rootRelPath = rel, isFile = false, files = files)
}
