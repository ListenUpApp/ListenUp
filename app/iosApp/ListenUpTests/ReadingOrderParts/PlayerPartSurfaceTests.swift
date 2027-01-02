import Foundation
import SwiftUI
import Testing
import UIKit
@testable import ListenUp
import ListenupContract
@preconcurrency import Shared

/// The third to fifth of eight chapters, one minute each.
private let part = PartValue(name: "The Ferryman", startMs: 120_000, endMs: 300_000)
private let bookTitle = "Low Water and Other Stories"
private let playing = PartState.playing(part, canComeBack: true)

private func next(_ partName: String? = nil) -> AfterPart {
    AfterPart(
        orderName: "Tidewater, in order", number: 18, total: 28,
        book: BookRow(id: "lamp", title: "The Lamplighter", authorNames: "", hasDocuments: false, coverPath: nil),
        partName: partName, durationMs: 60_000
    )
}

private func ended(
    _ part: PartValue = part, next: AfterPart? = nil, completed: String? = nil, book: PartsBook = .keepPlaying,
    isTimerUp: Bool = false, listened: PartListenedValue? = nil
) -> PartEndedValue {
    PartEndedValue(
        part: part, next: next, completedOrder: completed, book: book, isTimerUp: isTimerUp, listened: listened)
}

private func player(
    _ state: PartState, phase: any PlayerPhase = PlayerPhasePlaying.shared, title: String = bookTitle
) -> PlayerObserver {
    .detached(
        PlayerUiStateLoaded.fixture(phase: phase, currentIndex: 3, title: title),
        progress: PlayerProgressRow(PlayerProgress(
            chapterPositionMs: 30_000, chapterDurationMs: 60_000, bookPositionMs: 210_000, bookDurationMs: 480_000
        )),
        part: state
    )
}

@Suite("The player's words for a part of a book")
struct PlayerPartWordsTests {
    @Test func aPartGoesByItsOwnNameAndSaysWhichBookItIsFrom() {
        let observer = player(playing)
        #expect(observer.shownTitle == "The Ferryman")
        #expect(observer.partNote == "from Low Water and Other Stories")
        #expect(observer.partLeftMs == 90_000)
        #expect(player(playing, title: "The Ferryman").partNote == "Part of the book")
    }

    @Test func theBookItselfSaysNothingMore() {
        let observer = player(.wholeBook)
        #expect(observer.shownTitle == bookTitle)
        #expect(observer.partNote == nil && observer.partLeftMs == nil)
    }

    /// The last tick can be a second short of the end, where nothing is left to hear.
    @Test func atItsEndNothingIsLeftOfThePart() {
        #expect(player(playing, phase: PlayerPhaseFinished.shared).partLeftMs == nil)
        #expect(player(.ended(ended()), phase: PlayerPhaseFinished.shared).partLeftMs == nil)
    }

    @Test func theMiniPlayerGoesByThePart() {
        let model = MiniPlayerAccessoryModel.make(
            snapshot: player(playing).snapshot, partName: "The Ferryman", chapterRemainingMs: 0, chapterFraction: 0,
            isInline: false, isWide: false)
        #expect(model.title == "The Ferryman")
    }

    @Test func theWayBackSaysTheChapter() {
        #expect(PartReturnButton.spokenLabel(PartLeftValue(name: "The Ferryman", chapterNumber: 4))
            == "Back to The Ferryman, chapter 4.")
        #expect(PartReturnButton.spokenLabel(PartLeftValue(name: "The Ferryman", chapterNumber: nil))
            == "Back to The Ferryman.")
    }
}

@Suite("The chapters of a part")
struct PlayerPartChapterListTests {
    @Test func aPartShowsItsOwnChaptersAlone() {
        let list = player(playing).chapterList(showsAll: false)
        #expect(list.rows.map(\.index) == [2, 3, 4])
        #expect(list.toggleTitle == "Show All Chapters")
        #expect(list.notes.isEmpty)
        #expect(list.summary.hasPrefix("3 chapters"))
    }

