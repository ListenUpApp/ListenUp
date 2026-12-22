import Shared
import Testing
@testable import ListenUp

/// Pins the native row models the Contributor/Series detail screens map Kotlin objects into,
/// so the detail `ForEach`s diff cheap Swift values instead of re-bridging across Swift Export.
@Suite("Detail row models")
struct DetailRowModelsTests {
    @Test func bookRowCarriesDurationAndSequence() {
        let row = BookRow(
            id: "b1", title: "T", authorNames: "A",
            hasDocuments: false, coverPath: nil,
            duration: 3_600_000, sequence: "2"
        )
        #expect(row.duration == 3_600_000)
        #expect(row.sequence == "2")
    }

    @Test func bookRowDefaultsDurationAndSequenceForNonSeriesContexts() {
        let row = BookRow(
            id: "b1", title: "T", authorNames: "A",
            hasDocuments: false, coverPath: nil
        )
        #expect(row.duration == 0)
        #expect(row.sequence == nil)
    }

    /// Discs repeat leaf names, so a disc file is listed with its folder.
    @Test func audioFileIsNamedByItsPathWithinTheBook() {
        let file = AudioFile(
            id: "a1", index: 0, filename: "CD2/01.mp3", format: "mp3", codec: "mp3", duration: 60_000, size: 1_024,
            codecProfile: nil, spatial: nil, bitrate: nil, sampleRate: nil, channels: nil
        )
        #expect(
            FilesAndAudioFile(file)
                == FilesAndAudioFile(id: "a1", name: "CD2/01.mp3", durationMs: 60_000, sizeBytes: 1_024)
        )
    }

    @Test func roleSectionRowIsKeyedByRoleAndHoldsItsBooks() {
        let books = [
            BookRow(id: "1", title: "One", authorNames: "", hasDocuments: false, coverPath: nil),
            BookRow(id: "2", title: "Two", authorNames: "", hasDocuments: false, coverPath: nil)
        ]
        let section = RoleSectionRow(role: "author", displayName: "Author", books: books)
        #expect(section.id == "author")
        #expect(section.books.map(\.id) == ["1", "2"])
    }
}
