import Foundation
import ListenupContract
@preconcurrency import Shared
import Testing
@testable import ListenUpTV

@Suite("Home")
struct HomePageTests {
    private func card(_ id: String) -> HomeCard {
        HomeCard(book: BookRow(id: id, title: id, authorNames: "", hasDocuments: false, coverPath: nil))
    }

    /// Everything has arrived, and there is nothing in it.
    private func sources(_ listening: HomeSources.Listening = .init()) -> HomeSources {
        HomeSources(listening: .ready(listening), fresh: .ready([]), recent: .ready([]), others: .ready([]))
    }

    private func rows(_ page: HomePage) -> [HomeRow.Kind] {
        if case .rows(let rows, _) = page { rows.map(\.kind) } else { [] }
    }

    private func firstRow(_ page: HomePage) -> [String] {
        if case .rows(let rows, _) = page, case .books(let books)? = rows.first?.content { books.map(\.id) } else { [] }
    }

    @Test func everyRowStandsInItsPlace() {
        var all = sources(.init(
            inProgress: [card("a")], upNext: [card("b")],
            shelves: [HomeShelf(id: "s", name: "Rainy evenings", bookCount: 1, covers: [])]
        ))
        all.recent = .ready([card("c")])
        all.others = .ready([card("d")])
        #expect(rows(HomePage(all)) == [.continueListening, .upNext, .recentlyAdded, .shelves, .others])
    }

    @Test func aRowWithNothingInItIsNotThere() {
        #expect(rows(HomePage(sources(.init(inProgress: [card("a")])))) == [.continueListening])
    }

    @Test func whatFollowsAFinishedBookComesFirst() {
        #expect(firstRow(HomePage(sources(.init(inProgress: [card("a")], next: card("b"))))) == ["b", "a"])
    }

    @Test func aFollowingBookAlreadyStartedIsShownOnce() {
        let listening = HomeSources.Listening(inProgress: [card("a"), card("b")], next: card("b"))
        #expect(firstRow(HomePage(sources(listening))) == ["a", "b"])
    }

    /// In its closing credits a book is no longer in progress, and can still be heard.
    @Test func theBookInThePlayerStaysWithinReach() {
        var all = sources(.init(inProgress: [card("a")], next: card("b")))
        all.loaded = card("c")
        #expect(firstRow(HomePage(all)) == ["c", "b", "a"])

        var only = sources(.init(isArriving: true))
        only.loaded = card("c")
        #expect(rows(HomePage(only)) == [.continueListening])
    }

    @Test func theCardOfThePlayerIsThereUntilItsBookIsOver() {
        let book = card("c").book
        var player = PlayerSnapshot()
        #expect(HomeCard.loaded(book, part: nil, in: player)?.line == "Paused")
        #expect(HomeCard.loaded(book, part: "The Ferryman's Bell", in: player)?.name == "The Ferryman's Bell")

        player.isPreparing = true
        #expect(HomeCard.loaded(book, part: nil, in: player) == HomeCard(book: book))

        player = PlayerSnapshot()
        player.isFinished = true
        #expect(HomeCard.loaded(book, part: nil, in: player) == nil)

        player = PlayerSnapshot()
        player.errorCode = PlaybackErrorNoLongerAvailable(correlationId: nil, debugInfo: nil).code
        #expect(HomeCard.loaded(book, part: nil, in: player) == nil)
    }

    @Test func aBookInThePlayerThatIsThereAlreadyKeepsItsPlace() {
        var all = sources(.init(inProgress: [card("a"), card("b")]))
        all.loaded = card("b")
        #expect(firstRow(HomePage(all)) == ["a", "b"])
    }

    @Test func upNextLeavesOutWhatTheFirstRowShows() {
        let listening = HomeSources.Listening(inProgress: [card("a")], next: card("b"), upNext: [card("b")])
        #expect(rows(HomePage(sources(listening))) == [.continueListening])
    }

    @Test func withNothingStartedItOffersSomethingNew() {
        var all = sources(.init(candidate: card("b")))
        all.fresh = .ready([card("a"), card("b")])
        #expect(rows(HomePage(all)) == [.somethingNew])
        #expect(firstRow(HomePage(all)) == ["b", "a"])
    }

