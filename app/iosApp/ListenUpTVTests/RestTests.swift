import CoreGraphics
import Foundation
import SwiftUI
import Testing
@testable import ListenUpTV

@Suite("A screen that rests")
struct RestTests {
    @Test func restsSoonerOverABook() {
        #expect(RestRules.wait(isListening: true) == .seconds(120))
        #expect(RestRules.wait(isListening: false) == .seconds(300))
    }

    @Test func aPartsTimeIsSaidAsABooks() {
        let part = PartValue(name: "The Ferryman's Bell", startMs: 3_600_000, endMs: 10_800_000)
        #expect(part.timeLeft(at: 4_860_000) == DurationFormatting.timeLeft(ms: 5_940_000))
    }

    @Test func theTimeStandsApartFromALongChapter() {
        func place(chapter: String?, isListening: Bool = true, isLastMinute: Bool = false) -> RestWords.Place {
            RestWords.Place(
                chapter: chapter, left: "1 hr, 39 min left", isListening: isListening, isLastMinute: isLastMinute
            )
        }
        let chapter = "Chapter 4 · The Lamplighter's Daughter: Chapter the Fourth"
        #expect(place(chapter: chapter).before == chapter)
        #expect(place(chapter: chapter).left == "1 hr, 39 min left")
        #expect(place(chapter: nil).before == nil)
        let paused = place(chapter: chapter, isListening: false)
        #expect(paused.before == String(localized: "player.mini_paused"))
        #expect(paused.left == "1 hr, 39 min left")
        let ending = place(chapter: chapter, isLastMinute: true)
        #expect(ending.before == nil)
        #expect(ending.left == String(localized: "tv.sleep_pausing_soon"))
    }

    @Test func placesJumpAboutEvenly() {
        let places = (0..<3).map(RestRules.place)
        #expect(places.map(\.x) == [0.5, 0.25, 0.75])
        #expect(abs(places[0].y - 1.0 / 3) < 0.0001)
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

/// The same values stand in the Android TV app's tests, so that both televisions move alike.
@Suite("Where a resting screen's pictures stand")
struct RestMotionTests {
    private let front = CGSize(width: 620, height: 640)

    private func expect(_ place: CGPoint, _ x: Double, _ y: Double) {
        #expect(abs(place.x - x) < 0.0001)
        #expect(abs(place.y - y) < 0.0001)
    }

    @Test func aDriftGoesThereAndBackJustShortOfTheEdges() {
        #expect(abs(RestMotion.drifted(0, room: 100, start: 0) - 1.7437) < 0.0001)
        #expect(abs(RestMotion.drifted(50, room: 100, start: 0) - 50) < 0.0001)
        #expect(abs(RestMotion.drifted(100, room: 100, start: 0) - 98.2563) < 0.0001)
        #expect(abs(RestMotion.drifted(150, room: 100, start: 0) - 50) < 0.0001)
        #expect(abs(RestMotion.drifted(12_345.6, room: 1108, start: 0.08) - 772.7414) < 0.0001)
        #expect(RestMotion.drifted(500, room: 0, start: 0.3) == 0)
    }

    @Test func everythingStandsWhereItDoesOnAndroid() {
        expect(RestMotion.wall(at: 0), -160, 0)
        expect(RestMotion.wall(at: 60), -1033.5771, -180.1750)
        expect(RestMotion.wall(at: 3600), -1570.9986, -1417.4212)
        expect(RestMotion.wall(at: 28_800), -2542.1036, -998.1896)
        expect(RestMotion.ground(at: 60), -103.8110, -336.1131)
        expect(RestMotion.ground(at: 28_800), -211.4117, -58.3799)
        expect(RestMotion.front(at: 60, size: front), 992.5038, 68.3766)
        expect(RestMotion.front(at: 28_800, size: front), 179.5049, 61.7310)
    }

    @Test func withoutMotionAPictureStandsForAMinuteAndMelts() {
        #expect(RestMotion.still(at: 0)
            == .init(behind: 20, over: 117, overShows: 0, turn: 0, frontShows: 1))
        #expect(RestMotion.still(at: 59.9) == RestMotion.still(at: 0))
        #expect(RestMotion.still(at: 63)
            == .init(behind: 20, over: 117, overShows: 0.5, turn: 0, frontShows: 0))
        #expect(RestMotion.still(at: 66)
            == .init(behind: 214, over: 117, overShows: 1, turn: 1, frontShows: 1))
        expect(RestMotion.frontStill(turn: 0, size: front), 650, 164.6667)
    }

    @Test func withoutMotionFramesAreAskedForOnlyWhileSomethingChanges() {
        let settled = 3.0
        #expect(RestMotion.nextFrame(after: 1, lightSettles: settled) == 1 + 1.0 / 60)
        #expect(RestMotion.nextFrame(after: 3, lightSettles: settled) == 60)
        #expect(RestMotion.nextFrame(after: 60, lightSettles: settled) == 60 + 1.0 / 60)
        #expect(RestMotion.nextFrame(after: 66, lightSettles: settled) == 126)
        #expect(RestLight(mood: .playing).turned(to: .lastMinute, at: 100).settles == 160)
        let schedule = StandingStillSchedule(began: .distantPast, lightSettles: 0)
        let frames = schedule.entries(from: .distantPast, mode: .normal).prefix(2).map { $0 }
        #expect(frames == [.distantPast, .distantPast.addingTimeInterval(60)])
    }

    @Test func fourCopiesOfTheWallCoverTheScreen() {
        let tilt = -RestMotion.wallTilt * .pi / 180
        for second in stride(from: 0.0, through: 28_800, by: 7) {
            let corner = RestMotion.wall(at: second)
            for (x, y) in [(0.0, 0.0), (1920, 0), (0, 1080), (1920, 1080)] {
                let along = cos(tilt) * (x - corner.x) - sin(tilt) * (y - corner.y)
                let down = sin(tilt) * (x - corner.x) + cos(tilt) * (y - corner.y)
                #expect((0...(2 * RestMotion.wall.width)).contains(along))
                #expect((0...(2 * RestMotion.wall.height)).contains(down))
            }
        }
    }

    @Test func theLastMinuteGoesDarkWithoutAStep() {
        let light = RestLight(mood: .playing).turned(to: .lastMinute, at: 100)
        #expect(light.sheet(at: 100) == 0)
        #expect(light.words(at: 100) == 1)
        #expect(abs(light.sheet(at: 130) - 0.5071) < 0.0001)
        #expect(abs(light.words(at: 130) - 0.6842) < 0.0001)
        #expect(abs(light.sheet(at: 157) - 0.94) < 0.0001)
        #expect(abs(light.words(at: 157) - 0.4) < 0.0001)
        #expect(abs(light.sheet(at: 160) - 1) < 0.0001)
        #expect(light.words(at: 4000) == 0)
    }

    @Test func anExtendedTimerBringsTheLightBackFromWhereItWas() {
        let dark = RestLight(mood: .playing).turned(to: .lastMinute, at: 0)
        let extended = dark.turned(to: .playing, at: 30)
        #expect(abs(extended.sheet(at: 30) - dark.sheet(at: 30)) < 0.0001)
        #expect(extended.sheet(at: 33) == 0)
    }

    @Test func aFadeThatIsTurnedRoundGoesOnFromWhereItIs() {
        let coming = RestFade(from: 0, to: 1, began: 0, lasts: 2)
        #expect(coming.at(1) == 0.5)
        #expect(coming.turned(to: 0, at: 1, lasts: 1).at(1) == 0.5)
        #expect(coming.turned(to: 0, at: 1, lasts: 1).at(2) == 0)
    }
}

