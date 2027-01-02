import Foundation
import ListenupContract
import Testing
import Shared
@testable import ListenUp

/// Pure mapping tests for the Home wrappers. These construct the KMP domain types
/// directly (they're exported to `Shared`) and exercise the testable mapping
/// initializers — no live ViewModel or flow needed.
@Suite("HomeWrapper mapping")
struct HomeWrapperTests {

    // MARK: - ContinueItem (Ready)

    @Test func continueItemMapsReadyBook() {
        let book = ContinueListeningBook(
            bookId: "book-1",
            title: "The Way of Kings",
            authorNames: "Brandon Sanderson",
            narratorNames: "Michael Kramer, Kate Reading",
            narratedByAi: false,
            coverPath: "/covers/wok.jpg",
            coverHash: nil,
            // 42% through: the progress and percent both come from the position, by the shared rule.
            currentPositionMs: 4_200,
            totalDurationMs: 10_000,
            lastPlayedAtMs: 1_760_000_000_000,
            isDownloaded: true,
            part: nil
        )
        let item = ContinueItem(from: ContinueListeningItemReady(bookId: "book-1", book: book))

        #expect(item.id == "book-1")
        #expect(item.title == "The Way of Kings")
        #expect(item.author == "Brandon Sanderson")
        #expect(item.coverPath == "/covers/wok.jpg")
        // progress crosses as Float → Double; allow for float widening imprecision.
        #expect(abs(item.progress - 0.42) < 0.0001)
        #expect(item.progressPercent == 42)
        // timeLeft is the KMP computed `timeRemainingFormatted` passed straight through.
        #expect(item.timeLeft == book.timeRemainingFormatted)
        #expect(item.isLoading == false)
        #expect(item.narrators == "Michael Kramer, Kate Reading")
        #expect(item.isDownloaded == true)
        #expect(item.lastPlayedAt == Date(timeIntervalSince1970: 1_760_000_000))
        #expect(item.remainingMs == 5_800)
        #expect(item.totalMs == 10_000)
    }

    @Test func aBookLeftInAStoryIsThatStorysCard() {
        let book = clBook("a", story: "The Ferryman's Bell")
        let item = ContinueItem(from: ContinueListeningItemReady(bookId: "a", book: book))
        #expect(item.id == "a")
        #expect(item.title == "The Ferryman's Bell")
        #expect(item.byline == "from Book a")
        #expect(abs(item.progress - 0.45) < 0.0001)
        #expect(item.progressPercent == 45)
        #expect(item.remainingMs == 5_940_000)
        #expect(item.timeLeft == "1 hr 39 min left")

        let row = CarPlayRows.continueListening(from: [item])[0]
        #expect(row.title == "The Ferryman's Bell")
        #expect(row.detailText == "from Book a • 1 hr 39 min left")
    }

    @Test func aStoryCalledTheSameAsItsBookIsAPartOfTheBook() {
        let item = ContinueItem(from: ContinueListeningItemReady(bookId: "a", book: clBook("a", story: "Book a")))
        #expect(item.byline == "Part of the book")
    }

    @Test func aBookNarratedByAiSaysSoWhereANarratorWouldBe() {
        let ai = ContinueItem(from: ContinueListeningItemReady(bookId: "a", book: clBook("a", narratedByAi: true)))
        #expect(ai.narratorLine == "Narrated by AI")
        #expect(ContinueItem(from: ContinueListeningItemReady(bookId: "a", book: clBook("a"))).narratorLine == nil)
        #expect(NextBookItem(from: next("b", narratedByAi: true)).narratorLine == "Narrated by AI")
        #expect(NextBookItem(from: next("b")).narratorLine == "Read by Kate Reading")
    }

    // MARK: - ContinueItem (Loading skeleton)

    @Test func continueItemMapsLoadingSkeleton() {
        let item = ContinueItem(from: ContinueListeningItemLoading(bookId: "book-pending"))

        #expect(item.id == "book-pending")
        #expect(item.isLoading == true)
        #expect(item.title.isEmpty)
        #expect(item.author.isEmpty)
        #expect(item.coverPath == nil)
        #expect(item.progress == 0)
        #expect(item.progressPercent == 0)
        #expect(item.timeLeft.isEmpty)
    }

