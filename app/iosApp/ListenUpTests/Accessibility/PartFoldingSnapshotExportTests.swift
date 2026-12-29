import ListenupContract
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Renders a book whose parts' opening tracks are shown as the parts' headings to PNGs: the book page, the player's
/// chapter list and the chapter editor, to lay beside the boards. Off unless LU_SNAPSHOT_DIR is set (xcodebuild passes
/// TEST_RUNNER_LU_SNAPSHOT_DIR through), so it never runs in CI. Test target only: no app launch, no audio.
@Suite("Part folding review snapshots", .serialized,
       .enabled(if: ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"] != nil))
struct PartFoldingSnapshotExportTests {
    private struct Look {
        var name = ""
        var text = DynamicTypeSize.large
        var appearance = UIUserInterfaceStyle.light

        static let all = [
            Look(), Look(name: "-dark", appearance: .dark), Look(name: "-ax5", text: .accessibility5)
        ]
    }

    /// One track of the invented book. `opensPart` marks one whose part carries its own name.
    private struct Track {
        let title: String
        let seconds: Int64
        var number: Int?
        var part: String?

        var opensPart: Bool { part == title }
    }

    private static let longOrbit = [
        Track(title: "Opening Credits", seconds: 42, number: 1),
        Track(title: "Prologue", seconds: 668, number: 2),
        Track(title: "Part One: The Harbour", seconds: 942, part: "Part One: The Harbour"),
        Track(title: "Chapter 1: A Borrowed Boat", seconds: 3_850, number: 3),
        Track(title: "Chapter 2: Lamplight", seconds: 3_500, number: 4),
        Track(title: "Chapter 3: North of the Light", seconds: 4_476, number: 5),
        Track(title: "Part Two: The Crossing", seconds: 38, part: "Part Two: The Crossing"),
        Track(title: "Chapter 4: Salt and Iron", seconds: 3_731, number: 6),
        Track(title: "Chapter 5: What the Tide Kept", seconds: 3_400, number: 7),
        Track(title: "Chapter 6: The Long Way Round", seconds: 2_945, number: 8),
        Track(title: "Chapter 7: Landfall", seconds: 4_100, number: 9, part: "Part Three: The Far Shore"),
        Track(title: "Chapter 8: The Pilot’s Debt", seconds: 4_860, number: 10),
        Track(title: "Epilogue", seconds: 1_335, number: 11)
    ]

    private static let onlyTheirTrack = [
        Track(title: "Chapter 8: The Pilot’s Debt", seconds: 4_860, number: 1),
        Track(title: "Part Four: Afterword", seconds: 1_320, part: "Part Four: Afterword"),
        Track(title: "Part Five: Sources", seconds: 540, part: "Part Five: Sources")
    ]

    private static let longName = [
        Track(title: "Chapter 3: North of the Light", seconds: 4_476, number: 1),
        Track(title: longPartName, seconds: 38, part: longPartName),
        Track(title: "Chapter 4: Salt and Iron", seconds: 3_731, number: 2)
    ]
    private static let longPartName =
        "Part Two: Being a True and Particular Account of the Crossing, and of What Was Lost"

    private static func startMs(of index: Int, in tracks: [Track]) -> Int64 {
        tracks.prefix(index).reduce(0) { $0 + $1.seconds } * 1_000
    }

    private func export(_ name: String, look: Look, showing content: some View) async throws {
        let dir = URL(fileURLWithPath: try #require(ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"]))
        let hosted = await HostedView(
            content.tint(Color.listenUpOrange)
                .environment(\.horizontalSizeClass, .compact)
                .environment(\.verticalSizeClass, .regular),
            size: CGSize(width: 393, height: 1_200), dynamicTypeSize: look.text, appearance: look.appearance
        )
        defer { hosted.close() }
        await hosted.settle()
        try await Task.sleep(for: .milliseconds(1_200))
        let image = UIGraphicsImageRenderer(bounds: hosted.window.bounds).image { _ in
            hosted.window.drawHierarchy(in: hosted.window.bounds, afterScreenUpdates: true)
        }
        try #require(image.pngData()).write(to: dir.appendingPathComponent("\(name)\(look.name).png"))
    }

    // MARK: - The book page

    /// The outline the shared code makes of `tracks`, as the list takes it.
    private func outline(_ tracks: [Track]) -> [BookOutlineRow] {
        let openings = tracks.indices.filter { tracks[$0].part != nil }
        return tracks.enumerated().flatMap { index, track -> [BookOutlineRow] in
            var rows: [BookOutlineRow] = []
            if let part = track.part {
                let end = openings.first { $0 > index } ?? tracks.count
                let inPart = tracks[index..<end]
                rows.append(.part(BookPartHeader(
                    title: part, chapterId: "t\(index)", chapterCount: inPart.count { $0.number != nil },
                    durationMs: inPart.reduce(0) { $0 + $1.seconds } * 1_000,
                    mergedIndex: track.opensPart ? index : nil
                )))
            }
            if let number = track.number {
                rows.append(.chapter(index: index, number: number))
            }
            return rows
        }
    }

    private func bookPage(_ tracks: [Track], isExpanded: Bool = true, previewing count: Int? = nil,
                          currentIndex: Int? = nil) -> some View {
        let chapters = tracks.enumerated().map { index, track in
            BookChapterRow(
                id: "t\(index)", title: track.title, duration: DurationFormatting.clock(ms: track.seconds * 1_000),
                isCurrent: false, startMs: Self.startMs(of: index, in: tracks)
            )
        }
        let current = currentIndex.map { index in
            BookCurrentChapter(
                index: index, number: tracks[index].number, title: tracks[index].title,
                startMs: Self.startMs(of: index, in: tracks), elapsedInChapterMs: 0, chapterId: "t\(index)",
                you: ChapterReaderFaceRow(id: "mara", displayName: "Mara Quill", isLive: false, isYou: true)
            )
        }
        let rows = outline(tracks)
        let grouped = BookGroupedChapters(rows: rows, previewRows: Array(rows.prefix(count ?? rows.count)))
        return NavigationStack {
            ScrollView {
                BookChapterRowsSection(
                    chapters: chapters, preview: [], grouped: grouped, canPlay: true, currentChapter: current,
                    initiallyExpanded: isExpanded, onPlayFromChapter: { _ in }
                )
                .padding()
            }
            .background(Color.luSurface)
        }
    }

    @Test func book() async throws {
        for look in Look.all {
            try await export("01-book-open", look: look, showing: bookPage(Self.longOrbit))
            try await export("02-book-in-part-one", look: look, showing: bookPage(
                Self.longOrbit, isExpanded: false, previewing: 6, currentIndex: 2
            ))
            try await export("03-only-its-track", look: look, showing: bookPage(Self.onlyTheirTrack))
            try await export("04-long-name", look: look, showing: bookPage(Self.longName))
        }
    }

    /// The window ends on a part that is only its track, so "All N Chapters" stands in a card of its own.
    @Test func allChaptersInItsOwnCard() async throws {
        for look in Look.all {
            try await export("05-all-chapters-alone", look: look, showing: bookPage(
                Self.onlyTheirTrack, isExpanded: false, previewing: 2
            ))
        }
    }

    @Test func rightToLeft() async throws {
        let tracks = [
            Track(title: "مقدمة", seconds: 668, number: 1),
            Track(title: "الجزء الأول: الميناء", seconds: 942, part: "الجزء الأول: الميناء"),
            Track(title: "الفصل الأول: قارب مستعار", seconds: 3_850, number: 2)
        ]
        for look in Look.all {
            try await export("06-right-to-left", look: look, showing: bookPage(tracks)
                .environment(\.layoutDirection, .rightToLeft))
        }
    }

    // MARK: - The player

    private static func chapter(_ index: Int) -> Chapter {
        let track = longOrbit[index]
        return Chapter(
            id: "t\(index)", title: track.title, duration: track.seconds * 1_000,
            startTime: startMs(of: index, in: longOrbit), partTitle: track.part, bookTitle: nil, partOpening: .automatic
        )
    }

    private var playerState: PlayerUiStateLoaded {
        let openings = Self.longOrbit.indices.filter { Self.longOrbit[$0].part != nil }
        let rows = Self.longOrbit.enumerated().map { index, track in
            let end = openings.first { $0 > index } ?? Self.longOrbit.count
            let inPart = Self.longOrbit[index..<end]
            return PlayerChapterRow(
                index: Int32(index), number: track.number.map { Int32($0) }, title: track.title,
                startMs: Self.startMs(of: index, in: Self.longOrbit), durationMs: track.seconds * 1_000,
                isCurrent: index == 2, book: nil,
                part: track.part.map { part in
                    ChapterOutlineRowPartHeader(
                        title: part, chapterId: "t\(index)", chapterCount: Int32(inPart.count { $0.number != nil }),
                        durationMs: inPart.reduce(0) { $0 + $1.seconds } * 1_000,
                        startMs: Self.startMs(of: index, in: Self.longOrbit),
                        mergedTrack: track.opensPart
                            ? MergedTrack(chapter: Self.chapter(index), index: Int32(index)) : nil
                    )
                }
            )
        }
        return .fixture(
            phase: PlayerPhasePlaying.shared, currentIndex: 2,
            narrators: [PlayerContributor(id: "n1", name: "Tomas Verrin", bookCount: 5)],
            chapterCount: rows.count, title: "The Long Orbit",
            authors: [PlayerContributor(id: "a1", name: "Ines Marlowe", bookCount: 3)], chapters: rows
        )
    }

    private var player: PlayerObserver {
        .detached(playerState, progress: PlayerProgressRow(PlayerProgress(
            chapterPositionMs: 282_000, chapterDurationMs: 942_000, bookPositionMs: 992_000,
            bookDurationMs: Self.startMs(of: Self.longOrbit.count, in: Self.longOrbit)
        )))
    }

    @Test func playerChapters() async throws {
        for look in Look.all {
            try await export("07-player-chapters", look: look, showing: ChapterListSheet(observer: player, onDismiss: {}))
            try await export("10-player", look: look, showing: FullScreenPlayerView(
                observer: player, onViewSeries: { _ in }
            ))
        }
    }

    // MARK: - The editor

    private func editor(
        offers suggestion: PartSuggestion?, firstPart: PartOpening = .automatic,
        partOpenings: any FeatureAvailability = FeatureAvailabilityAvailable.shared
    ) -> some View {
        let observer = editorObserver(offers: suggestion, firstPart: firstPart, partOpenings: partOpenings)
        return NavigationStack {
            ChapterEditorView(bookId: "orbit").editing(observer, playheadMs: nil)
                .navigationTitle(String(localized: "chapter_editor.title"))
                .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func editorObserver(
        offers suggestion: PartSuggestion? = nil, firstPart: PartOpening = .automatic,
        partOpenings: any FeatureAvailability = FeatureAvailabilityAvailable.shared
    ) -> ChapterEditorObserver {
        let observer = ChapterEditorObserver(
            viewModel: Dependencies.shared.createChapterEditorViewModel(bookId: "orbit")
        )
        observer.apply(ChapterEditorUiStateEditing(
            bookTitle: "The Long Orbit",
            chapters: Self.longOrbit.enumerated().map { index, track in
                Chapter(
                    id: "t\(index)", title: track.title, duration: track.seconds * 1_000,
                    startTime: Self.startMs(of: index, in: Self.longOrbit),
                    partTitle: suggestion == nil ? track.part : nil, bookTitle: nil,
                    partOpening: suggestion == nil && index == 2 ? firstPart : .automatic
                )
            },
            bookDurationMs: Self.startMs(of: Self.longOrbit.count, in: Self.longOrbit), selectedChapterId: nil,
            isDirty: false, canUndo: false, isSaving: false, changedElsewhere: false, lockedChapterIds: [], drift: nil,
            fileBoundaries: [], partSuggestion: suggestion, headings: FeatureAvailabilityAvailable.shared,
            partOpenings: partOpenings
        ))
        return observer
    }

    /// "Edit Part" on Part One, with its "Track Below".
    private func editPart(_ firstPart: PartOpening, _ partOpenings: any FeatureAvailability) -> some View {
        let observer = editorObserver(firstPart: firstPart, partOpenings: partOpenings)
        return ChapterMarkerSheet(
            edit: MarkerEdit(chapterId: "t2", tier: .part, name: "Part One: The Harbour", isNew: false),
            chapters: observer.chapters, headings: observer.headings, partOpenings: observer.partOpenings,
            onSave: { _, _, _ in }, onRemove: {}
        )
    }

    @Test func trackBelow() async throws {
        let available = FeatureAvailabilityAvailable.shared
        let old = FeatureAvailabilityNeedsNewerServer(neededVersion: nil, serverVersion: "0.9.21", isAdmin: true)
        for look in Look.all {
            try await export("11-editor-kept-apart", look: look, showing: editor(offers: nil, firstPart: .separate))
            try await export("12-edit-part", look: look, showing: editPart(.automatic, available))
            try await export("13-edit-part-by-hand", look: look, showing: editPart(.separate, available))
            try await export("14-edit-part-older-server", look: look, showing: editPart(.automatic, old))
        }
    }

    @Test func chapterEditor() async throws {
        for look in Look.all {
            try await export("08-editor", look: look, showing: editor(offers: nil))
            try await export("09-editor-offer", look: look, showing: editor(
                offers: PartSuggestion(titles: ["Part One", "Part Two"])
            ))
        }
    }
}
