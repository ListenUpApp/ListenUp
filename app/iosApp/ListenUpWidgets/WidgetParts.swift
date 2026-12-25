import AppIntents
import ListenUpActivityKit
import SwiftUI
import UIKit
import WidgetKit

// The pieces the Home Screen sizes are made of.
//
// On a tinted or clear Home Screen iOS keeps only each view's opacity and colours it itself, so there a filled circle
// would swallow the glyph on it and a track its bar: both are drawn faint instead.

/// A cover, or the app's grey placeholder for a book without one.
struct WidgetCoverView: View {
    let book: WidgetBook?

    var body: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .overlay { art }
            .clipShape(.rect(cornerRadius: Radius.s, style: .continuous))
            .privacySensitive()
            .accessibilityHidden(true)
    }

    @ViewBuilder
    private var art: some View {
        if let picture {
            Image(uiImage: picture)
                .resizable()
                .widgetAccentedRenderingMode(.accentedDesaturated)
                .scaledToFill()
        } else {
            LinearGradient(
                colors: [.gray.opacity(0.3), .gray.opacity(0.2)], startPoint: .topLeading, endPoint: .bottomTrailing
            )
            .overlay {
                GeometryReader { slot in
                    Image(systemName: "book.closed.fill")
                        .resizable()
                        .scaledToFit()
                        .foregroundStyle(.secondary)
                        .frame(width: slot.size.width * 0.42, height: slot.size.height * 0.42)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
        }
    }

    private var picture: UIImage? {
        guard let name = book?.cover, let file = WidgetSnapshotStore.shared?.coverFile(name) else { return nil }
        return UIImage(contentsOfFile: file.path)
    }
}

/// Play or Pause for the shown book, 44 points across, in place.
struct PlayPauseButton: View {
    let listening: WidgetListening
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        Group {
            if listening.isPlaying {
                Button(intent: PauseWidgetBookIntent()) { face("pause.fill") }
                    .accessibilityLabel("Pause \(listening.book.title)")
            } else {
                Button(intent: PlayWidgetBookIntent(bookId: listening.book.id)) { face("play.fill") }
                    .accessibilityLabel("Play \(listening.book.title)")
            }
        }
        .buttonStyle(.plain)
    }

    private func face(_ symbol: String) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 20, weight: .semibold)) // decorative fixed size
            .foregroundStyle(isAccented ? Color.primary : Color("OnBrandCoral"))
            .frame(width: 44, height: 44)
            .background(circleColor, in: .circle)
            .contentShape(.circle)
            .invalidatableContent()
            .widgetAccentable()
    }

    private var isAccented: Bool { renderingMode == .accented }

    private var circleColor: Color { isAccented ? Color.primary.opacity(0.26) : Color("BrandCoral") }
}

/// How far through the book, 4 points high.
struct WidgetProgressBar: View {
    let progress: Double
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        Capsule()
            .fill(isAccented ? Color.primary.opacity(0.28) : Color(uiColor: .systemGray5))
            .overlay(alignment: .leading) {
                GeometryReader { track in
                    Capsule()
                        .fill(isAccented ? Color.primary : Color("BrandCoral"))
                        .frame(width: track.size.width * CGFloat(min(max(progress, 0), 1)))
                }
            }
            .frame(height: 4)
            .widgetAccentable()
            .accessibilityHidden(true)
    }

    private var isAccented: Bool { renderingMode == .accented }
}

/// The ListenUp mark as the app icon draws it.
struct AppMark: View {
    let side: CGFloat
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        Image("BrandMark")
            .resizable()
            .scaledToFit()
            .foregroundStyle(.white)
            .frame(width: side * 0.65, height: side * 0.65)
            .frame(width: side, height: side)
            .background(tile, in: .rect(cornerRadius: side * 0.23, style: .continuous))
            .accessibilityHidden(true)
    }

    private var tile: Color {
        renderingMode == .accented
            ? Color.primary.opacity(0.26)
            : Color(.displayP3, red: 0.94118, green: 0.35686, blue: 0.15686)
    }
}

/// The title, which VoiceOver reads as the whole book: title, author and time left in one go.
struct WidgetTitle: View {
    let book: WidgetBook
    let font: Font
    let lines: Int

    var body: some View {
        Text(verbatim: book.title)
            .font(font)
            .lineLimit(lines)
            .privacySensitive()
            .accessibilityLabel(Text(verbatim: book.spokenSummary))
            .accessibilitySortPriority(1)
    }
}

/// A line under the title that `WidgetTitle` has already said, or that VoiceOver can do without.
struct WidgetDetail: View {
    let text: String
    let font: Font

    var body: some View {
        Text(verbatim: text)
            .font(font)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .lineLimit(1)
            .accessibilityHidden(true)
    }
}

/// What a widget with no book says.
struct WidgetNotice {
    let title: String
    let detail: String

    static let startBook = WidgetNotice(title: "Start a book", detail: "Pick one from your library")
    static let signIn = WidgetNotice(
        title: "Sign in to ListenUp", detail: "The book you are listening to shows here."
    )
    static let chooseProfile = WidgetNotice(title: "Choose a profile", detail: "Open ListenUp to choose a profile.")
}

/// A grey bar standing in for a line of text before the app has written anything.
struct SkeletonBar: View {
    let width: CGFloat
    var height: CGFloat = 12

    var body: some View {
        RoundedRectangle(cornerRadius: height / 2, style: .continuous)
            .fill(.fill.tertiary)
            .frame(maxWidth: width)
            .frame(height: height)
    }
}

/// A grey square standing in for a cover.
struct SkeletonCover: View {
    var body: some View {
        RoundedRectangle(cornerRadius: Radius.s, style: .continuous)
            .fill(.fill.tertiary)
            .aspectRatio(1, contentMode: .fit)
    }
}

extension DynamicTypeSize {
    /// How much of a widget is left to words. Things leave in this order: chapter, author, the bar, then the cover.
    enum WidgetRoom {
        case regular
        /// The largest ordinary sizes: no chapter and no bar.
        case tight
        /// The accessibility sizes: title, time left and the button only.
        case wordsOnly
    }

    var widgetRoom: WidgetRoom {
        if isAccessibilitySize { .wordsOnly } else if self >= .xxLarge { .tight } else { .regular }
    }
}
