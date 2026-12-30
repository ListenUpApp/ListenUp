import Foundation
import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = PartChooserFixture

/// Notes what playing a part asks of the shared code.
final class RecordedPartStarts {
    enum Call: Equatable {
        case play(String, asksFirst: Bool), startOver(String)
    }

    private(set) var calls: [Call] = []

    private(set) lazy var starter = PartStarterObserver(
        commands: PartStarterCommands(
            play: { self.calls.append(.play($0, asksFirst: $1)) },
            startOver: { self.calls.append(.startOver($0)) }
        ),
        announce: { _ in }
    )

    func warn(_ entryId: String = "entry-2") {
        starter.apply(Self.warning(entryId))
    }

    static func warning(_ entryId: String = "entry-2") -> PartStarterEventWouldLosePlace {
        PartStarterEventWouldLosePlace(
            entryId: entryId, name: "Low Water", lost: HistoryFixture.place(3, 760_000, bookId: "low")
        )
    }
}

/// The sheet of a part, as the shared code states it.
private enum SheetFixture {
    static func ready(
        progress: (any EntryProgressUi)? = nil, finishedAtMs: Int64? = nil, isFinishedWithBook: Bool = false,
        play: PartPlayOffer = PartPlayOffer.Play,
        marking: any FeatureAvailability = FeatureAvailabilityAvailable.shared
    ) -> PartSheetUiStateReady {
        PartSheetUiStateReady(
            bookId: "low", bookTitle: Fixture.book, name: "Low Water",
            note: EntryNoteFromBook(bookTitle: Fixture.book), chapters: ShownChapters(first: 4, last: 6),
            durationMs: 138 * 60_000, progress: progress, finishedAtMs: finishedAtMs,
            isFinishedWithBook: isFinishedWithBook, play: play, marking: marking
        )
    }

    static let halfway = EntryProgressUiInProgress(percent: 50, fraction: 0.5, remainingMs: 69 * 60_000)
}

@Suite("Playing a part")
struct PartPlayingTests {
    private let starts = RecordedPartStarts()

    @Test func playingAsksFirst() {
        starts.starter.play("entry-2", of: Fixture.book)
        #expect(starts.calls == [.play("entry-2", asksFirst: true)])
        #expect(starts.starter.question == nil)
    }

    @Test func aPlaceAboutToBeLostIsNamedAndPlayGivesItUp() throws {
        starts.starter.play("entry-2", of: Fixture.book)
        starts.warn()
        let question = try #require(starts.starter.question)
        #expect(PartText.title(question) == "Play Low Water?")
        #expect(PartText.message(question) == "You’re at Ch\u{00A0}3 · 12:40 in \(Fixture.book) now.")
        starts.starter.playAnyway(question)
        #expect(starts.starter.question == nil)
        #expect(starts.calls.last == .play("entry-2", asksFirst: false))
    }

    @Test func cancelMovesNothing() {
        starts.starter.play("entry-2", of: Fixture.book)
        starts.warn()
        starts.starter.dismissQuestion()
        #expect(starts.starter.question == nil)
        #expect(starts.calls.count == 1)
    }

    /// The place is looked up first, and by then the listener may have left.
    @Test func aQuestionThatComesTooLateIsNotAsked() {
        starts.starter.play("entry-2", of: Fixture.book)
        starts.starter.dismissQuestion()
        starts.warn()
        #expect(starts.starter.question == nil)
    }

    /// By the answer the order may go on with another part. The one that was named plays.
    @Test func whatComesNextAsksFirstAndTheAnswerPlaysThePartItNamed() throws {
        var nexts = 0
        var answered: [String] = []
        let starter = PartStarterObserver(commands: PartStarterCommands(
            playNext: { nexts += 1 }, answer: { answered.append($0) }
        ))
        starter.playNext(of: Fixture.book)
        starter.apply(RecordedPartStarts.warning())
        let question = try #require(starter.question)
        #expect(question.bookTitle == Fixture.book)
        #expect(nexts == 1 && answered.isEmpty)
        starter.playAnyway(question)
        #expect(nexts == 1 && answered == ["entry-2"])
    }

    // MARK: - The sheet

