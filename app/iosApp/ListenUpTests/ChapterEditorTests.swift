import Foundation
import Testing
import ListenupContract
import Shared
@testable import ListenUp

/// The chapter editor's pure seams.
///
/// The observer's `apply(_:)` flatten needs a live `ChapterEditorViewModel` and lands at the
/// green-build pass, the same way `BookEditObserverTests` explains. What *is* pure and
/// constructible is the search filter, the row's playhead containment, and the refused-save
/// message — and those three are exactly where a wrong answer is invisible on screen.
@Suite("ChapterEditor")
struct ChapterEditorTests {
    private func row(
        _ number: Int, _ title: String, isMerged: Bool = false, start: Int64 = 0, duration: Int64 = 1_000
    ) -> EditableChapterRow {
        EditableChapterRow(
            id: "c\(number)",
            number: isMerged ? nil : number,
            title: title,
            startMs: start,
            endMs: start + duration,
            isLocked: false
        )
    }

    private var threeRows: [EditableChapterRow] {
        [
            row(1, "The Boy Who Lived", start: 0, duration: 60_000),
            row(2, "The Vanishing Glass", start: 60_000, duration: 60_000),
            row(3, "The Letters from No One", start: 120_000, duration: 60_000)
        ]
    }

    // MARK: - Typing a start

    /// The field takes back exactly what the row shows, through the shared parser — so a start
    /// typed on the phone lands on the same millisecond as one typed on the web.
    @Test func aTypedStartReadsBackToTheMillisecond() {
        #expect(ChapterTimeFormat.shared.parsePrecise(text: "1:02:03.456") == 3_723_456)
        #expect(ChapterTimeFormat.shared.parsePrecise(text: ChapterTimeFormat.shared.precise(ms: 62_300)) == 62_300)
    }

    /// Anything that is not a time is refused rather than guessed at.
    @Test func somethingThatIsNotATimeIsRefused() {
        #expect(ChapterTimeFormat.shared.parsePrecise(text: "soon") == nil)
        #expect(ChapterTimeFormat.shared.parsePrecise(text: "1:75") == nil)
    }

    // MARK: - Search

    /// A blank query is not a filter. Returning nothing for an empty box would empty the screen
    /// the instant someone focused it.
    @Test func blankQueryReturnsEverything() {
        #expect(ChapterListFilter.matching(threeRows, query: "").count == 3)
        #expect(ChapterListFilter.matching(threeRows, query: "   ").count == 3)
    }

    @Test func titleMatchIsCaseInsensitiveSubstring() {
        let found = ChapterListFilter.matching(threeRows, query: "vanishing")
        #expect(found.map(\.id) == ["c2"])
    }

    /// ⛔ Numbering survives the filter. The rows carry the number they hold in the FULL set, so a
    /// search cannot relabel chapter 3 as chapter 1 — which is the whole reason numbering happens
    /// before filtering rather than after.
    @Test func filteringNeverRenumbers() {
        let found = ChapterListFilter.matching(threeRows, query: "Letters")
        #expect(found.map(\.number) == [3])
    }

    /// ⛔ The number is the point of search on a 311-chapter book: "3" must find chapter 3, not
    /// every row whose title happens to contain a 3.
    @Test func exactNumberMatchesThatChapter() {
        let found = ChapterListFilter.matching(threeRows, query: "3")
        #expect(found.map(\.id) == ["c3"])
    }

    /// ⛔ Query "1", not "13". Against rows 1/13/31 a substring match and an exact match BOTH
    /// return only 13 for "13" — sabotage proved this spec passed against
    /// `"\(row.number)".contains(query)`. "1" is the query that separates them.
    @Test func numberMatchIsExactNotSubstring() {
        let rows = [row(1, "One"), row(13, "Thirteen"), row(31, "Thirty-one")]
        let found = ChapterListFilter.matching(rows, query: "1")
        #expect(found.map(\.number) == [1])
    }

    @Test func aQueryMatchingNothingReturnsNothing() {
        #expect(ChapterListFilter.matching(threeRows, query: "Elantris").isEmpty)
    }

