import ListenUpActivityKit
import SwiftUI
import UIKit
import WidgetKit

/// The book the listener is in and one button that plays or pauses it, on the Home Screen, the Lock Screen, in StandBy
/// and in CarPlay. It draws what the app last wrote (`WidgetSnapshotStore`) and asks for nothing itself.
struct NowListeningWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetKinds.nowListening, provider: NowListeningProvider()) { moment in
            NowListeningWidgetView(content: moment.content)
                .widgetURL(moment.content?.tap.url)
                .containerBackground(for: .widget) { Color(uiColor: .secondarySystemGroupedBackground) }
        }
        .configurationDisplayName("Now listening")
        .description("The book you are in, where you are, and a button to play or pause it.")
        .supportedFamilies([
            .systemSmall, .systemMedium, .systemLarge,
            .accessoryCircular, .accessoryRectangular, .accessoryInline,
        ])
    }
}

struct NowListeningProvider: TimelineProvider {
    func placeholder(in context: Context) -> WidgetMoment {
        WidgetMoment(date: Date(), content: nil)
    }

    /// The gallery shows the listener's own book when there is one, else a sample.
    func getSnapshot(in context: Context, completion: @escaping (WidgetMoment) -> Void) {
        let content = currentTimeline().first?.content
        let isSampleNeeded = context.isPreview && content?.listening == nil
        completion(WidgetMoment(date: Date(), content: isSampleNeeded ? WidgetSamples.content : content))
    }

    /// The app asks for the next one whenever something shown has changed, so this never asks for itself.
    func getTimeline(in context: Context, completion: @escaping (Timeline<WidgetMoment>) -> Void) {
        completion(Timeline(entries: currentTimeline(), policy: .never))
    }

    private func currentTimeline() -> [WidgetMoment] {
        WidgetMoment.timeline(for: WidgetSnapshotStore.shared?.read(), at: Date())
    }
}

/// The layout for the size the widget has.
struct NowListeningWidgetView: View {
    let content: WidgetContent?
    @Environment(\.widgetFamily) private var family

    var body: some View {
        switch family {
        case .accessoryCircular: CircularAccessory(content: content)
        case .accessoryRectangular: RectangularAccessory(content: content)
        case .accessoryInline: InlineAccessory(content: content)
        case .systemMedium:
            // Text stops growing where more of it would hide the title.
            MediumWidget(content: content).dynamicTypeSize(...DynamicTypeSize.accessibility2)
        case .systemLarge:
            LargeWidget(content: content).dynamicTypeSize(...DynamicTypeSize.accessibility2)
        default:
            SmallWidget(content: content).dynamicTypeSize(...DynamicTypeSize.accessibility1)
        }
    }
}

extension WidgetContent {
    /// Where a tap that hits no button leads.
    var tap: WidgetTap {
        switch self {
        case .signedOut: .signIn
        case .chooseProfile: .chooseProfile
        case .nothingPlayed: .library
        case .listening(let listening): .book(id: listening.book.id)
        }
    }
}

/// The book the widget gallery shows someone with none of their own yet.
enum WidgetSamples {
    static let content = WidgetContent.listening(WidgetListening(
        book: book("The Long Orbit", by: "Mara Ellison", progress: 0.42, hours: 5, minutes: 36),
        chapter: "Perihelion",
        isPlaying: false,
        upNext: [
            book("The Salt Road", by: "", progress: 0.3, hours: 3, minutes: 32),
            book("Winter Signal", by: "", progress: 0.1, hours: 7, minutes: 5),
        ]
    ))

    private static func book(
        _ title: String, by author: String, progress: Double, hours: Int, minutes: Int
    ) -> WidgetBook {
        WidgetBook(
            id: title, title: title, authors: author, cover: nil, progress: progress,
            timeLeft: WidgetTimeLeft(
                full: "\(hours) hr, \(minutes) min left",
                short: "\(hours)h \(minutes)m left",
                shortest: "\(hours)h \(minutes)m",
                milliseconds: Int64(hours * 60 + minutes) * 60_000
            )
        )
    }
}