    @Test func theStatusSaysHowFarTheListenerIs() throws {
        let part = PartDetails(SheetFixture.ready())
        #expect(part.place == "from \(Fixture.book) · Ch\u{00A0}4–6")
        #expect(part.spokenPlace == "from \(Fixture.book), chapters 4 to 6")
        #expect(part.status == "Not started · \(DurationFormatting.abbreviated(ms: 138 * 60_000))")
        #expect(part.fraction == nil)
        let halfway = PartDetails(SheetFixture.ready(progress: SheetFixture.halfway, play: PartPlayOffer.Continue))
        #expect(halfway.status == "50% · \(DurationFormatting.timeLeft(ms: 69 * 60_000))")
        #expect(halfway.fraction == 0.5)
        let withBook = PartDetails(SheetFixture.ready(
            progress: EntryProgressUiFinished.shared, finishedAtMs: 1, isFinishedWithBook: true,
            play: PartPlayOffer.ListenAgain
        ))
        #expect(withBook.status == "Finished with \(Fixture.book)")
        // It is marked on the book's own page.
        #expect(!withBook.offersMark)
    }

    @Test func theDayItWasFinishedHasItsYearOnlyWhenItIsAnother() {
        let finished = HistoryFixture.ms(day: 15, 12, 0)
        func status(now: Int64) -> String {
            PartText.status(
                .finished, durationMs: 0, finishedAtMs: finished, finishedWith: nil,
                now: Date(timeIntervalSince1970: Double(now) / 1000)
            )
        }
        let thisYear = status(now: HistoryFixture.ms(day: 20, 12, 0))
        #expect(thisYear.hasPrefix("Finished · ") && !thisYear.contains("2026"))
        #expect(status(now: HistoryFixture.ms(2027, 6, day: 20, 12, 0)).contains("2026"))
    }

    @Test func theButtonSaysWhatPlayingDoes() {
        #expect(PartText.play(PartOffer(PartPlayOffer.Play)) == "Play")
        #expect(PartText.play(PartOffer(PartPlayOffer.Continue)) == "Continue")
        #expect(PartText.play(PartOffer(PartPlayOffer.ListenAgain)) == "Listen Again")
        #expect(PartText.play(PartOffer(PartPlayOffer.ContinueOrStartOver)) == "Continue")
    }

    @Test func oneTapMarksAndUndoTakesItBack() {
        var (marks, spoken): ([Bool], [String]) = ([], [])
        var undone = 0
        let sheet = PartSheetObserver(markFinished: { marks.append($0) }, announce: { spoken.append($0) })
        sheet.toggleMark()
        #expect(marks.isEmpty, "there is nothing to mark yet")
        sheet.apply(SheetFixture.ready())
        sheet.toggleMark()
        #expect(marks == [true])
        #expect(!sheet.canUndoMark)
        sheet.apply(SheetFixture.ready(progress: EntryProgressUiFinished.shared, finishedAtMs: 1))
        sheet.wasMarked(isFinished: true) { undone += 1 }
        #expect(spoken == ["You finished Low Water."])
        sheet.undoMark()
        sheet.undoMark()
        #expect(undone == 1 && !sheet.canUndoMark)
        sheet.toggleMark()
        #expect(marks == [true, false])
    }

    @Test func aPartThatIsGoneClosesTheSheetAndKeepsItsWords() {
        let sheet = PartSheetObserver(markFinished: { _ in }, announce: { _ in })
        sheet.apply(SheetFixture.ready())
        sheet.apply(PartSheetUiStateGone.shared)
        #expect(sheet.isGone && sheet.part != nil)
    }

    // MARK: - The series page

    private func page(resumesPart: Bool = false) -> SeriesDetailObserver {
        let rows = [SeriesOrderFixture.row(1, SeriesOrderFixture.elantris, series: "Elantris"), Fixture.row(2)]
        let resume = SeriesResumeUi(
            bookId: "low", title: "Low Water", seriesName: "Tidewater", sequence: nil, hasStarted: true,
            order: ResumeOrderUi(name: SeriesOrderFixture.ultimate, number: 2, total: 12),
            part: BookPart(entryId: "entry-2", name: "Low Water")
        )
        return SeriesOrderFixture.observer(
            SeriesOrderFixture.ready(
                order: SeriesOrderFixture.following(SeriesOrderFixture.numbered(rows: rows)),
                resume: resumesPart ? resume : nil, entryProgress: ["entry-2": SheetFixture.halfway]
            ),
            partStarter: starts.starter
        )
    }

