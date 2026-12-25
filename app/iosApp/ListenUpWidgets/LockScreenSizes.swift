import AppIntents
import Foundation
import ListenUpActivityKit
import SwiftUI
import WidgetKit

// The Lock Screen sizes. iOS draws them in one tint, so they have no cover and no coral, and depth comes from opacity.

/// A ring of how far through the book, round a glyph that plays or pauses it.
struct CircularAccessory: View {
    let content: WidgetContent?

    var body: some View {
        switch content {
        case .listening(let listening) where listening.isPlaying:
            Button(intent: PauseWidgetBookIntent()) { ring(listening, symbol: "pause.fill") }
                .buttonStyle(.plain)
                .accessibilityLabel("Pause \(listening.book.title), \(listening.book.timeLeft.full)")
        case .listening(let listening):
            Button(intent: PlayWidgetBookIntent(bookId: listening.book.id)) { ring(listening, symbol: "play.fill") }
                .buttonStyle(.plain)
                .accessibilityLabel("Play \(listening.book.title), \(listening.book.timeLeft.full)")
        case .nothingPlayed:
            disc { Image(systemName: "book.closed.fill").font(.title2) }
                .accessibilityLabel(WidgetNotice.startBook.title)
        case .signedOut:
            disc { mark }.accessibilityLabel(WidgetNotice.signIn.title)
        case .chooseProfile:
            disc { mark }.accessibilityLabel(WidgetNotice.chooseProfile.title)
        case nil:
            disc { mark }.accessibilityLabel("ListenUp")
        }
    }

    private func ring(_ listening: WidgetListening, symbol: String) -> some View {
        Gauge(value: min(max(listening.book.progress, 0), 1)) {
            EmptyView()
        } currentValueLabel: {
            Image(systemName: symbol).invalidatableContent()
        }
        .gaugeStyle(.accessoryCircularCapacity)
        .widgetAccentable()
        .background { AccessoryWidgetBackground().clipShape(.circle) }
    }

    private func disc(@ViewBuilder glyph: () -> some View) -> some View {
        ZStack {
            AccessoryWidgetBackground()
            glyph().widgetAccentable()
        }
        .clipShape(.circle)
        .accessibilityElement(children: .ignore)
    }

    private var mark: some View {
        Image("BrandMark").resizable().scaledToFit().frame(width: 34, height: 34)
    }
}

/// Title, chapter or author, and the bar with the time left beside it.
struct RectangularAccessory: View {
    let content: WidgetContent?

    var body: some View {
        switch content {
        case .listening(let listening): book(listening)
        case .nothingPlayed:
            words(title: WidgetNotice.startBook.title, detail: "Pick from your library")
        case .signedOut:
            words(title: WidgetNotice.signIn.title, detail: nil)
        case .chooseProfile:
            words(title: WidgetNotice.chooseProfile.title, detail: "Open ListenUp")
        case nil:
            words(title: "ListenUp", detail: nil)
        }
    }

    private func book(_ listening: WidgetListening) -> some View {
        let book = listening.book
        return VStack(alignment: .leading, spacing: 0) {
            WidgetTitle(book: book, font: .headline, lines: 1).widgetAccentable()
            WidgetDetail(text: listening.chapter ?? book.authors, font: .subheadline).privacySensitive()
            HStack(spacing: 8) {
                Gauge(value: min(max(book.progress, 0), 1)) { EmptyView() }
                    .gaugeStyle(.accessoryLinearCapacity)
                    .labelsHidden()
                    .accessibilityHidden(true)
                WidgetDetail(text: book.timeLeft.short, font: .footnote)
                    .fixedSize()
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func words(title: String, detail: String?) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: title).font(.headline).widgetAccentable()
            if let detail { Text(verbatim: detail).font(.subheadline).foregroundStyle(.secondary) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// The line above the clock. A long title gives way so the time left never does.
struct InlineAccessory: View {
    let content: WidgetContent?

    var body: some View {
        switch content {
        case .listening(let listening):
            ViewThatFits(in: .horizontal) {
                line(listening.book, titleLength: .max)
                line(listening.book, titleLength: 20)
                line(listening.book, titleLength: 13)
            }
            .privacySensitive()
        case .nothingPlayed: Label(WidgetNotice.startBook.title, systemImage: "headphones")
        case .signedOut: Label(WidgetNotice.signIn.title, systemImage: "headphones")
        case .chooseProfile: Label(WidgetNotice.chooseProfile.title, systemImage: "headphones")
        case nil: Label("ListenUp", systemImage: "headphones")
        }
    }

    private func line(_ book: WidgetBook, titleLength: Int) -> some View {
        let isWhole = book.title.count <= titleLength
        let title = isWhole ? book.title : book.title.prefix(titleLength).trimmingCharacters(in: .whitespaces) + "…"
        return Label("\(title) · \(book.timeLeft.short)", systemImage: "headphones")
            .accessibilityLabel(Text(verbatim: book.spokenSummary))
    }
}
