import Foundation
import Testing
@testable import ListenUp

/// Pins the pure piece behind the CarPlay now-playing customizations: the chapter list the
/// Up Next button opens. The template wiring itself is CarPlay-framework glue and stays
/// untested, same as the browse templates.
@Suite("CarPlay now playing")
struct CarPlayNowPlayingTests {
    // ── chapter rows ──────────────────────────────────────────────────────────

    private func row(_ index: Int, _ title: String, number: Int?) -> ChapterRowModel {
        ChapterRowModel(id: "c\(index)", title: title, startMs: 0, durationMs: 1_000, index: index, number: number)
    }

    @Test func chaptersMapWithTheCurrentOneMarked() {
        let rows = CarPlayChapterRows.chapters(
            [row(0, "Prologue", number: 1), row(1, "The Long Road", number: 2), row(2, "Epilogue", number: 3)],
            currentIndex: 1
        )

        #expect(rows.map(\.title) == ["Prologue", "The Long Road", "Epilogue"])
        #expect(rows.map(\.isCurrent) == [false, true, false])
        #expect(rows.map(\.index) == [0, 1, 2])
    }

    /// ⛔ Every track is a row in the car, the one shown as its part's heading elsewhere among them, by its name.
    @Test func aPartsOwnTrackIsARowByItsName() {
        let rows = CarPlayChapterRows.chapters(
            [row(0, "Prologue", number: 1), row(1, "Part One", number: nil), row(2, "", number: 2)], currentIndex: 1
        )

        #expect(rows.map(\.title) == ["Prologue", "Part One", "Chapter 2"])
        #expect(rows.map(\.index) == [0, 1, 2])
        #expect(rows[1].isCurrent)
    }

    /// Untitled chapters get the phone player's fallback name — 1-based, never a blank row.
    @Test func anUntitledChapterFallsBackToItsNumber() {
        let rows = CarPlayChapterRows.chapters(
            [row(0, "", number: 1), row(1, "Named", number: 2)], currentIndex: 0
        )

        #expect(rows[0].title == "Chapter 1")
        #expect(rows[1].title == "Named")
    }

    /// Two books, the first in two parts, the second part its own track.
    private var omnibus: [ChapterRowModel] {
        var rows = (0..<4).map { row($0, "c\($0)", number: $0 + 1) }
        rows[0].book = "The War of the Worlds"
        rows[0].part = BookPartHeader(title: "Part One", chapterId: "c0", chapterCount: 2, durationMs: 1)
        rows[2].part = BookPartHeader(
            title: "Part Two", chapterId: "c2", chapterCount: 0, durationMs: 1, mergedIndex: 2
        )
        rows[3].book = "The Time Machine"
        return rows
    }

    @Test func aSectionSaysTheBookAndPartItsChaptersAreIn() {
        let sections = CarPlayChapterRows.sections(omnibus, currentIndex: 1)
        #expect(sections.map(\.title)
            == ["The War of the Worlds · Part One", "The War of the Worlds · Part Two", "The Time Machine"])
        #expect(sections.map { $0.rows.map(\.index) } == [[0, 1], [2], [3]])
        #expect(sections[0].rows.map(\.isCurrent) == [false, true])
    }

    @Test func chaptersBeforeTheFirstPartAndABookWithoutPartsHaveNoHeading() {
        var rows = [row(0, "Prologue", number: 1), row(1, "Dawn", number: 2)]
        #expect(CarPlayChapterRows.sections(rows, currentIndex: 0).map(\.title) == [nil])
        rows[1].part = BookPartHeader(title: "Part One", chapterId: "c1", chapterCount: 1, durationMs: 1)
        #expect(CarPlayChapterRows.sections(rows, currentIndex: 0).map(\.title) == [nil, "Part One"])
        #expect(CarPlayChapterRows.sections([], currentIndex: 0).isEmpty)
    }

    /// The car leaves out what is past its limit, and every chapter has to be there.
    @Test func moreSectionsThanTheCarTakesBecomeOne() {
        let sections = CarPlayChapterRows.sections(omnibus, currentIndex: 0, maximumCount: 2)
        #expect(sections.map(\.title) == [nil])
        #expect(sections.flatMap(\.rows).map(\.index) == [0, 1, 2, 3])
    }

    @Test func aChapterlessBookProducesNoRows() {
        #expect(CarPlayChapterRows.chapters([], currentIndex: 0).isEmpty)
    }

    // ── chapter buttons ───────────────────────────────────────────────────────

    /// The car's custom chapter buttons are glyph-only; VoiceOver in the car reads these labels,
    /// where it used to read nothing.
    @Test func theChapterButtonsAreNamedAndMoveByChapter() {
        #expect(CarPlayChapterButton.all == [.previous, .next])
        #expect(CarPlayChapterButton.previous.accessibilityLabel == String(localized: "player.previous_chapter"))
        #expect(CarPlayChapterButton.next.accessibilityLabel == String(localized: "player.next_chapter"))
        #expect(CarPlayChapterButton.previous.action == .previous)
        #expect(CarPlayChapterButton.next.action == .next)
    }

    /// The shared rule (§3.3): in a chaptered book previous can always restart the chapter, so it greys out only in a
    /// chapterless book; next greys out at the last chapter.
    @Test func nextIsDisabledAtTheLastChapterAndPreviousOnlyWithoutChapters() {
        #expect(CarPlayChapterButton.previous.isEnabled(hasPreviousChapter: true, hasNextChapter: false))
        #expect(!CarPlayChapterButton.previous.isEnabled(hasPreviousChapter: false, hasNextChapter: false))
        #expect(CarPlayChapterButton.next.isEnabled(hasPreviousChapter: true, hasNextChapter: true))
        #expect(!CarPlayChapterButton.next.isEnabled(hasPreviousChapter: true, hasNextChapter: false))
    }
}

@Suite("CarPlay now-playing buttons are pushed only when they change")
struct CarPlayButtonsPresenterTests {
    private final class Pushes {
        var values: [CarPlayNowPlayingButtons] = []
    }

    private static let both = CarPlayNowPlayingButtons(hasPreviousChapter: true, hasNextChapter: true)
    private static let last = CarPlayNowPlayingButtons(hasPreviousChapter: true, hasNextChapter: false)

    @Test func identicalValuesPushOnce() {
        let pushes = Pushes()
        let presenter = CarPlayButtonsPresenter { pushes.values.append($0) }

        presenter.show(Self.both)
        presenter.show(Self.both)

        #expect(pushes.values == [Self.both])
    }

    @Test func aChangedFlagPushesAgain() {
        let pushes = Pushes()
        let presenter = CarPlayButtonsPresenter { pushes.values.append($0) }

        presenter.show(Self.both)
        presenter.show(Self.last)
        presenter.show(Self.last)

        #expect(pushes.values == [Self.both, Self.last])
    }

    @Test func aResetForgetsWhatWasPushed() {
        let pushes = Pushes()
        let presenter = CarPlayButtonsPresenter { pushes.values.append($0) }

        presenter.show(Self.both)
        presenter.reset()
        presenter.show(Self.both)

        #expect(pushes.values == [Self.both, Self.both])
    }
}