    /// Said over the chapters before the part and those after it; its own have its name over them.
    @Test func theChaptersOutsideThePartSayThatTheyLeaveIt() {
        let list = player(playing).chapterList(showsAll: true)
        #expect(list.rows.count == 8)
        #expect(list.toggleTitle == "Show Only This Part")
        let leaving = PlayerChapterList.Note.leaving("This leaves The Ferryman. You can go back to it from the player.")
        #expect(list.rows.map { list.notes[$0.id] }
            == [leaving, nil, .part("The Ferryman"), nil, nil, leaving, nil, nil])
        let noWayBack = player(.playing(part, canComeBack: false)).chapterList(showsAll: true)
        #expect(noWayBack.rows.first.flatMap { noWayBack.notes[$0.id] } == .leaving("This leaves The Ferryman."))
    }

    /// VoiceOver may land on any of them, far from the note over the first.
    @Test func everyChapterOutsideThePartSaysThatItLeavesIt() {
        let list = player(playing).chapterList(showsAll: true)
        #expect(list.rows.map { list.leaves[$0.id] != nil } == [true, true, false, false, false, true, true, true])
        #expect(PartLine.leaving(list.leaves[list.rows[6].id], plays: "Play from chapter 7: Salt, 1:00")
            == "Play from chapter 7: Salt, 1:00. Leaves The Ferryman.")
        #expect(PartLine.leaving(nil, plays: "Play from chapter 4: Ebb, 1:00") == "Play from chapter 4: Ebb, 1:00")
        #expect(player(playing).chapterList(showsAll: false).leaves.isEmpty)
        #expect(player(.ended(ended()), phase: PlayerPhaseFinished.shared).chapterList(showsAll: true).leaves.isEmpty)
    }

    @Test func onceThePartHasEndedNoChapterPlays() {
        let rows = { (observer: PlayerObserver) in observer.chapterRows.filter(observer.isCurrent).map(\.index) }
        #expect(rows(player(playing)) == [3])
        #expect(rows(player(.ended(ended()), phase: PlayerPhaseFinished.shared)).isEmpty)
    }

    @Test func aBookPlayedAsItselfHasNothingToShowMoreOf() {
        for showsAll in [false, true] {
            let list = player(.wholeBook).chapterList(showsAll: showsAll)
            #expect(list.rows.count == 8 && list.toggleTitle == nil && list.notes.isEmpty)
        }
    }

    /// A part that spans every chapter, or none of them.
    @Test func aPartWithNoOtherChaptersIsTheWholeList() {
        for range: ClosedRange<Int64> in [0...480_000, 900_000...960_000] {
            let whole = PartValue(name: "All", startMs: range.lowerBound, endMs: range.upperBound)
            let list = player(.playing(whole, canComeBack: false)).chapterList(showsAll: false)
            #expect(list.rows.count == 8 && list.toggleTitle == nil)
        }
    }
}

@Suite("What the end of a part offers")
struct PartEndedTests {
    @Test func theEndOfAPartNeverAsksForARating() {
        let value = ended()
        #expect(PlayerSlot(card: nil, isFinished: true, part: .ended(value)) == .partEnded(value))
        #expect(PlayerSlot(card: nil, isFinished: true, part: playing) == .waiting)
        #expect(PlayerSlot(card: nil, isFinished: false, part: playing) == .transport)
        let finished = PlayerSnapshot.from(PlayerCardModelTests.finishedState(next: false)).card
        #expect(PlayerSlot(card: finished, isFinished: true, part: .ended(value)) == .partEnded(value))
        #expect(PlayerSlot(card: finished, isFinished: true, part: .wholeBook) == finished.map { .card($0) })
    }

    @Test func theNextOneComesFirstAndTheBookAfterIt() {
        #expect(ended(next: next()).actions == [.playNext, .keepPlaying])
        #expect(ended(next: next(), book: .over).actions == [.playNext])
        #expect(ended().actions == [.keepPlaying, .listenAgain])
        #expect(ended(book: .over).actions == [.listenAgain])
    }

