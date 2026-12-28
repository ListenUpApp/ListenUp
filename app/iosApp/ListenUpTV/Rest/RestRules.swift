import CoreGraphics
import Foundation

/// When a screen that nobody touches goes dark, and where its picture stands then. A picture that stands still for hours
/// leaves its mark on an OLED screen.
enum RestRules {
    /// Sooner over a book, which plays on for hours.
    static func wait(isListening: Bool) -> Duration { isListening ? .seconds(120) : .seconds(300) }

    /// Points a second.
    static let driftAcross = 11.0
    /// Slower down than across by the golden ratio, the number furthest from any fraction, so the path takes days to
    /// come round to where it began.
    static let driftDown = driftAcross / 1.618

    /// Where something that drifts stands after so far, in the room it has to move. It turns round at the edges and
    /// keeps its pace there: lingering would light them longer than the rest.
    ///
    /// - Parameter start: Where on its way, there and back, it begins: from 0 to 1.
    static func drifted(_ travelled: Double, room: Double, start: Double) -> Double {
        guard room > 0 else { return 0 }
        let way = (start + travelled / (2 * room)).truncatingRemainder(dividingBy: 1)
        return room * (way < 0.5 ? 2 * way : 2 - 2 * way)
    }

    /// Where the picture stands the `turn`th time, from 0 to 1 across and down. It jumps about, yet covers the screen
    /// evenly: a Halton sequence in bases 2 and 3 (https://en.wikipedia.org/wiki/Halton_sequence).
    static func place(_ turn: Int) -> CGPoint {
        CGPoint(x: halton(turn + 1, base: 2), y: halton(turn + 1, base: 3))
    }

    private static func halton(_ index: Int, base: Int) -> Double {
        var left = index
        var share = 1.0
        var place = 0.0
        while left > 0 {
            share /= Double(base)
            place += share * Double(left % base)
            left /= base
        }
        return place
    }

    /// One cover among those that come and go while nothing plays.
    struct Passing: Identifiable {
        /// Counts up from 0 as they come.
        let number: Int
        /// From 0 to 1, over the room there is.
        let across: Double
        let down: Double
        /// How far through its stay it is, from 0 to 1.
        let passed: Double
        let alpha: Double

        var id: Int { number }
        /// They pass each other: one goes down as the next goes up.
        var slide: Double { number.isMultiple(of: 2) ? 1 - passed : passed }
    }

    private static let stay = 45.0
    private static let every = 15.0
    private static let fade = 6.0

    /// The covers on the screen: a new one every quarter of a minute, three at a time. Steps of the golden ratio across,
    /// and of its relative in two dimensions down, keep any three apart and in time light every place alike.
    static func passing(at seconds: Double) -> [Passing] {
        let latest = Int(seconds / every)
        return stride(from: latest, through: max(0, latest - 2), by: -1).compactMap { number in
            let age = seconds - Double(number) * every
            guard age < stay else { return nil }
            return Passing(
                number: number,
                across: (Double(number) * 0.381966 + 0.2).truncatingRemainder(dividingBy: 1),
                down: (Double(number) * 0.7548777 + 0.5).truncatingRemainder(dividingBy: 1),
                passed: age / stay,
                alpha: eased(age / fade) * eased((stay - age) / fade)
            )
        }
    }

    private static func eased(_ share: Double) -> Double {
        let share = min(max(share, 0), 1)
        return share * share * (3 - 2 * share)
    }

    /// How much of a cover shows on a dark screen. A pale one is turned down more, so none is brighter than another.
    ///
    /// - Parameter light: How bright the cover is, from 0 to 1, or nil when that isn't known.
    static func dimmed(light: Double?) -> Double {
        guard let light else { return 0.35 }
        return min(max(0.21 / max(light, 0.01), 0.2), 0.5)
    }
}
