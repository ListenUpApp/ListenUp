import CoreGraphics
import Testing
@testable import ListenUpTV

@Suite("A screen that rests")
struct RestTests {
    @Test func restsSoonerOverABook() {
        #expect(RestRules.wait(isListening: true) == .seconds(120))
        #expect(RestRules.wait(isListening: false) == .seconds(300))
    }

    @Test func placesJumpAboutEvenly() {
        let places = (0..<3).map(RestRules.place)
        #expect(places.map(\.x) == [0.5, 0.25, 0.75])
        #expect(abs(places[0].y - 1.0 / 3) < 0.0001)
    }

    @Test func aDriftTurnsRoundAtTheEdges() {
        #expect(RestRules.drifted(0, room: 100, start: 0) == 0)
        #expect(RestRules.drifted(100, room: 100, start: 0) == 100)
        #expect(RestRules.drifted(150, room: 100, start: 0) == 50)
        #expect(RestRules.drifted(150, room: 0, start: 0) == 0)
    }

    @Test func threeCoversPassAtATime() {
        #expect(RestRules.passing(at: 0).map(\.number) == [0])
        #expect(RestRules.passing(at: 40).map(\.number) == [2, 1, 0])
        #expect(RestRules.passing(at: 100).map(\.number) == [6, 5, 4])
        #expect(RestRules.passing(at: 0)[0].alpha == 0)
    }

    @Test func aPaleCoverIsTurnedDownMore() {
        #expect(RestRules.dimmed(light: nil) == 0.35)
        #expect(RestRules.dimmed(light: 1) == 0.21)
        #expect(RestRules.dimmed(light: 0) == 0.5)
    }
}
