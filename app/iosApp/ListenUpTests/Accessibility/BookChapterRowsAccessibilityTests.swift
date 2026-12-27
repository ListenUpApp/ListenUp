import SwiftUI
import Testing
@testable import ListenUp

/// Chapter rows are buttons that say what they do — "Play from chapter 7: Chapter 7" — collapsed to the five-row window
/// around your chapter, which your avatar marks as anyone else's marks theirs (spec §2.5).
@Suite("Book Detail chapter rows", .serialized)
struct BookChapterRowsAccessibilityTests {
    private let all = (0..<12).map { index in
        BookChapterRow(id: "c\(index)", title: "Chapter \(index + 1)", duration: "10:00", isCurrent: index == 5,
                       startMs: Int64(index) * 600_000)
    }

    private func host(canPlay: Bool = true, expanded: Bool = false,
                      onPlay: @escaping (Int64) -> Void = { _ in }) async -> HostedView {
        await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: all, preview: Array(all[3..<8]), canPlay: canPlay,
                                       initiallyExpanded: expanded, onPlayFromChapter: onPlay)
                    .padding()
            }
        })
    }

    @Test func rowsAreButtonsNamedPlayFromChapter() async throws {
        let hosted = await host()
        defer { hosted.close() }
        let row = try #require(hosted.stop(labelled: "Play from chapter 7: Chapter 7"), "\(hosted.tree)")
        #expect(row.isButton, "\(row)")
    }

    @Test func noRowIsMarkedSelected() async throws {
        let hosted = await host()
        defer { hosted.close() }
        let row = try #require(hosted.stop(labelled: "Play from chapter 6: Chapter 6"), "\(hosted.tree)")
        #expect(!row.isSelected, "\(row)")
    }

    @Test func theCollapsedListIsTheWindow() async {
        let hosted = await host()
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Play from chapter 3: Chapter 3") == nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 8: Chapter 8") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "All 12 Chapters") != nil, "\(hosted.tree)")
    }

    @Test func expandedShowsEveryRowAndOffersFewerChapters() async {
        let hosted = await host(expanded: true)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Play from chapter 1: Chapter 1") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 12: Chapter 12") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Fewer Chapters") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "All 12 Chapters") == nil, "\(hosted.tree)")
    }

    // MARK: - A marked book

    /// Opening Credits on its own, then Part I (chapters 2–5) and Part II (6–12); the window is chapters 4–8.
    private let partOne = BookPartHeader(title: "Part I", chapterId: "c1", chapterCount: 4, durationMs: 2_400_000)
    private let partTwo = BookPartHeader(title: "Part II", chapterId: "c5", chapterCount: 7, durationMs: 4_200_000)

    private func hostGrouped(expanded: Bool = true, current: BookCurrentChapter? = nil) async -> HostedView {
        let rows: [BookOutlineRow] = [.chapter(index: 0, number: 1), .part(partOne)]
            + (1...4).map { .chapter(index: $0, number: $0 + 1) }
            + [.part(partTwo)]
            + (5...11).map { .chapter(index: $0, number: $0 + 1) }
        let preview: [BookOutlineRow] = [.part(partOne), .chapter(index: 3, number: 4), .chapter(index: 4, number: 5),
                                         .part(partTwo), .chapter(index: 5, number: 6), .chapter(index: 6, number: 7),
                                         .chapter(index: 7, number: 8)]
        let grouped = BookGroupedChapters(rows: rows, previewRows: preview)
        return await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: all, preview: Array(all[3..<8]), grouped: grouped, canPlay: true,
                                       currentChapter: current, initiallyExpanded: expanded,
                                       onPlayFromChapter: { _ in })
                    .padding()
            }
        })
    }

    /// ⛔ The rotor walks parts by their headings, so a heading is what it is; and it is no button, so it claims
    /// nothing to open or play.
    @Test func aPartIsAHeadingThatSaysItsCountAndLength() async throws {
        let hosted = await hostGrouped()
        defer { hosted.close() }
        let heading = try #require(hosted.stop(labelled: partTwo.spokenName), "\(hosted.tree)")
        #expect(heading.isHeader, "\(heading)")
        #expect(!heading.isButton, "\(heading)")
        #expect(!heading.isSelected, "\(heading)")
    }

    /// ⛔ Nothing folded: the chapter carrying a part's marker is an ordinary row, and every chapter is listed.
    @Test func everyChapterIsARow() async {
        let hosted = await hostGrouped()
        defer { hosted.close() }
        for number in 1...12 {
            #expect(hosted.stop(labelled: "Play from chapter \(number): Chapter \(number)") != nil, "\(hosted.tree)")
        }
        #expect(hosted.stops(labelContaining: "Play Part").isEmpty, "\(hosted.tree)")
    }

    /// Your chapter is marked by your avatar on its row, never on its part, and nothing is marked selected.
    @Test func youAreOnYourChaptersRowNeverItsPart() async throws {
        let current = BookCurrentChapter(index: 5, number: 6, title: "Chapter 6", startMs: 3_000_000,
                                         elapsedInChapterMs: 0, chapterId: "c5",
                                         you: ChapterReaderFaceRow(id: "me", displayName: "Simon Hull", isLive: false,
                                                                   isYou: true))
        let hosted = await hostGrouped(current: current)
        defer { hosted.close() }
        let anySelected = hosted.stops.contains { $0.isSelected }
        #expect(!anySelected, "\(hosted.tree)")
        let row = try #require(hosted.stop(labelled: "Play from chapter 6: Chapter 6"), "\(hosted.tree)")
        #expect(row.value == "You're here.", "\(row)")
        let part = try #require(hosted.stop(labelled: partTwo.spokenName), "\(hosted.tree)")
        #expect(part.value.isEmpty, "\(part)")
    }

    /// Part I opens with a track of its own name, so that track is its heading; Part II is only its track.
    private func hostMerged(canPlay: Bool = true, current: BookCurrentChapter? = nil,
                            onPlay: @escaping (Int64) -> Void = { _ in }) async -> HostedView {
        let one = BookPartHeader(title: "Part I", chapterId: "c1", chapterCount: 2, durationMs: 1_800_000,
                                 mergedIndex: 1)
        let two = BookPartHeader(title: "Part II", chapterId: "c4", chapterCount: 0, durationMs: 600_000,
                                 mergedIndex: 4)
        let rows: [BookOutlineRow] = [.chapter(index: 0, number: 1), .part(one), .chapter(index: 2, number: 2),
                                      .chapter(index: 3, number: 3), .part(two)]
        return await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: Array(all[0..<5]), preview: [],
                                       grouped: BookGroupedChapters(rows: rows, previewRows: rows), canPlay: canPlay,
                                       currentChapter: current, onPlayFromChapter: onPlay)
                    .padding()
            }
        })
    }

    /// One numbered chapter among parts that are only their tracks: a count would read "All 1 Chapters".
    @Test func aClosedListWithOneNumberedChapterOffersAllChapters() async {
        let two = BookPartHeader(title: "Part II", chapterId: "c1", chapterCount: 0, durationMs: 600_000,
                                 mergedIndex: 1)
        let rows: [BookOutlineRow] = [.chapter(index: 0, number: 1), .part(two)]
        let hosted = await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: Array(all[0..<2]), preview: [],
                                       grouped: BookGroupedChapters(rows: rows, previewRows: [rows[0]]), canPlay: true,
                                       currentChapter: nil, onPlayFromChapter: { _ in })
                    .padding()
            }
        })
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "All Chapters") != nil, "\(hosted.tree)")
    }

    /// ⛔ A heading for the rotor and a button to play from, in one stop.
    @Test func aPartNamedByItsOwnTrackIsAHeadingYouCanPlay() async throws {
        var played: [Int64] = []
        let hosted = await hostMerged { played.append($0) }
        defer { hosted.close() }
        let label = "Play from Part I, 2 chapters, 30 minutes"
        let heading = try #require(hosted.stop(labelled: label), "\(hosted.tree)")
        #expect(heading.isHeader, "\(heading)")
        #expect(heading.isButton, "\(heading)")
        #expect(heading.frame.height >= 44, "\(heading)")
        #expect(hosted.activate(labelled: label), "\(hosted.tree)")
        #expect(played == [600_000])
        #expect(hosted.stops(labelContaining: ": Chapter 2").isEmpty, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 2: Chapter 3") != nil, "\(hosted.tree)")
    }

    /// ⛔ Every way in presses the row's own button, so Switch Control and Voice Control play a chapter as a tap does.
    @Test func aChapterRowPlaysWhenItIsActivated() async {
        var played: [Int64] = []
        let hosted = await hostMerged { played.append($0) }
        defer { hosted.close() }
        let label = "Play from chapter 2: Chapter 3"
        #expect(hosted.stop(labelled: label)?.isButton == true, "\(hosted.tree)")
        #expect(hosted.activate(labelled: label), "\(hosted.tree)")
        #expect(played == [1_200_000])
    }

    @Test func aPartThatIsOnlyItsTrackSaysItsLengthAlone() async throws {
        let hosted = await hostMerged()
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Play from Part II, 10 minutes") != nil, "\(hosted.tree)")
    }

    /// In the part's own track, you are on its heading.
    @Test func inAPartsOwnTrackYouAreOnItsHeading() async throws {
        let current = BookCurrentChapter(index: 1, number: nil, title: "Part I", startMs: 600_000,
                                         elapsedInChapterMs: 0, chapterId: "c1",
                                         you: ChapterReaderFaceRow(id: "me", displayName: "Mara Quill", isLive: false,
                                                                   isYou: true))
        let hosted = await hostMerged(current: current)
        defer { hosted.close() }
        let heading = try #require(
            hosted.stop(labelled: "Play from Part I, 2 chapters, 30 minutes"), "\(hosted.tree)")
        #expect(heading.value == "You're here.", "\(heading)")
    }

    /// The window is headed by the part it starts in, and shows the next part's heading where it crosses into it.
    @Test func theWindowShowsAHeadingWhereverItCrossesIntoAPart() async {
        let hosted = await hostGrouped(expanded: false)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: partOne.spokenName)?.isHeader == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: partTwo.spokenName)?.isHeader == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 3: Chapter 3") == nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 8: Chapter 8") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "All 12 Chapters") != nil, "\(hosted.tree)")
    }

    /// ⛔ An omnibus numbers each book from 1: the second book's first chapter says 1, and is still its own chapter
    /// (Chapter 7, reached by its index), not the first book's.
    @Test func anOmnibusNumbersEachBookFromOne() async throws {
        let rows: [BookOutlineRow] = [.book(title: "Book One", chapterId: "c0")]
            + (0...5).map { .chapter(index: $0, number: $0 + 1) }
            + [.book(title: "Book Two", chapterId: "c6")]
            + (6...11).map { .chapter(index: $0, number: $0 - 5) }
        let hosted = await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: all, preview: Array(all[3..<8]),
                                       grouped: BookGroupedChapters(rows: rows, previewRows: rows), canPlay: true,
                                       initiallyExpanded: true, onPlayFromChapter: { _ in })
                    .padding()
            }
        })
        defer { hosted.close() }
        let book = try #require(hosted.stop(labelled: "Book Two"), "\(hosted.tree)")
        #expect(book.isHeader, "\(book)")
        #expect(hosted.stop(labelled: "Play from chapter 1: Chapter 7") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Play from chapter 1: Chapter 1") != nil, "\(hosted.tree)")
    }

    /// Your chapter says You're here as its value: its name stays the action, and no other row says it.
    @Test func yourChapterSaysYoureHereAsItsValue() async throws {
        let current = BookCurrentChapter(index: 5, number: 6, title: "Chapter 6", startMs: 3_000_000,
                                         elapsedInChapterMs: 720_000, chapterId: "c5",
                                         you: ChapterReaderFaceRow(id: "me", displayName: "Simon Hull", isLive: true,
                                                                   isYou: true))
        let hosted = await HostedView(NavigationStack {
            ScrollView {
                BookChapterRowsSection(chapters: all, preview: Array(all[3..<8]), canPlay: true,
                                       currentChapter: current, onPlayFromChapter: { _ in })
                    .padding()
            }
        })
        defer { hosted.close() }
        let row = try #require(hosted.stop(labelled: "Play from chapter 6: Chapter 6"), "\(hosted.tree)")
        #expect(row.value == "You're here.", "\(row)")
        let other = try #require(hosted.stop(labelled: "Play from chapter 7: Chapter 7"), "\(hosted.tree)")
        #expect(other.value.isEmpty, "\(other)")
    }

    @Test func theChaptersTitleIsAHeading() async throws {
        let hosted = await host()
        defer { hosted.close() }
        let heading = try #require(hosted.stop(labelled: String(localized: "book.detail_chapters")), "\(hosted.tree)")
        #expect(heading.isHeader, "\(heading)")
    }
}