@Suite("The light of a cover on a resting screen")
struct CoverLightTests {
    private let side = 100

    /// Bars above and below, and beside, round something that is never even.
    private func cover(above: Int = 0, below: Int = 0, left: Int = 0, right: Int = 0) -> CoverDots {
        let bytes = (0..<(side * side)).flatMap { dot -> [UInt8] in
            let x = dot % side
            let y = dot / side
            let isBar = y < above || y >= side - below || x < left || x >= side - right
            return isBar ? [0, 0, 0, 255] : [UInt8((x * 97 + y * 61) % 256), 40, 90, 255]
        }
        return CoverDots(bytes: bytes, width: side, height: side)
    }

    @Test func evenBarsAreCutOff() {
        #expect(cover(above: 22, below: 21).withoutBars == CGRect(x: 0, y: 22, width: 100, height: 57))
        #expect(cover(left: 15, right: 15).withoutBars == CGRect(x: 15, y: 0, width: 70, height: 100))
    }

    @Test func whatWasDrawnThatWayIsLeftAlone() {
        let whole = CGRect(x: 0, y: 0, width: 100, height: 100)
        #expect(cover().withoutBars == whole)
        #expect(cover(above: 20).withoutBars == whole)
        #expect(cover(above: 20, below: 20, left: 20, right: 20).withoutBars == whole)
        #expect(CoverDots(bytes: Array(repeating: 255, count: 40_000), width: 100, height: 100).withoutBars == whole)
    }

    @Test func everyCoverGivesAboutTheSameLight() {
        #expect(abs(CoverDimming.front.share(light: 0.48) - 0.5) < 0.0001)
        #expect(CoverDimming.front.share(light: 0) == 0.62)
        #expect(abs(CoverDimming.wall.share(light: 0.46) - 0.25) < 0.0001)
        #expect(abs(CoverDimming.wall.share(light: 1) - 0.115) < 0.0001)
    }

    @Test func theGroundIsAsDarkForEveryCover() {
        let half = CoverGround.seedSide / 2
        let bytes = (0..<(CoverGround.seedSide * CoverGround.seedSide)).flatMap { dot -> [UInt8] in
            dot % CoverGround.seedSide < half ? [224, 128, 48, 255] : [48, 96, 208, 255]
        }
        let seed = CoverDots(bytes: bytes, width: CoverGround.seedSide, height: CoverGround.seedSide)
        let ground = CoverGround.dots(of: seed)
        let sums = stride(from: 0, to: ground.bytes.count, by: 4).reduce(into: [0.0, 0, 0]) { sums, start in
            for channel in 0..<3 { sums[channel] += Double(ground.bytes[start + channel]) }
        }
        let light = CoverDots.luma(sums) / 255 / Double(CoverGround.width * CoverGround.height)
        #expect(abs(light - 0.095) < 0.005)
    }
}