    @Test func withNothingStartedItWaitsForWhatIsNew() {
        var all = sources()
        all.fresh = .loading
        #expect(HomePage(all) == .loading)
    }

    @Test func aStartedBookWaitsForNothingElse() {
        var all = sources(.init(inProgress: [card("a")]))
        all.fresh = .loading
        all.recent = .loading
        #expect(rows(HomePage(all)) == [.continueListening])
    }

    @Test func anArrivingLibraryShowsWhatIsHere() {
        var all = sources(.init(isArriving: true, arrived: .init(books: 3, total: 9)))
        all.recent = .ready([card("a")])
        #expect(HomePage(all) == .arriving(.init(books: 3, total: 9), soFar: HomeRow(.soFar, .books([card("a")]))))
    }

    @Test func nothingAtAllIsAnEmptyLibrary() {
        #expect(HomePage(sources()) == .empty)
    }

    /// Their books may well be there: calling the library empty, or offering something new, would be wrong.
    @Test func listeningThatCouldNotLoadIsSaid() {
        var all = sources(.init(notice: .listeningNotLoaded))
        all.fresh = .ready([card("a")])
        #expect(HomePage(all) == .stopped(.listeningNotLoaded, soFar: nil))
    }

    @Test func aLibraryStopsArrivingWhenTheServerIsGone() {
        var all = sources(.init(isArriving: true, notice: .serverUnreachable))
        #expect(HomePage(all) == .stopped(.serverUnreachable, soFar: nil))
        all.recent = .ready([card("a")])
        #expect(HomePage(all) == .stopped(.serverUnreachable, soFar: HomeRow(.soFar, .books([card("a")]))))
    }

    @Test func withoutTheServerNothingIsCalledEmpty() {
        #expect(HomePage(sources(.init(notice: .offline))) == .stopped(.offline, soFar: nil))
    }