    // MARK: - Which row the listener is inside

    /// Half-open: a boundary belongs to the chapter it OPENS, never to the one it closes. Both
    /// rows claiming the same instant is how two rows light up as "NOW" at once.
    @Test func aChapterHoldsItsOwnStartButNotItsEnd() {
        let second = threeRows[1]
        #expect(second.holds(60_000))
        #expect(second.holds(119_999))
        #expect(!second.holds(120_000))
        #expect(!second.holds(59_999))
    }

    @Test func exactlyOneRowHoldsAnyGivenPosition() {
        let holders = threeRows.filter { $0.holds(61_500) }
        #expect(holders.map(\.id) == ["c2"])
    }

    // MARK: - Sections

    private func marker(_ chapterId: String, _ tier: MarkerTier, _ title: String) -> ChapterOutlineEntry {
        .marker(EditorMarker(chapterId: chapterId, tier: tier, title: title))
    }

    /// ⛔ A flat book must look exactly as it did: one section, no markers, every row.
    @Test func aFlatBookIsOneUnmarkedSection() {
        let sections = ChapterEditorSection.sections(from: threeRows.map { .chapter($0) })
        #expect(sections.count == 1)
        #expect(sections[0].markers.isEmpty)
        #expect(sections[0].rows.map(\.id) == ["c1", "c2", "c3"])
    }

    @Test func aMarkerStartsASectionAndChaptersBeforeItStandAlone() {
        let rows = threeRows
        let sections = ChapterEditorSection.sections(from: [
            .chapter(rows[0]),
            marker("c2", .part, "Part One"),
            .chapter(rows[1]),
            .chapter(rows[2])
        ])
        #expect(sections.map(\.markers.count) == [0, 1])
        #expect(sections[1].rows.map(\.id) == ["c2", "c3"])
    }

    /// A chapter opening both tiers is one section, not an empty book section above a part.
    @Test func aChapterOpeningBothTiersIsOneSection() {
        let sections = ChapterEditorSection.sections(from: [
            marker("c1", .book, "Book One"),
            marker("c1", .part, "Part One"),
            .chapter(threeRows[0])
        ])
        #expect(sections.count == 1)
        #expect(sections[0].markers.map(\.tier) == [.book, .part])
    }

    /// A book may hold chapters before its first part; the part still starts its own section.
    @Test func aPartInsideABookStartsANewSectionAfterTheBooksOwnChapters() {
        let rows = threeRows
        let sections = ChapterEditorSection.sections(from: [
            marker("c1", .book, "Book One"),
            .chapter(rows[0]),
            marker("c2", .part, "Part One"),
            .chapter(rows[1])
        ])
        #expect(sections.map(\.rows.count) == [1, 1])
    }

