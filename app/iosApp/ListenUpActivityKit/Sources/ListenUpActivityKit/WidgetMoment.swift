import Foundation
import WidgetKit

/// The kinds iOS knows the widget and the control by.
public enum WidgetKinds {
    public static let nowListening = "com.calypsan.listenup.client.NowListening"
    /// The kind the control had when it only resumed, kept so one already placed stays where it is.
    public static let nowListeningControl = "com.calypsan.listenup.client.ResumeAudiobook"
}

/// One picture of the widget, from `date` on.
public struct WidgetMoment: TimelineEntry, Equatable {
    /// How long a widget goes on saying "playing" without hearing from the app. The app says so again well within it
    /// while it plays, so only an app that died while playing lets it run out.
    public static let playingIsTrustedFor: TimeInterval = 30 * 60

    public let date: Date
    /// What to draw, or nil before the app has written anything.
    public let content: WidgetContent?

    public init(date: Date, content: WidgetContent?) {
        self.date = date
        self.content = content
    }

    /// The timeline for `snapshot`: what it says and, while it says "playing", the moment that stops being believed.
    public static func timeline(for snapshot: WidgetSnapshot?, at now: Date) -> [WidgetMoment] {
        guard let snapshot, snapshot.content.isPlaying else {
            return [WidgetMoment(date: now, content: snapshot?.content)]
        }
        let paused = snapshot.content.paused
        let doubtedFrom = snapshot.writtenAt.addingTimeInterval(playingIsTrustedFor)
        guard doubtedFrom > now else { return [WidgetMoment(date: now, content: paused)] }
        return [
            WidgetMoment(date: now, content: snapshot.content),
            WidgetMoment(date: doubtedFrom, content: paused),
        ]
    }
}