    @Test func aPartHasItsOwnNameAndProgressOnThePage() throws {
        let page = page()
        let entry = try #require(page.order.numbered?.books.last)
        #expect(entry.isPart && entry.title == "Low Water")
        #expect(entry.book.title == Fixture.book)
        #expect(page.entryProgress["entry-2"]?.listening?.percent == 50)
        #expect(page.entryProgress["entry-1"] == nil)
    }

    /// Never the whole book, which is what the resume target alone would play.
    @Test func continueGoesOnWithThePart() {
        let page = page(resumesPart: true)
        #expect(page.continueButtonTitle == "Continue Low Water")
        page.continueSeries()
        #expect(starts.calls == [.play("entry-2", asksFirst: true)])
    }
}

/// The parts on the series page and in their sheet, as VoiceOver and large text meet them.
@Suite("Part accessibility", .serialized)
struct PartAccessibilityTests {
    private let starts = RecordedPartStarts()

    private func sheet(
        _ state: PartSheetUiStateReady, dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        let observer = PartSheetObserver(markFinished: { _ in }, announce: { _ in })
        observer.apply(state)
        return await HostedView(
            PartSheetContent(entryId: "entry-2", observer: observer, starter: starts.starter),
            size: CGSize(width: 393, height: 1800), dynamicTypeSize: dynamicTypeSize
        )
    }

    @Test func aPartsRowIsOneButtonThatOpensItsSheet() async throws {
        let observer = SeriesOrderFixture.observer(
            SeriesOrderFixture.ready(
                order: SeriesOrderFixture.following(SeriesOrderFixture.numbered(rows: [Fixture.row(1)])),
                entryProgress: ["entry-1": SheetFixture.halfway]
            ),
            partStarter: starts.starter
        )
        let hosted = await HostedView(
            NavigationStack { List { SeriesBooksSections(observer: observer) }.listStyle(.insetGrouped) },
            size: CGSize(width: 393, height: 1400)
        )
        defer { hosted.close() }
        let label = "1, Low Water, from \(Fixture.book), chapters 4 to 6, 50%"
        let row = try #require(hosted.stop(labelled: label), "\(hosted.tree)")
        #expect(row.isButton)
        #expect(hosted.activate(labelled: label))
        #expect(observer.openedPart?.id == "entry-1")
        #expect(starts.calls.isEmpty)
    }

    @Test func theSheetPlaysOpensTheBookAndMarks() async throws {
        let hosted = await sheet(SheetFixture.ready())
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Low Water")?.isHeader == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "from \(Fixture.book), chapters 4 to 6") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Open \(Fixture.book)")?.isButton == true, "\(hosted.tree)")
        let mark = try #require(hosted.stop(labelled: "Mark as Finished"), "\(hosted.tree)")
        #expect(mark.isButton && mark.frame.height >= TapTarget.minimum - 0.5, "\(mark)")
        #expect(hosted.stop(labelled: "Undo") == nil, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Play"))
        #expect(starts.calls == [.play("entry-2", asksFirst: true)])
    }

    @Test func aFinishedPartUnderWayAgainCanBeContinuedOrStartedOver() async {
        let hosted = await sheet(SheetFixture.ready(
            progress: EntryProgressUiFinished.shared, finishedAtMs: 1, play: PartPlayOffer.ContinueOrStartOver
        ))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Continue") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Start Over") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Mark as Not Finished") != nil, "\(hosted.tree)")
    }

    @Test func anOlderServerTakesNoMarkAndTheSheetSaysWhy() async {
        let hosted = await sheet(SheetFixture.ready(marking: FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.22", serverVersion: "0.9.21", isAdmin: false
        )))
        defer { hosted.close() }
        #expect(
            hosted.stop(labelled: "Mark as Finished")?.value == "Needs ListenUp server 0.9.22 or newer",
            "\(hosted.tree)"
        )
    }

    @Test func atTheLargestTextTheSheetFitsTheScreen() async {
        let hosted = await sheet(
            SheetFixture.ready(progress: SheetFixture.halfway, play: PartPlayOffer.Continue),
            dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Continue") != nil, "\(hosted.tree)")
        #expect(hosted.stops.allSatisfy { $0.frame.minX >= -0.5 && $0.frame.maxX <= 393.5 }, "\(hosted.tree)")
    }
}