    // MARK: - ShelfItem

    @Test func shelfItemMapsFields() {
        let shelf = Shelf(
            id: ShelfId(value: "shelf-1"),
            name: "To Read",
            description: nil,
            isPrivate: false,
            ownerId: "user-1",
            ownerDisplayName: "Simon",
            bookCount: 7,
            totalDurationSeconds: 9_000,
            createdAtMs: 0,
            updatedAtMs: 0,
            covers: [ShelfCover(bookId: "b1", coverPath: "/a.jpg", coverHash: "h1")]
        )
        let item = ShelfItem(from: shelf)

        #expect(item.id == "shelf-1")
        #expect(item.name == "To Read")
        #expect(item.bookCount == 7)
        // durationLabel is the KMP computed `formattedDuration` (9000s = 2h 30m).
        #expect(item.durationLabel == shelf.formattedDuration)
        #expect(item.durationLabel == "2h 30m")
        #expect(item.covers.map(\.bookId) == ["b1"])
        #expect(item.isPrivate == false)
        #expect(item.totalSeconds == 9_000)
    }

    // MARK: - HomeStatsData

    @Test func homeStatsDataMapsFields() {
        let data = HomeStatsUiStateData(
            totalSecondsThisWeek: 9_000,
            currentStreakDays: 3,
            longestStreakDays: 5,
            dailyBuckets: [
                DayBucket(dayOffsetFromToday: 0, totalSeconds: 1_800, date: "2026-12-16"),
                DayBucket(dayOffsetFromToday: 1, totalSeconds: 3_600, date: "2026-12-15")
            ],
            topGenres: [
                GenreShare(genreName: "Fantasy", totalSeconds: 6_000),
                GenreShare(genreName: "Sci-Fi", totalSeconds: 3_000)
            ]
        )
        let mapped = HomeStatsData(from: data)

        // listenTimeLabel is the KMP computed `formattedListenTime` (9000s = 2h 30m).
        #expect(mapped.listenTimeLabel == data.formattedListenTime)
        #expect(mapped.listenTimeLabel == "2h 30m")
        #expect(mapped.streakChipDays == 3)
        #expect(mapped.bestStreakDays == 5)

        #expect(mapped.days.count == 2)
        #expect(mapped.days[0].dayOffset == 0)
        #expect(mapped.days[0].isoDayOfWeek == 3)
        #expect(mapped.days[1].isoDayOfWeek == 2)
        #expect(mapped.days.map(\.date) == ["2026-12-16", "2026-12-15"])
        #expect(mapped.days[0].seconds == 1_800)
        #expect(mapped.days[1].seconds == 3_600)
        // maxDaySeconds is the KMP computed scaling helper (max across buckets).
        #expect(mapped.maxDaySeconds == 3_600)

        #expect(mapped.genres.count == 2)
        #expect(mapped.genres[0].name == "Fantasy")
        #expect(mapped.genres[0].seconds == 6_000)
        #expect(mapped.genres[0].percent == 66)
        #expect(mapped.genres[1].percent == 33)
        #expect(mapped.hasGenreData == true)
    }

    @Test func homeStatsDataHasNoGenresWhenEmpty() {
        let data = HomeStatsUiStateData(
            totalSecondsThisWeek: 0,
            currentStreakDays: 0,
            longestStreakDays: 0,
            dailyBuckets: [],
            topGenres: []
        )
        let mapped = HomeStatsData(from: data)

        #expect(mapped.hasGenreData == false)
        #expect(mapped.streakChipDays == nil)
        #expect(mapped.bestStreakDays == nil)
        #expect(mapped.maxDaySeconds == 0)
    }

    /// A lapsed streak (current 0, longest > 0) shows no chip, and the past best survives the map for the footer's
    /// "Best streak 9 days" — never a misleading "0-day streak".
    @Test func homeStatsDataCarriesPastStreakWhenCurrentIsZero() {
        let data = HomeStatsUiStateData(
            totalSecondsThisWeek: 0,
            currentStreakDays: 0,
            longestStreakDays: 9,
            dailyBuckets: [],
            topGenres: []
        )
        let mapped = HomeStatsData(from: data)

        #expect(mapped.streakChipDays == nil)
        #expect(mapped.bestStreakDays == 9)
    }

