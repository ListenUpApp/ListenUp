import CoreGraphics
import Foundation
import SwiftUI

/// Where everything stands on a screen that rests over a playing book, by the seconds since it began to.
///
/// Lengths are points of a 1920 by 1080 screen. Whoever draws it reads a place each frame and never rounds it, or it
/// would move in hops. The Android TV app moves by the same rules, and its tests expect the same values.
nonisolated enum RestMotion {
    static let screen = CGSize(width: 1920, height: 1080)

    /// How far everything in front stays from the edges, which some televisions cut off.
    static let safe = CGSize(width: 96, height: 54)

    /// The golden ratio, the number furthest from any fraction: a path this much slower down than across takes days to
    /// close.
    private static let golden = 1.618

    /// How close to its edges a drift comes. Just under 1, which rounds its turns off.
    private static let turnsBefore = 0.9985

    /// Where something that drifts stands after `travelled`, in `room` to move. It goes there and back at one pace, and
    /// its turns are rounded off, so that it never seems to stop or to bounce.
    ///
    /// - Parameter start: Where on its way, there and back, it begins: from 0 to 1.
    static func drifted(_ travelled: Double, room: Double, start: Double) -> Double {
        guard room > 0 else { return 0 }
        return room * acos(turnsBefore * cos(2 * .pi * (start + travelled / (2 * room)))) / .pi
    }

    private static let frontPace = 12.0

    /// Where something of this `size` stands in front.
    static func front(at seconds: Double, size: CGSize) -> CGPoint {
        CGPoint(
            x: safe.width
                + drifted(seconds * frontPace, room: screen.width - 2 * safe.width - size.width, start: 0.08),
            y: safe.height + drifted(
                seconds * frontPace / golden, room: screen.height - 2 * safe.height - size.height, start: 0.31
            )
        )
    }

    /// Larger than the screen, so that it can move under it.
    static let ground = CGSize(width: 2592, height: 1458)
    private static let groundPace = 5.0

    static func ground(at seconds: Double) -> CGPoint {
        CGPoint(
            x: -drifted(seconds * groundPace, room: ground.width - screen.width, start: 0.7),
            y: -drifted(seconds * groundPace / golden, room: ground.height - screen.height, start: 0.2)
        )
    }

    /// After how far the wall of covers repeats.
    static let wall = CGSize(width: 2460, height: 1640)
    /// So many of it, across and down, cover the screen wherever it stands.
    static let wallsShown = 2
    /// The wall is tilted about its top left corner.
    static let wallTilt = -8.0
    private static let alongRows = 14.0
    /// Without a pace across the rows too, the dark between them would stay on the same lines of the screen for hours.
    private static let acrossRows = 5.0
    private static let wallLeft = -160.0

    /// Where the top left corner of the tilted wall stands. It always goes the same way.
    static func wall(at seconds: Double) -> CGPoint {
        let tilt = wallTilt * .pi / 180
        let along = -(seconds * alongRows).truncatingRemainder(dividingBy: wall.width)
        let across = -(seconds * acrossRows).truncatingRemainder(dividingBy: wall.height)
        return CGPoint(
            x: wallLeft + cos(tilt) * along - sin(tilt) * across,
            y: sin(tilt) * along + cos(tilt) * across
        )
    }

    // MARK: - Without motion

    /// What a screen shows that holds still for those who want no motion: a picture that melts into the next every
    /// minute.
    struct StandingStill: Equatable {
        /// The seconds at which the picture behind is taken, and those for the one that melts in over it.
        let behind: Double
        let over: Double
        /// How much shows of the one over it, from 0 to 1.
        let overShows: Double
        /// Which of its places the front stands at, and how much of it shows.
        let turn: Int
        let frontShows: Double
    }

    private static let stays = 60.0
    private static let melts = 6.0

    static func still(at seconds: Double) -> StandingStill {
        let turn = Int((max(seconds, 0) / (stays + melts)).rounded(.down))
        let melted = (seconds - Double(turn) * (stays + melts) - stays) / melts
        let isEven = turn.isMultiple(of: 2)
        let shows = RestRules.eased(melted)
        // The two take turns, so that the one that melted in stays as it is.
        return StandingStill(
            behind: taken(isEven ? turn : turn + 1),
            over: taken(isEven ? turn + 1 : turn),
            overShows: isEven ? shows : 1 - shows,
            turn: melted > 0.5 ? turn + 1 : turn,
            frontShows: melted < 0 ? 1 : RestRules.eased(abs(2 * melted - 1))
        )
    }

    /// From when on the picture melts into the next, looked at after `seconds`: no later than that while it does.
    static func meltsFrom(_ seconds: Double) -> Double {
        max((max(seconds, 0) / (stays + melts)).rounded(.down) * (stays + melts) + stays, seconds)
    }

    /// When a picture that holds still has to be drawn again, once it was after `seconds`.
    ///
    /// - Parameter lightSettles: Until when the light over it changes.
    static func nextFrame(after seconds: Double, lightSettles: Double) -> Double {
        let melting = meltsFrom(seconds)
        guard melting <= seconds || seconds < lightSettles else { return melting }
        return seconds + 1 / 60
    }

    private static func taken(_ turn: Int) -> Double { Double(turn) * 97 + 20 }

    /// Where something of this `size` stands in front the `turn`th time.
    static func frontStill(turn: Int, size: CGSize) -> CGPoint {
        let place = RestRules.place(turn)
        return CGPoint(
            x: safe.width + place.x * max(screen.width - 2 * safe.width - size.width, 0),
            y: safe.height + place.y * max(screen.height - 2 * safe.height - size.height, 0)
        )
    }
}

