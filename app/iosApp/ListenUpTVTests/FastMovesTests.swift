import Foundation
import Testing
@testable import ListenUpTV

@Suite("Moving fast along a list")
struct FastMovesTests {
    private func moves(every gap: TimeInterval, times: Int) -> [Bool] {
        var moves = FastMoves()
        return (0..<times).map { moves.move(at: Date(timeIntervalSince1970: Double($0) * gap)) }
    }

    @Test func aHeldButtonShowsTheLetterAfterAFewSteps() {
        #expect(moves(every: 0.1, times: 6) == [false, false, false, false, true, true])
    }

    @Test func lookingFromBookToBookNeverDoes() {
        #expect(!moves(every: 0.5, times: 10).contains(true))
    }

    @Test func aPlaceFilesUnderTheLetterThatBeganLast() {
        let runs = [
            LetterRun(letter: "A", firstIndex: 0, count: 2), LetterRun(letter: "S", firstIndex: 2, count: 3)
        ]
        #expect(LetterRun.letter(at: 1, in: runs) == "A")
        #expect(LetterRun.letter(at: 4, in: runs) == "S")
        #expect(LetterRun.letter(at: 0, in: []) == nil)
    }
}