    // MARK: - Week chart labels

    /// The label is the bucket's own weekday, counted in the stats zone, never this device's clock: ISO numbers
    /// Monday 1 … Sunday 7, while Foundation's symbols start at Sunday.
    @Test func aChartBarIsLabelledWithItsBucketsWeekday() {
        let symbols = Calendar.autoupdatingCurrent.veryShortStandaloneWeekdaySymbols
        #expect(DailyListeningChart.label(isoDayOfWeek: 1) == symbols[1])
        #expect(DailyListeningChart.label(isoDayOfWeek: 4) == symbols[4])
        #expect(DailyListeningChart.label(isoDayOfWeek: 7) == symbols[0])
        #expect(DailyListeningChart.label(for: DayBar(dayOffset: 3, isoDayOfWeek: 7, seconds: 0)) == symbols[0])
    }

    @Test func todaysBarSaysToday() {
        #expect(DailyListeningChart.label(for: DayBar(dayOffset: 0, isoDayOfWeek: 4, seconds: 0))
            == String(localized: "home.today"))
    }

    // MARK: - HomeReady

    /// The greeting is worded on iOS from the part of the day and the first name; `HomeReady` carries those two,
    /// never a pre-worded string (H2).
    @Test func homeReadyMapsTimeOfDayAndFirstName() {
        let ready = HomeUiStateReady(
            myShelves: [],
            isSyncing: false,
            isBuildingInitialLibrary: false,
            isLibraryArriving: false,
            scanProgress: nil,
            timeOfDay: TimeOfDay.Evening,
            firstName: "Simon",
            slot: HomeSlotAbsent.shared,
            continueListening: [],
            upNext: [],
            connectivity: HomeConnectivity.Online,
            continueListeningError: nil
        )
        let mapped = HomeReady(from: ready)

        #expect(mapped.timeOfDay == .evening)
        #expect(mapped.firstName == "Simon")
        #expect(mapped.slot == .absent)
        #expect(mapped.connectivity == .online)
        #expect(mapped.continueListeningError == nil)
    }

    // MARK: - Slot

    private func clBook(_ id: String, narratedByAi: Bool = false, story: String? = nil) -> ContinueListeningBook {
        let part = story.map {
            BookPartInProgress(part: BookPart(entryId: "story", name: $0), percent: 45, remainingMs: 5_940_000)
        }
        return ContinueListeningBook(
            bookId: id, title: "Book \(id)", authorNames: "A. Writer", narratorNames: nil,
            narratedByAi: narratedByAi, coverPath: nil, coverHash: nil, currentPositionMs: 1_000,
            totalDurationMs: 2_000, lastPlayedAtMs: 0, isDownloaded: false, part: part
        )
    }

    private func next(
        _ id: String, order: NextInOrder? = nil, narratedByAi: Bool = false, part: BookPart? = nil
    ) -> NextInSeries {
        NextInSeries(
            bookId: id, title: "Words of Radiance", coverPath: nil, coverHash: nil,
            narratorNames: narratedByAi ? nil : "Kate Reading", narratedByAi: narratedByAi,
            seriesName: "The Stormlight Archive", sequenceLabel: "2", durationMs: 173_700_000, order: order,
            part: part
        )
    }

    @Test func theLoadedBookIsFirstInContinueListening() {
        // The shared rule puts the loaded book first (`continueListeningOf`); the wrapper keeps that order.
        let ready = HomeUiStateReady(
            myShelves: [], isSyncing: false,
            isBuildingInitialLibrary: false, isLibraryArriving: false,
            scanProgress: nil, timeOfDay: TimeOfDay.Morning, firstName: nil,
            slot: HomeSlotAbsent.shared,
            continueListening: [
                ContinueListeningItemReady(bookId: "loaded", book: clBook("loaded")),
                ContinueListeningItemReady(bookId: "other", book: clBook("other"))
            ],
            upNext: [],
            connectivity: HomeConnectivity.Online,
            continueListeningError: nil
        )
        #expect(HomeReady(from: ready).continueListening.map(\.id) == ["loaded", "other"])
    }

    @Test func slotMapsJustFinished() {
        let card = FinishedCard(
            book: FinishedBook(
                bookId: "done", title: "The Way of Kings", authorNames: "Brandon Sanderson",
                coverPath: nil, coverHash: nil, durationMs: 163_800_000
            ),
            startedAtMs: 1_757_000_000_000,
            finishedAtMs: 1_760_000_000_000,
            yourHalfStars: 8,
            next: next("words"),
            alsoFinished: AlsoFinished(names: ["Maya", "Tom"], othersCount: 1)
        )
        guard case .justFinished(let finished) = HomeSlotItem(from: HomeSlotJustFinished(card: card)) else {
            Issue.record("expected justFinished"); return
        }
        #expect(finished.bookId == "done")
        #expect(finished.finishedAt == Date(timeIntervalSince1970: 1_760_000_000))
        #expect(finished.startedAt == Date(timeIntervalSince1970: 1_757_000_000))
        #expect(finished.yourHalfStars == 8)
        #expect(finished.next?.id == "words")
        #expect(finished.alsoFinishedNames == ["Maya", "Tom"])
        #expect(finished.alsoFinishedOthers == 1)
    }

    @Test func slotMapsTheQuietKinds() {
        #expect(HomeSlotItem(from: HomeSlotAbsent.shared) == .absent)
        #expect(HomeSlotItem(from: HomeSlotFirstSync.shared) == .firstSync)
        #expect(HomeSlotItem(from: HomeSlotNothingInProgress(candidate: nil)) == .nothingInProgress(nil))
        let newListener = HomeSlotItem(from: HomeSlotNewListener(
            covers: [ShelfCover(bookId: "n1", coverPath: "/c/n1.jpg", coverHash: "h1")]
        ))
        guard case .newListener(let covers) = newListener else { Issue.record("expected newListener"); return }
        #expect(covers.map(\.bookId) == ["n1"])
    }

    @Test func readyCarriesTheContinueListeningErrorMessage() {
        let ready = HomeUiStateReady(
            myShelves: [], isSyncing: false,
            isBuildingInitialLibrary: false, isLibraryArriving: false,
            scanProgress: nil, timeOfDay: TimeOfDay.Morning, firstName: nil,
            slot: HomeSlotAbsent.shared,
            continueListening: [ContinueListeningItemReady(bookId: "b", book: clBook("b"))],
            upNext: [],
            connectivity: HomeConnectivity.ServerUnreachable,
            continueListeningError: UnexpectedClientError(correlationId: nil, debugInfo: nil)
        )
        let mapped = HomeReady(from: ready)
        #expect(mapped.continueListeningError == "Something went wrong in the app.")
        #expect(mapped.continueListening.map(\.id) == ["b"])
        #expect(mapped.connectivity == .serverUnreachable)
    }

    @Test func connectivityMapsEveryCaseIncludingALocalNetworkBlock() {
        #expect(HomeConnectivityState(kmp: HomeConnectivity.Online) == .online)
        #expect(HomeConnectivityState(kmp: HomeConnectivity.Offline) == .offline)
        #expect(HomeConnectivityState(kmp: HomeConnectivity.ServerUnreachable) == .serverUnreachable)
        #expect(HomeConnectivityState(kmp: HomeConnectivity.LocalNetworkBlocked) == .localNetworkBlocked)
        let blocked = HomeReady(from: ready(connectivity: HomeConnectivity.LocalNetworkBlocked))
        #expect(blocked.connectivity == .localNetworkBlocked)
        #expect(blocked.isOffline)
    }

    @Test func statsCarryTheOneStreakRule() {
        let data = HomeStatsUiStateData(
            totalSecondsThisWeek: 0, currentStreakDays: 0, longestStreakDays: 9, dailyBuckets: [], topGenres: []
        )
        let mapped = HomeStatsData(from: data)
        #expect(mapped.streakChipDays == nil)
        #expect(mapped.bestStreakDays == 9)
    }

    // MARK: - Every state

    private func scan(books: Int32, total: Int32) -> ScanProgressState {
        ScanProgressState(
            phase: "analyzing", current: books, total: total, added: 0, updated: 0, removed: 0,
            filesTotal: 0, books: books, booksTotal: total, authors: 0, durationMs: 0, currentFile: nil,
            recentBooks: [], startedAtMs: 0
        )
    }

    private func ready(
        isLibraryArriving: Bool = false,
        scanProgress: ScanProgressState? = nil,
        continueListening: [ContinueListeningItem] = [],
        upNext: [UpNextCard] = [],
        connectivity: HomeConnectivity = HomeConnectivity.Online
    ) -> HomeUiStateReady {
        HomeUiStateReady(
            myShelves: [], isSyncing: false,
            isBuildingInitialLibrary: false, isLibraryArriving: isLibraryArriving,
            scanProgress: scanProgress, timeOfDay: TimeOfDay.Morning, firstName: nil,
            slot: HomeSlotFirstSync.shared, continueListening: continueListening,
            upNext: upNext,
            connectivity: connectivity,
            continueListeningError: nil
        )
    }

    @Test func readyCarriesTheLibraryArrivingAndTheScanCount() {
        let mapped = HomeReady(from: ready(isLibraryArriving: true, scanProgress: scan(books: 412, total: 1280)))
        #expect(mapped.isLibraryArriving)
        #expect(mapped.arrivalCount == ArrivalCount(done: 412, total: 1280))
        #expect(HomeReady(from: ready(scanProgress: scan(books: 3, total: 0))).arrivalCount == nil)
    }

    @Test func anErrorKeepsThePartOfTheDay() {
        let error = UnexpectedClientError(correlationId: nil, debugInfo: nil)
        let phase = HomePhase(error: HomeUiStateError(error: error, timeOfDay: TimeOfDay.Evening))
        guard case .error(_, let timeOfDay) = phase else { Issue.record("expected error"); return }
        #expect(timeOfDay == .evening)
    }

    @Test func aContinueItemKnowsWhenItNeedsAConnection() {
        let item = ContinueListeningItemReady(bookId: "babel", book: clBook("babel"))
        #expect(ContinueItem(from: item, connectivity: HomeConnectivity.Offline).needsConnection)
        #expect(ContinueItem(from: item, connectivity: HomeConnectivity.ServerUnreachable).needsConnection)
        #expect(ContinueItem(from: item, connectivity: HomeConnectivity.LocalNetworkBlocked).needsConnection)
        #expect(!ContinueItem(from: item, connectivity: HomeConnectivity.Online).needsConnection)
        let mapped = HomeReady(from: ready(continueListening: [item], connectivity: HomeConnectivity.Offline))
        #expect(mapped.continueListening.first?.needsConnection == true)
    }

    // MARK: - Up Next

    @Test func upNextCardsComeWithTheirOrderAndKeepTheRowOnTheirOwn() {
        let mapped = HomeReady(from: ready(upNext: [upNextCard()], connectivity: HomeConnectivity.Online))
        #expect(mapped.upNext.map(\.id) == ["ultimate"])
        #expect(mapped.upNext.first?.bookId == "alloy")
        #expect(mapped.upNext.first?.seriesId == "cosmere")
        #expect(mapped.upNext.first?.needsConnection == false)
        #expect(mapped.blocks(isWide: false).contains(.continueListening))
        #expect(!HomeReady(from: ready()).blocks(isWide: false).contains(.continueListening))
    }

    @Test func anUpNextCardSaysWhenItNeedsAConnection() {
        let offline = HomeConnectivity.Offline
        #expect(UpNextItem(from: upNextCard(), connectivity: offline).needsConnection)
        #expect(!UpNextItem(from: upNextCard(isDownloaded: true), connectivity: offline).needsConnection)
    }

    @Test func anUpNextStoryLeftHalfwaySaysHowFarItWasHeard() {
        let bell = BookPart(entryId: "bell", name: "The Ferryman's Bell")
        let card = ElsewhereFixture.upNextCard(
            title: "Low Water", part: bell,
            inProgress: BookPartInProgress(part: bell, percent: 45, remainingMs: 5_940_000)
        )
        let story = UpNextItem(from: card, connectivity: HomeConnectivity.Online)
        #expect(story.heard?.fraction == 0.45)
        let left = HomeCardText.timeLeft(remainingMs: 5_940_000)
        #expect(UpNextText.label(story).hasSuffix("45 percent listened, \(left)"))

        let offline = UpNextItem(from: card, connectivity: HomeConnectivity.Offline)
        #expect(!UpNextText.label(offline).contains(left))
        #expect(UpNextItem(from: upNextCard(), connectivity: HomeConnectivity.Online).heard == nil)
    }

    @Test func anUpNextStorySaysWhichBookItIsFrom() {
        let story = UpNextItem(from: ElsewhereFixture.upNextStory(), connectivity: HomeConnectivity.Online)
        #expect(story.title == "The Ferryman's Bell")
        #expect(story.from == "from Low Water and Other Stories")
        #expect(story.part == PartToPlay(entryId: "bell", bookTitle: "Low Water and Other Stories"))

        let namesake = UpNextItem(
            from: ElsewhereFixture.upNextStory("Low Water", from: "Low Water"), connectivity: HomeConnectivity.Online
        )
        #expect(namesake.from == "Part of the book")

        let book = UpNextItem(from: upNextCard(), connectivity: HomeConnectivity.Online)
        #expect(book.title == "The Alloy of Law")
        #expect(book.from == nil && book.part == nil)
    }

    @Test func aNextBookIsNamedAfterTheOrderItComesFrom() {
        let inOrder = NextBookItem(from: next("words", order: NextInOrder(name: "Ultimate Read Order", number: 7)))
        #expect(UpNextText.nextInSeries(inOrder) == "Next in Ultimate Read Order")
        #expect(UpNextText.nextInASeries(inOrder) == "Next in Ultimate Read Order")
        let inSeries = NextBookItem(from: next("words"))
        #expect(UpNextText.nextInSeries(inSeries) == String(localized: "home.next_in_series_ios"))
        #expect(UpNextText.nextInASeries(inSeries) == String(localized: "home.next_in_a_series"))
    }

    @Test func aStoryThatIsNextHasItsOwnNameAndNotItsBooksNumber() {
        let story = NextBookItem(from: next(
            "words", order: NextInOrder(name: "Ultimate Read Order", number: 7),
            part: BookPart(entryId: "bell", name: "The Ferryman's Bell")
        ))
        #expect(story.title == "The Ferryman's Bell")
        #expect(story.from == "from Words of Radiance")
        #expect(story.sequenceLabel == nil)
        #expect(story.playTitle == "Play Next")
        #expect(story.spokenPlayTitle == "Play Next: The Ferryman's Bell")
        #expect(story.part == PartToPlay(entryId: "bell", bookTitle: "Words of Radiance"))

        let book = NextBookItem(from: next("words"))
        #expect(book.title == "Words of Radiance" && book.sequenceLabel == "2")
        #expect(book.from == nil && book.part == nil)
        #expect(book.playTitle == "Play Next Book")
        #expect(book.spokenPlayTitle == "Play Next Book: Words of Radiance")
    }

    private func upNextCard(isDownloaded: Bool = false) -> UpNextCard {
        ElsewhereFixture.upNextCard(isDownloaded: isDownloaded)
    }

    @Test func readyCarriesTheSharedOfflineAndStripSignals() {
        let quiet = HomeReady(from: ready())
        #expect(!quiet.isOffline)
        #expect(!quiet.showsArrivalStrip)
        let scanning = HomeReady(
            from: ready(scanProgress: scan(books: 1, total: 2), connectivity: HomeConnectivity.Offline)
        )
        #expect(scanning.isOffline)
        #expect(scanning.showsArrivalStrip)
    }

    @Test func shelvesLoadWhileTheLibraryArrives() {
        #expect(HomeReady(from: ready(isLibraryArriving: true)).showsShelvesLoading)
        #expect(!HomeReady(from: ready()).showsShelvesLoading)
    }
}