/// The frames of a picture that holds still: every one while it melts into the next or its light changes, else none.
nonisolated struct StandingStillSchedule: TimelineSchedule {
    let began: Date
    /// Until when the light changes, in seconds since `began`.
    let lightSettles: Double

    func entries(from startDate: Date, mode: TimelineScheduleMode) -> UnfoldFirstSequence<Date> {
        sequence(first: startDate) { last in
            began.addingTimeInterval(
                RestMotion.nextFrame(after: last.timeIntervalSince(began), lightSettles: lightSettles)
            )
        }
    }
}

/// Something that goes from one amount to another, by the seconds of the screen's own clock.
nonisolated struct RestFade: Equatable {
    var from: Double
    var to: Double
    var began = 0.0
    var lasts = 0.0

    var ends: Double { began + lasts }

    func at(_ seconds: Double) -> Double {
        seconds >= ends ? to : from + (to - from) * RestRules.eased((seconds - began) / lasts)
    }

    /// From wherever it is at `seconds` on to `next`.
    func turned(to next: Double, at seconds: Double, lasts: Double) -> RestFade {
        RestFade(from: at(seconds), to: next, began: seconds, lasts: lasts)
    }
}

/// What the book in front does, which decides how dark the screen is.
nonisolated enum RestMood {
    case playing
    case paused
    /// The sleep timer pauses the book within a minute.
    case lastMinute

    /// How long the light takes to change to it.
    var settlesIn: Double { self == .playing ? 3 : 1 }
}

/// How dark the black sheet over the picture is, and how much shows of the words above it, from 0 to 1.
nonisolated struct RestLight: Equatable {
    let mood: RestMood
    var since = 0.0
    private var sheetBefore = 0.0
    private var wordsBefore = 1.0

    private static let dimsFor = 57.0
    private static let goesOutIn = 3.0

    init(mood: RestMood) { self.mood = mood }

    func sheet(at seconds: Double) -> Double { settled(sheetBefore, sheet(after: seconds - since), at: seconds) }

    func words(at seconds: Double) -> Double { settled(wordsBefore, words(after: seconds - since), at: seconds) }

    /// On from here in another `mood`.
    func turned(to mood: RestMood, at seconds: Double) -> RestLight {
        guard mood != self.mood else { return self }
        var next = RestLight(mood: mood)
        next.since = seconds
        next.sheetBefore = sheet(at: seconds)
        next.wordsBefore = words(at: seconds)
        return next
    }

    /// Until when it changes.
    var settles: Double { since + (mood == .lastMinute ? Self.dimsFor + Self.goesOutIn : mood.settlesIn) }

    private func settled(_ before: Double, _ after: Double, at seconds: Double) -> Double {
        before + (after - before) * RestRules.eased((seconds - since) / mood.settlesIn)
    }

    private func sheet(after passed: Double) -> Double {
        switch mood {
        case .playing: 0
        case .paused: 0.5
        case .lastMinute: 0.94 * RestRules.eased(passed / Self.dimsFor) + 0.06 * goneOut(passed)
        }
    }

    private func words(after passed: Double) -> Double {
        switch mood {
        case .playing: 1
        case .paused: 0.8
        case .lastMinute: (1 - 0.6 * min(max(passed / Self.dimsFor, 0), 1)) * (1 - goneOut(passed))
        }
    }

    private func goneOut(_ passed: Double) -> Double { RestRules.eased((passed - Self.dimsFor) / Self.goesOutIn) }
}
