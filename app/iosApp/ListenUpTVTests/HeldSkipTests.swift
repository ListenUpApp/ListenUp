import Testing
@testable import ListenUpTV

@Suite("A skip that is held")
struct HeldSkipTests {
    private let chapter = ChapterSpan(startMs: 100_000, endMs: 400_000)

    private func target(from: Int64 = 200_000, step: Int64 = 10_000, after: Duration) -> Int64 {
        HeldSkip.target(fromMs: from, stepMs: step, heldFor: after, in: chapter)
    }

    @Test func goesOneSkipEveryQuarterSecond() {
        #expect(target(after: .milliseconds(250)) == 210_000)
        #expect(target(after: .seconds(1)) == 240_000)
    }

    @Test func goesTwiceAsFastAfterTwoSeconds() {
        #expect(target(after: .seconds(2)) == 280_000)
        #expect(target(after: .milliseconds(2_500)) == 320_000)
    }

    @Test func staysInTheChapter() {
        #expect(target(after: .seconds(60)) == 399_000)
        #expect(target(step: -10_000, after: .seconds(60)) == 100_000)
    }

    @Test func quickPressesNeverCountAsHolding() async throws {
        let held = HeldSkip()
        held.pressed(stepMs: 10_000, in: chapter) { 200_000 }
        #expect(held.released() == nil)
        held.pressed(stepMs: 10_000, in: chapter) { 200_000 }
        #expect(held.released() == nil)
        // Longer than it takes to count as held.
        try await Task.sleep(for: .milliseconds(700))
        #expect(held.targetMs == nil)
    }

    @Test func aTouchMovesThePlaceByHalfTheChapterAcrossThePad() {
        #expect(HeldSkip.scrubbed(fromMs: 200_000, by: 0.1, in: chapter) == 215_000)
        #expect(HeldSkip.scrubbed(fromMs: 200_000, by: -5, in: chapter) == 100_000)
    }
}
