import Testing
@testable import ListenUpTV

@Suite("The player")
struct PlayerPageTests {
    private let part = PartValue(name: "The Ferryman", startMs: 1_000, endMs: 5_000)

    private func loaded(_ change: (inout PlayerSnapshot) -> Void = { _ in }) -> PlayerSnapshot {
        var snapshot = PlayerSnapshot()
        snapshot.isVisible = true
        change(&snapshot)
        return snapshot
    }

    @Test func aBookThatPlaysShowsItsControls() {
        #expect(PlayerPage(loaded { $0.isPlaying = true }, part: .wholeBook, isSlow: false) == .controls)
    }

    @Test func gettingReadyIsOnlyMentionedOnceItTakesAWhile() {
        let preparing = loaded { $0.isPreparing = true }
        #expect(PlayerPage(preparing, part: .wholeBook, isSlow: false) == .controls)
        #expect(PlayerPage(preparing, part: .wholeBook, isSlow: true) == .starting)
    }

    @Test func aDroppedConnectionHasAPage() {
        #expect(PlayerPage(loaded { $0.isReconnecting = true }, part: .wholeBook, isSlow: false) == .reconnecting)
    }

    @Test func theEndOfAPartIsNotTheEndOfTheBook() {
        let ended = PartEndedValue(part: part, next: nil, completedOrder: nil, book: .keepPlaying, isTimerUp: false)
        let finished = loaded { $0.isFinished = true }
        #expect(PlayerPage(finished, part: .ended(ended), isSlow: false) == .partFinished(ended))
        // What comes after it is read in a moment.
        #expect(PlayerPage(finished, part: .playing(part, canComeBack: false), isSlow: false) == .waiting)
    }

    @Test func aPartSaysWhatIsLeftOfIt() {
        #expect(part.leftMs(at: 2_000) == 3_000)
        #expect(part.leftMs(at: 9_000) == 0)
        #expect(part.leftMs(at: 0) == 4_000)
    }

    @Test func aPartsChaptersAreFoundInTheBooks() {
        let rows = [0, 1_000, 3_000, 5_000].map { ChapterRowModel(id: "\($0)", title: "", startMs: $0, durationMs: 1) }
        #expect(part.chapters(in: rows) == 1...2)
        #expect(PartValue(name: "", startMs: 8_000, endMs: 9_000).chapters(in: rows) == nil)
    }

    @Test func theSleepTimerNeverSaysLessThanItHas() {
        #expect(PlayerWords.minutes(61_000, isEndOfChapter: false) == 2)
        #expect(PlayerWords.minutes(1, isEndOfChapter: false) == 1)
        #expect(PlayerWords.minutes(119_000, isEndOfChapter: true) == 1)
    }

    @Test func aRatingMovesByHalfAStarFromOneToFive() {
        #expect(StarRating.moved(0, by: 1) == 2)
        #expect(StarRating.moved(2, by: 1) == 3)
        #expect(StarRating.moved(2, by: -1) == 2)
        #expect(StarRating.moved(10, by: 1) == 10)
        #expect((0..<5).map { StarRating.symbol(at: $0, halfStars: 5) }
            == ["star.fill", "star.fill", "star.leadinghalf.filled", "star", "star"])
    }
}

struct ChapterPlaceTests {
    private var lines: [ChapterLineValue] {
        var lines = (0..<5).map {
            ChapterLineValue(id: "\($0)", number: $0 + 1, title: "\($0)", durationMs: 1, startMs: 0)
        }
        lines[0].book = "The War of the Worlds"
        lines[0].part = BookPartHeader(title: "Part One", chapterId: "0", chapterCount: 2, durationMs: 1)
        lines[2].part = BookPartHeader(
            title: "Part Two", chapterId: "2", chapterCount: 0, durationMs: 1, mergedIndex: 2
        )
        lines[3].book = "The Time Machine"
        return lines
    }

    @Test func itSaysTheBookAndPartAndCountsOnlyThatBook() throws {
        let place = try #require(ChapterPlace(of: "1", in: lines))
        #expect(place.book == "The War of the Worlds")
        #expect(place.part == "Part One")
        #expect(place.total == 3)
    }

    @Test func aNewBookLeavesTheLastOnesPartBehind() throws {
        let place = try #require(ChapterPlace(of: "4", in: lines))
        #expect(place.book == "The Time Machine")
        #expect(place.part == nil)
        #expect(place.total == 2)
    }

    @Test func aBookWithoutHeadingsHasOnlyItsCount() throws {
        let plain = (0..<3).map {
            ChapterLineValue(id: "\($0)", number: $0 == 1 ? nil : $0, title: "", durationMs: 1, startMs: 0)
        }
        let place = try #require(ChapterPlace(of: "2", in: plain))
        #expect(place.book == nil && place.part == nil)
        #expect(place.total == 2)
        #expect(ChapterPlace(of: "9", in: plain) == nil)
    }
}
