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