    /// Taking it back is the button that marked it.
    @Test func markingTheBookCanBeTakenBackInPlace() {
        #expect(ended(next: next(), book: .markFinished).actions == [.playNext, .markBookFinished])
        #expect(ended(next: next(), book: .markedFinished).actions == [.playNext, .undoBookFinished])
        #expect(ended(book: .markFinished).notes() == ["You've heard every part of this book."])
        #expect(ended(book: .markedFinished).notes() == ["The book is marked as finished."])
        #expect(ended(book: .markFinished).notes(bookTitle: bookTitle)
            == ["You've heard every part of Low Water and Other Stories."])
        #expect(ended(book: .markedFinished).notes(bookTitle: bookTitle)
            == ["Low Water and Other Stories is marked as finished."])
        #expect(PartEndedAction.markBookFinished.title == "Mark the Book as Finished")
    }

    @Test func playNextNamesTheBookWhosePlaceItWouldLose() {
        let parts = player(.ended(ended(next: next("Wick and Flame")))).parts
        parts.perform(.playNext)
        parts.storyStarter.apply(RecordedPartStarts.warning())
        #expect(parts.storyStarter.question?.bookTitle == "The Lamplighter")
    }

    @Test func playNextAfterAWholeBookNamesItToo() {
        let state = PlayerCardModelTests.finishedState(next: true, part: BookPart(entryId: "wick", name: "Wick"))
        let observer = PlayerObserver.detached(state)
        observer.onCardAction(.playNextBook)
        observer.storyStarter.apply(RecordedPartStarts.warning())
        #expect(observer.storyStarter.question?.bookTitle == "Words of Radiance")
    }

    @Test func theLastOfAnOrderAndTheSleepTimerAreSaid() {
        #expect(ended(completed: "Tidewater, in order", isTimerUp: true).notes()
            == ["That was the last one in Tidewater, in order.", "Your sleep timer stopped here."])
        #expect(ended(next: next(), completed: "Tidewater, in order").notes().isEmpty)
    }

    @Test func goingOnNamesTheBookUnlessThePartIsCalledTheSame() {
        #expect(PartEndedCard.title(of: .keepPlaying, part: "The Ferryman", book: bookTitle)
            == "Keep Playing Low Water and Other Stories")
        #expect(PartEndedCard.title(of: .keepPlaying, part: "Low Water", book: "Low Water") == "Keep Playing the Book")
        #expect(PartEndedCard.title(of: .playNext, part: "The Ferryman", book: bookTitle) == "Play Next")
    }

    @Test func theDatesAreSaidOnceTheyAreKnown() {
        let now = Date.now
        let length = DurationFormatting.abbreviated(ms: part.lengthMs)
        #expect(PartEndedCard.finishedLine(ended(), now: now) == length)
        let listened = PartListenedValue(startedAt: now.addingTimeInterval(-6 * 86_400), finishedAt: now)
        let line = PartEndedCard.finishedLine(ended(listened: listened), now: now)
        #expect(line.hasPrefix("Finished Today · \(length) · "))
    }

    @Test func theSharedEndingBecomesTheNativeOne() {
        let shared = PlayingPart(
            entryId: ReadingOrderEntryId(value: "ferry"), bookId: BookId(value: "low"), name: "The Ferryman",
            startMs: 120_000, endMs: 300_000, bookDurationMs: 480_000, chosenAtMs: 0)
        let read = PartState.read(PlayingPartUiStateEnded(ending: PartEnded(
            part: shared, next: nil, completedOrder: nil, book: .MarkFinished, isTimerUp: false,
            listened: PartListened(startedAtMs: 1_000, finishedAtMs: 61_000)
        )))
        let listened = PartListenedValue(
            startedAt: Date(timeIntervalSince1970: 1), finishedAt: Date(timeIntervalSince1970: 61))
        #expect(read.bookId == "low")
        #expect(read.state == .ended(ended(book: .markFinished, listened: listened)))
    }

    @Test func whatComesNextSaysItsPlaceAndItsBook() {
        #expect(AfterPartRow.place(next()) == "18 of 28")
        #expect(AfterPartRow.place(next("Lucky Tom")) == "from The Lamplighter · 18 of 28")
        #expect(AfterPartRow.spokenLabel(next("Lucky Tom")) == "Next in Tidewater, in order: Lucky Tom, 18 of 28.")
    }
}

@Suite("What is left of a part")
struct PartTimeLeftTests {
    /// Its last half minute rounds to no minutes at all.
    @Test func underAMinuteItCountsTheSeconds() {
        #expect(PartTimeLeft.words(leftMs: 24_000) == "24 seconds left in this part")
        #expect(PartTimeLeft.words(leftMs: 59_900) == "59 seconds left in this part")
        #expect(PartTimeLeft.words(leftMs: 119_000) == "1 min left in this part")
        #expect(PartTimeLeft.words(leftMs: 13_800_000) == "3 hr, 50 min left in this part")
    }
}

/// The card and the list as VoiceOver finds them.
@Suite("A part in the player, hosted")
struct PlayerPartHostedTests {
    @Test func theCardOffersTheNextOneAndTheRestOfTheBook() async {
        var done: [PartEndedAction] = []
        let hosted = await HostedView(
            PartEndedCard(ended: ended(next: next()), bookTitle: bookTitle) { done.append($0) },
            size: CGSize(width: 393, height: 500)
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Play Next")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Keep Playing Low Water and Other Stories")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Next in Tidewater, in order: The Lamplighter, 18 of 28.") != nil)
        #expect(done.isEmpty)
    }

    @Test func theChapterSheetOpensOnThePartAndOffersTheRest() async {
        let hosted = await HostedView(
            ChapterListSheet(observer: player(playing), onDismiss: {}), size: CGSize(width: 393, height: 800)
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Show All Chapters")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Play from chapter").count == 2, "\(hosted.tree)")
    }
}