    @Test func somebodySignedOutIsToldWhereNothingElseHelps() {
        let soFar = HomeRow(.soFar, .books([card("a")]))
        #expect(HomePage.empty.seen(isSignedOut: true) == .stopped(.signedOut, soFar: nil))
        #expect(HomePage.failed("No.").seen(isSignedOut: true) == .stopped(.signedOut, soFar: nil))
        #expect(HomePage.arriving(nil, soFar: soFar).seen(isSignedOut: true) == .stopped(.signedOut, soFar: soFar))
        #expect(
            HomePage.stopped(.serverUnreachable, soFar: soFar).seen(isSignedOut: true)
                == .stopped(.signedOut, soFar: soFar)
        )
        #expect(HomePage.empty.seen(isSignedOut: false) == .empty)
        let rows = HomePage(sources(.init(inProgress: [card("a")])))
        #expect(rows.seen(isSignedOut: true) == rows)
    }

    @Test func coversStayWhileALibraryArrives() {
        func page(_ recent: [String], after before: HomePage) -> HomePage {
            var all = sources(.init(isArriving: true))
            all.recent = .ready(recent.map(card))
            return HomePage(all, shown: before.coversSoFar)
        }
        let first = page(["b", "a"], after: .loading)
        let second = page(["d", "c", "b"], after: first)
        #expect(second.coversSoFar.map(\.id) == ["b", "a", "d", "c"])
        let full = page((0..<10).map { "later \($0)" }, after: second)
        #expect(full.coversSoFar.count == HomePage.mostInFirstRow)
        #expect(full.coversSoFar.prefix(4) == second.coversSoFar[...])
    }

    // MARK: - Where the focus goes

    private var arriving: HomePage { .arriving(nil, soFar: nil) }
    private var soFar: HomePage { .arriving(nil, soFar: HomeRow(.soFar, .books([card("a")]))) }
    private var whole: HomePage { HomePage(sources(.init(inProgress: [card("a")]))) }

    @Test func theFocusGoesToTheFirstCardAsCoversComeAndAsTheLibraryDoes() {
        let landing = HomeLanding()
        #expect(!landing.isDue(from: .loading, to: arriving, isHere: false))
        #expect(landing.isDue(from: arriving, to: soFar, isHere: false))
        #expect(landing.isDue(from: soFar, to: whole, isHere: false))
        #expect(landing.isDue(from: .loading, to: whole, isHere: false))
        #expect(!landing.isDue(from: soFar, to: soFar, isHere: false))
        #expect(!landing.isDue(from: whole, to: whole, isHere: false))
    }

    @Test func whoeverMovedTheFocusKeepsIt() {
        var landing = HomeLanding()
        landing.personMoved()
        #expect(!landing.isDue(from: arriving, to: whole, isHere: false))
        // The card they were on is gone with the page it was on.
        #expect(landing.isDue(from: soFar, to: whole, isHere: true))
    }

    @Test func openingTheSidebarIsMoving() {
        let start = ContinuousClock.now
        var landing = HomeLanding()
        landing.pageChanged(from: .loading, to: arriving, at: start)
        landing.pageChanged(from: arriving, to: arriving, at: start + .seconds(3))
        landing.focusLeft(at: start + .seconds(3))
        #expect(!landing.isDue(from: arriving, to: whole, isHere: false))
    }

    @Test func losingTheFocusToAnotherPageIsNotMoving() {
        let start = ContinuousClock.now
        var landing = HomeLanding()
        landing.pageChanged(from: arriving, to: soFar, at: start)
        landing.focusLeft(at: start + .milliseconds(50))
        #expect(landing.isDue(from: soFar, to: whole, isHere: false))
    }

    @Test func aFailureSaysWhy() {
        #expect(HomePage(HomeSources(listening: .failed, failure: "No.")) == .failed("No."))
    }

    // MARK: - A story of a collection

    private func inProgress(_ part: BookPartInProgress?) -> HomeCard {
        HomeCard(ContinueListeningBook(
            bookId: "low-water", title: "Low Water and Other Stories", authorNames: "Odile Fenwick",
            narratorNames: nil, narratedByAi: false, coverPath: nil, coverHash: nil, currentPositionMs: 36_000_000,
            totalDurationMs: 72_000_000, lastPlayedAtMs: 0, isDownloaded: false, part: part
        ))
    }

    private var bell: BookPartInProgress {
        BookPartInProgress(
            part: BookPart(entryId: "bell", name: "The Ferryman's Bell"), percent: 45, remainingMs: 5_940_000
        )
    }

    @Test func aStoryInProgressIsItselfAndNotItsBook() {
        let card = inProgress(bell)
        #expect(card.name == "The Ferryman's Bell")
        #expect(card.line == DurationFormatting.timeLeft(ms: 5_940_000))
        #expect(card.fraction == 0.45)
        #expect(card.from == "from Low Water and Other Stories")
        #expect(card.spoken == [
            "The Ferryman's Bell", "from Low Water and Other Stories", DurationFormatting.timeLeft(ms: 5_940_000)
        ].joined(separator: ", "))
    }

    private func upNext(_ part: BookPart?, heard: BookPartInProgress? = nil) -> HomeCard {
        HomeCard(UpNextCard(
            orderId: "order", orderName: "Fenwick in Order", number: 2, total: 9, seriesId: "fenwick",
            bookId: "low-water", title: "Low Water and Other Stories", authorNames: "Odile Fenwick",
            narratorNames: nil, narratedByAi: false, coverPath: nil, coverHash: nil, isDownloaded: false, part: part,
            inProgress: heard
        ))
    }

    @Test func aStoryThatComesNextAndWasLeftHalfwaySaysHowFarItWasHeard() {
        let card = upNext(bell.part, heard: bell)
        #expect(card.fraction == 0.45)
        #expect(card.spoken
            == "The Ferryman's Bell, from Low Water and Other Stories, Fenwick in Order, 45 percent listened")
        #expect(upNext(bell.part).fraction == nil)
    }

    @Test func aStoryThatComesNextIsItselfAndNotItsBook() {
        let card = upNext(BookPart(entryId: "alibi", name: "The Heron's Alibi"))
        #expect(card.name == "The Heron's Alibi")
        #expect(card.from == "from Low Water and Other Stories")
        #expect(card.entryId == "alibi")
        #expect(card.spoken == "The Heron's Alibi, from Low Water and Other Stories, Fenwick in Order")
        #expect(upNext(nil).name == "Low Water and Other Stories")
        #expect(upNext(nil).entryId == nil)
    }

    /// Its book's page can't start it, so it plays wherever it stands.
    @Test func aPressPlaysAPartInEveryRowAndOpensABookTheyAreNotIn() {
        let story = upNext(BookPart(entryId: "alibi", name: "The Heron's Alibi"))
        for row in [HomeRow.Kind.continueListening, .somethingNew, .upNext, .recentlyAdded] {
            #expect(story.press(in: row) == .playPart("alibi"))
        }
        #expect(upNext(nil).press(in: .upNext) == .open)
        #expect(card("a").press(in: .somethingNew) == .open)
        #expect(card("a").press(in: .others) == .open)
        #expect(inProgress(bell).press(in: .continueListening) == .play)
        var next = card("b")
        next.isNext = true
        #expect(next.press(in: .continueListening) == .playWholeBook)
        #expect(next.press(in: .somethingNew) == .open)
    }

    /// The book they are in one story of may have the next one too.
    @Test func theNextStoryOfTheBookInProgressIsStillOffered() {
        let next = upNext(BookPart(entryId: "alibi", name: "The Heron's Alibi"))
        let listening = HomeSources.Listening(inProgress: [inProgress(bell)], upNext: [next])
        #expect(rows(HomePage(sources(listening))) == [.continueListening, .upNext])
    }

    /// After a finished book, too, and it is offered once though Up Next has it as well.
    @Test func aStoryFollowsAFinishedBookBesideTheStoryInProgress() {
        let heron = BookPart(entryId: "alibi", name: "The Heron's Alibi")
        let next = HomeCard(follows: NextInSeries(
            bookId: "low-water", title: "Low Water and Other Stories", coverPath: nil, coverHash: nil,
            narratorNames: nil, narratedByAi: false, seriesName: "Fenwick", sequenceLabel: "2", durationMs: 5_940_000,
            order: NextInOrder(name: "Fenwick in Order", number: 2), part: heron
        ))
        #expect(next.name == "The Heron's Alibi" && next.entryId == "alibi")
        #expect(next.from == "from Low Water and Other Stories")
        #expect(next.isNext && !inProgress(bell).isNext)
        let listening = HomeSources.Listening(inProgress: [inProgress(bell)], next: next, upNext: [upNext(heron)])
        let page = HomePage(sources(listening))
        #expect(rows(page) == [.continueListening])
        #expect(firstRow(page).count == 2)
    }

    @Test func onlyAPartSaysWhichBookItIsFrom() {
        #expect(inProgress(nil).from == nil)
        #expect(HomeRow(.continueListening, .books([inProgress(nil)]))?.hasParts == false)
        #expect(HomeRow(.continueListening, .books([inProgress(nil), inProgress(bell)]))?.hasParts == true)
    }

    @Test func aBookInProgressSaysWhatIsLeftOfTheBook() {
        let card = inProgress(nil)
        #expect(card.name == "Low Water and Other Stories")
        #expect(card.line == DurationFormatting.timeLeft(ms: 36_000_000))
        #expect(card.fraction == 0.5)
        #expect(card.spoken.hasPrefix("Low Water and Other Stories, Odile Fenwick, "))
    }

    @Test func whatPlaysSaysWhatIsLeftOfItself() {
        let story = PartValue(name: "The Heron's Alibi", startMs: 3_600_000, endMs: 7_200_000)
        let card = inProgress(bell).playing(story, positionMs: 5_400_000, bookLeftMs: 66_600_000)
        #expect(card.name == "The Heron's Alibi")
        #expect(card.line == String(localized: .playerSheetPlayingLeft(DurationFormatting.abbreviated(ms: 1_800_000))))

        let book = inProgress(bell).playing(nil, positionMs: 5_400_000, bookLeftMs: 66_600_000)
        #expect(book.name == "Low Water and Other Stories")
        #expect(book.from == nil)
        #expect(book.line == String(localized: .playerSheetPlayingLeft(DurationFormatting.abbreviated(ms: 66_600_000))))
    }
}