    /// ⛔ An omnibus numbers each book from 1, so the shared row's number would land Book Two's first chapter on
    /// Book One's. Its index is its place in the list the rows were built from, and reaches the right one.
    @Test func anOmnibusOutlineReachesEachChapterByItsIndex() {
        let rows = threeRows
        let chapter = { (index: Int) in
            Chapter(id: rows[index].id, title: rows[index].title, duration: 1, startTime: 0, partTitle: nil,
                    bookTitle: nil, partOpening: .automatic)
        }
        let entries = ChapterOutlineEntry.entries([
            ChapterOutlineRowBookHeader(title: "Book One", chapterId: "c1", startMs: 0),
            ChapterOutlineRowChapterRow(chapter: chapter(0), index: 0, number: 1),
            ChapterOutlineRowBookHeader(title: "Book Two", chapterId: "c2", startMs: 0),
            ChapterOutlineRowChapterRow(chapter: chapter(1), index: 1, number: 1),
            ChapterOutlineRowChapterRow(chapter: chapter(2), index: 2, number: 2)
        ], rows: rows)
        #expect(entries == [
            marker("c1", .book, "Book One"), .chapter(rows[0]),
            marker("c2", .book, "Book Two"), .chapter(rows[1]), .chapter(rows[2])
        ])
    }

    /// ⛔ The editor lists every track, the one a part's heading stands for right under that heading.
    @Test func aPartsOwnTrackIsStillARow() {
        let rows = [row(1, "Part One", isMerged: true), row(2, "Lamplight")]
        let track = Chapter(id: "c1", title: "Part One", duration: 1, startTime: 0, partTitle: "Part One",
                            bookTitle: nil, partOpening: .automatic)
        let next = Chapter(id: "c2", title: "Lamplight", duration: 1, startTime: 1, partTitle: nil,
                           bookTitle: nil, partOpening: .automatic)
        let entries = ChapterOutlineEntry.entries([
            ChapterOutlineRowPartHeader(title: "Part One", chapterId: "c1", chapterCount: 1, durationMs: 2,
                                        startMs: 0, mergedTrack: MergedTrack(chapter: track, index: 0)),
            ChapterOutlineRowChapterRow(chapter: next, index: 1, number: 1)
        ], rows: rows)
        #expect(entries == [marker("c1", .part, "Part One"), .chapter(rows[0]), .chapter(rows[1])])
    }

    @Test func aPartSaysWhatBecameOfItsTrackAndWhoDecided() {
        let outcome = { (choice: TrackBelowChoice, isMerged: Bool) in
            TrackBelowState(choice: choice, isMerged: isMerged).outcome
        }
        #expect(outcome(.automatic, true) == "Merged with track below · Automatic")
        #expect(outcome(.merged, true) == "Merged with track below · Set by hand")
        #expect(outcome(.separate, false) == "Track below kept separate · Set by hand")
        #expect(outcome(.automatic, false) == nil)
    }

    /// The part's heading reads the state of the chapter it stands over.
    @Test func aPartsHeadingCarriesTheStateOfItsTrack() {
        var opener = row(1, "Part One", isMerged: true)
        opener.trackBelow = TrackBelowState(choice: .merged, isMerged: true)
        let track = Chapter(id: "c1", title: "Part One", duration: 1, startTime: 0, partTitle: "Part One",
                            bookTitle: nil, partOpening: .merged)
        let entries = ChapterOutlineEntry.entries([
            ChapterOutlineRowPartHeader(title: "Part One", chapterId: "c1", chapterCount: 0, durationMs: 1,
                                        startMs: 0, mergedTrack: MergedTrack(chapter: track, index: 0))
        ], rows: [opener])
        let expected = EditorMarker(
            chapterId: "c1", tier: .part, title: "Part One", trackBelow: opener.trackBelow
        )
        #expect(entries.first == .marker(expected))
    }

    /// The long-press step turns the track round, and stays away where there is nothing to turn or nobody to keep it.
    @Test func aTracksOwnStepTurnsItRound() {
        let old = OptionAvailability.needsNewerServer(needed: nil, running: "0.9.21", isAdmin: false)
        var track = row(1, "Part One")
        #expect(track.turnTrackBelowLabel(.available) == nil)
        track.trackBelow = TrackBelowState(choice: .automatic, isMerged: true)
        #expect(track.turnTrackBelowLabel(.available) == "Keep as Its Own Chapter")
        track.trackBelow = TrackBelowState(choice: .separate, isMerged: false)
        #expect(track.turnTrackBelowLabel(.available) == "Merge into Part Header")
        #expect(track.turnTrackBelowLabel(old) == nil)
        #expect(track.turnTrackBelowLabel(.serverUnknown) == nil)
    }

    /// A track without a number is found by its title, and not by typing words that are no number.
    @Test func aPartsOwnTrackIsFoundByItsTitleOnly() {
        let rows = [row(1, "Part One", isMerged: true), row(2, "Lamplight")]
        #expect(ChapterListFilter.matching(rows, query: "part").map(\.id) == ["c1"])
        #expect(ChapterListFilter.matching(rows, query: "nowhere").isEmpty)
    }

    @Test func aPartsOwnTrackIsNamedWhereANumberWouldBe() {
        let rows = [row(1, "Part One", isMerged: true, start: 710_000)]
        let problem = ChapterProblemText.message(
            for: [ChapterSetProblemNotStrictlyIncreasing(chapterId: "c1")], chapters: rows)
        #expect(problem == String(
            format: String(localized: "chapter_editor.problem_not_increasing_named"), "Part One"))
        #expect(ChapterMarkerSheet.startsAtText(rows[0]) == String(
            format: String(localized: "chapter_editor.marker_starts_at_value_named"), "Part One",
            ChapterTimeFormat.shared.clock(ms: 710_000)))
    }

    @Test func aChapterOpeningATierIsNoPlaceToMoveThatTierTo() {
        var opener = row(1, "Part One")
        opener.partTitle = "Part One"
        #expect(opener.opens(.part))
        #expect(!opener.opens(.book))
    }

    /// ⛔ Every surface reads this, VoiceOver's actions included: an action listed for a tier the
    /// chapter already opens would do nothing when chosen.
    @Test func aChapterIsOfferedOnlyTheTiersItDoesNotOpen() {
        var chapter = row(1, "Dawn")
        #expect(chapter.startableTiers == [.part, .book])
        chapter.partTitle = "Part One"
        #expect(chapter.startableTiers == [.book])
        chapter.bookTitle = "Book One"
        #expect(chapter.startableTiers.isEmpty)
    }

    // MARK: - Naming a marker

    /// ⛔ The ViewModel refuses these silently, so a sheet that saved one would close and lose it.
    @Test func aNameTheWireWouldRefuseCannotBeSaved() {
        #expect(!MarkerEdit.accepts(""))
        #expect(MarkerEdit.accepts(String(repeating: "x", count: MarkerEdit.maxNameLength)))
        #expect(!MarkerEdit.accepts(String(repeating: "x", count: MarkerEdit.maxNameLength + 1)))
    }

    /// Counted as Kotlin counts: an emoji is one character here and two units on the wire.
    @Test func aNameIsMeasuredInTheUnitsTheWireCounts() {
        #expect(!MarkerEdit.accepts(String(repeating: "🙂", count: MarkerEdit.maxNameLength / 2 + 1)))
    }

    // MARK: - The header

    @Test func theHeaderLeavesOutACountOfNothing() {
        #expect(ChapterEditorSubtitle.text(bookTitle: "The Long Orbit", chapterCount: 11)
            == "The Long Orbit · 11 chapters")
        #expect(ChapterEditorSubtitle.text(bookTitle: "The Long Orbit", chapterCount: 1) == "The Long Orbit · 1 chapter")
        #expect(ChapterEditorSubtitle.text(bookTitle: "The Long Orbit", chapterCount: 0) == "The Long Orbit")
    }

    // MARK: - A refused save

    /// ⛔ The row's own number, not its index in the problem list. A refused save is only useful if
    /// it points at something the reader can see.
    @Test func aProblemNamesTheRowByItsNumber() {
        let problems: [ChapterSetProblem] = [ChapterSetProblemBlankTitle(chapterId: "c2")]
        let message = ChapterProblemText.message(for: problems, chapters: threeRows)
        #expect(message?.contains("2") == true)
    }

    /// ⛔ Only the first. One invalid boundary trips several rules at once, and listing them all
    /// describes the checker rather than the mistake.
    @Test func onlyTheFirstProblemIsReported() {
        let problems: [ChapterSetProblem] = [
            ChapterSetProblemBlankTitle(chapterId: "c1"),
            ChapterSetProblemNotStrictlyIncreasing(chapterId: "c3")
        ]
        let message = ChapterProblemText.message(for: problems, chapters: threeRows)
        #expect(message?.contains("3") == false)
    }

    /// A problem naming a chapter that has since been removed still says something, rather than
    /// resolving to a row that isn't there.
    @Test func aProblemAboutAVanishedChapterStillSaysSomething() {
        let problems: [ChapterSetProblem] = [ChapterSetProblemBlankTitle(chapterId: "gone")]
        #expect(ChapterProblemText.message(for: problems, chapters: threeRows) != nil)
    }

    @Test func noProblemsIsNoMessage() {
        #expect(ChapterProblemText.message(for: [], chapters: threeRows) == nil)
    }
}
