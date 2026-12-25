import ListenUpActivityKit
import SwiftUI
import WidgetKit

// MARK: - Small

/// Cover and button, then title, time left and the bar. Also what StandBy and CarPlay show.
struct SmallWidget: View {
    let content: WidgetContent?
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.showsWidgetContainerBackground) private var showsBackground
    @Environment(\.widgetRenderingMode) private var renderingMode
    @Environment(\.isLuminanceReduced) private var isDimmed

    var body: some View {
        switch content {
        case .listening(let listening):
            if isFarAway { farAway(listening) } else { near(listening) }
        case .nothingPlayed:
            notice(.startBook, showsDetail: true) { WidgetCoverView(book: nil) }
        case .signedOut:
            notice(.signIn, showsDetail: false) { AppMark(side: 56) }
        case .chooseProfile:
            notice(.chooseProfile, showsDetail: false) { AppMark(side: 56) }
        case nil:
            skeleton
        }
    }

    /// StandBy and CarPlay take the background away and draw the widget large. So do tinted and clear Home Screens,
    /// which are read from as near as any other.
    private var isFarAway: Bool { !showsBackground && renderingMode != .accented }

    @ViewBuilder
    private func near(_ listening: WidgetListening) -> some View {
        let book = listening.book
        let title = Font.subheadline.weight(.semibold)
        switch typeSize.widgetRoom {
        case .regular:
            VStack(alignment: .leading, spacing: 0) {
                coverAndButton(listening, coverSide: 72)
                Spacer(minLength: 4)
                WidgetTitle(book: book, font: title, lines: 1)
                WidgetDetail(text: book.timeLeft.full, font: .caption)
                WidgetProgressBar(progress: book.progress).padding(.top, Spacing.xs)
            }
        case .tight:
            VStack(alignment: .leading, spacing: 0) {
                coverAndButton(listening, coverSide: 44)
                Spacer(minLength: 4)
                WidgetTitle(book: book, font: title, lines: 2)
                WidgetDetail(text: book.timeLeft.short, font: .caption)
            }
        case .wordsOnly:
            VStack(alignment: .leading, spacing: 0) {
                WidgetTitle(book: book, font: title, lines: 2)
                Spacer(minLength: 4)
                HStack(spacing: 4) {
                    WidgetDetail(text: book.timeLeft.shortest, font: .caption)
                    Spacer(minLength: 0)
                    PlayPauseButton(listening: listening)
                }
            }
        }
    }

    /// Bigger words, a smaller cover, and at night, when iOS tints everything red, the chapter in the cover's place.
    private func farAway(_ listening: WidgetListening) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if renderingMode == .vibrant || isDimmed {
                HStack(alignment: .top, spacing: 8) {
                    WidgetDetail(text: listening.chapter ?? "", font: .footnote)
                        .privacySensitive()
                    Spacer(minLength: 0)
                    PlayPauseButton(listening: listening)
                }
            } else {
                coverAndButton(listening, coverSide: 56)
            }
            Spacer(minLength: 4)
            WidgetTitle(book: listening.book, font: .headline, lines: 1)
            WidgetDetail(text: listening.book.timeLeft.short, font: .subheadline)
            WidgetProgressBar(progress: listening.book.progress).padding(.top, Spacing.xs)
        }
    }

    private func coverAndButton(_ listening: WidgetListening, coverSide: CGFloat) -> some View {
        HStack(alignment: .top, spacing: 8) {
            WidgetCoverView(book: listening.book)
                .frame(maxWidth: coverSide, maxHeight: coverSide, alignment: .topLeading)
            Spacer(minLength: 0)
            PlayPauseButton(listening: listening)
        }
    }

    private func notice(
        _ notice: WidgetNotice, showsDetail: Bool, @ViewBuilder picture: () -> some View
    ) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if typeSize.widgetRoom != .wordsOnly {
                picture().frame(maxWidth: 56, maxHeight: 56, alignment: .topLeading)
            }
            Spacer(minLength: 4)
            Text(verbatim: notice.title).font(.subheadline.weight(.semibold)).lineLimit(2)
            if showsDetail {
                Text(verbatim: notice.detail).font(.caption).foregroundStyle(.secondary).lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private var skeleton: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                SkeletonCover().frame(maxWidth: 72, maxHeight: 72, alignment: .topLeading)
                Spacer(minLength: 0)
                Circle().fill(.fill.tertiary).frame(width: 44, height: 44)
            }
            Spacer(minLength: 4)
            SkeletonBar(width: 104)
            SkeletonBar(width: 78, height: 10).padding(.top, Spacing.xs)
            SkeletonBar(width: .infinity, height: 4).padding(.top, Spacing.xs)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Open ListenUp to show your book")
    }
}

// MARK: - Medium

/// The cover at full height, then title, author, chapter, progress and the button.
struct MediumWidget: View {
    let content: WidgetContent?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        switch content {
        case .listening(let listening): BookSummary(listening: listening)
        case .nothingPlayed: notice(.startBook) { WidgetCoverView(book: nil) }
        case .signedOut: notice(.signIn) { AppMark(side: 84) }
        case .chooseProfile: notice(.chooseProfile) { AppMark(side: 84) }
        case nil:
            SummarySkeleton()
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Open ListenUp to show your book")
        }
    }

    private func notice(_ notice: WidgetNotice, @ViewBuilder picture: () -> some View) -> some View {
        HStack(spacing: 16) {
            if typeSize.widgetRoom != .wordsOnly { picture() }
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: notice.title).font(.headline).lineLimit(2)
                Text(verbatim: notice.detail).font(.subheadline).foregroundStyle(.secondary).lineLimit(3)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }
}

/// The medium widget's content, which the large one starts with.
struct BookSummary: View {
    let listening: WidgetListening
    @Environment(\.dynamicTypeSize) private var typeSize

    private var book: WidgetBook { listening.book }

    var body: some View {
        switch typeSize.widgetRoom {
        case .regular:
            HStack(spacing: 14) {
                WidgetCoverView(book: book)
                // A long title on a small phone leaves no room for both lines under it; the chapter goes first.
                ViewThatFits(in: .vertical) {
                    words(details: [book.authors, listening.chapter])
                    words(details: [book.authors])
                    words(details: [])
                }
            }
        case .tight:
            HStack(spacing: 14) {
                WidgetCoverView(book: book)
                VStack(alignment: .leading, spacing: 0) {
                    WidgetTitle(book: book, font: .headline, lines: 1)
                    if !book.authors.isEmpty { WidgetDetail(text: book.authors, font: .footnote) }
                    Spacer(minLength: 0)
                    HStack(spacing: 12) {
                        WidgetDetail(text: book.timeLeft.short, font: .footnote)
                        Spacer(minLength: 0)
                        PlayPauseButton(listening: listening)
                    }
                }
            }
        case .wordsOnly:
            VStack(alignment: .leading, spacing: 0) {
                WidgetTitle(book: book, font: .headline, lines: 2)
                Spacer(minLength: 0)
                HStack(spacing: 12) {
                    WidgetDetail(text: book.timeLeft.full, font: .footnote)
                    Spacer(minLength: 0)
                    PlayPauseButton(listening: listening)
                }
            }
        }
    }

    private func words(details: [String?]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            WidgetTitle(book: book, font: .headline, lines: 2)
                .fixedSize(horizontal: false, vertical: true)
            ForEach(details.compactMap { $0 }.filter { !$0.isEmpty }, id: \.self) { detail in
                WidgetDetail(text: detail, font: .footnote).privacySensitive()
            }
            Spacer(minLength: 0)
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    WidgetProgressBar(progress: book.progress)
                    WidgetDetail(text: book.timeLeft.full, font: .caption)
                }
                PlayPauseButton(listening: listening)
            }
        }
    }
}

private struct SummarySkeleton: View {
    var body: some View {
        HStack(spacing: 14) {
            SkeletonCover()
            VStack(alignment: .leading, spacing: 8) {
                SkeletonBar(width: 140, height: 14)
                SkeletonBar(width: 96, height: 10)
                SkeletonBar(width: 78, height: 10)
                Spacer(minLength: 0)
                HStack(spacing: 12) {
                    SkeletonBar(width: .infinity, height: 4)
                    Circle().fill(.fill.tertiary).frame(width: 44, height: 44)
                }
            }
        }
    }
}

// MARK: - Large

/// The medium widget, and under it the other books in progress.
struct LargeWidget: View {
    let content: WidgetContent?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        switch content {
        case .listening(let listening): books(listening)
        case .nothingPlayed: notice(.startBook) { WidgetCoverView(book: nil) }
        case .signedOut: notice(.signIn) { AppMark(side: 126) }
        case .chooseProfile: notice(.chooseProfile) { AppMark(side: 126) }
        case nil: skeleton
        }
    }

    private func books(_ listening: WidgetListening) -> some View {
        let room = typeSize.widgetRoom
        let rows = listening.upNext.prefix(room == .regular ? 3 : 2)
        return VStack(alignment: .leading, spacing: 0) {
            BookSummary(listening: listening).frame(minHeight: 96, maxHeight: 126)
            if !rows.isEmpty {
                Divider().padding(.top, Spacing.l)
                if room != .wordsOnly {
                    Text(verbatim: "Continue listening")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.top, Spacing.s)
                        .accessibilityAddTraits(.isHeader)
                }
                ForEach(rows) { book in UpNextRow(book: book, showsCover: room != .wordsOnly) }
            }
            Spacer(minLength: 0)
        }
    }

    private func notice(_ notice: WidgetNotice, @ViewBuilder picture: () -> some View) -> some View {
        VStack(spacing: 4) {
            if typeSize.widgetRoom != .wordsOnly {
                picture().frame(width: 126, height: 126).padding(.bottom, Spacing.s)
            }
            Text(verbatim: notice.title).font(.title3.weight(.semibold))
            Text(verbatim: notice.detail).font(.subheadline).foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .combine)
    }

    private var skeleton: some View {
        VStack(alignment: .leading, spacing: 0) {
            SummarySkeleton().frame(minHeight: 96, maxHeight: 126)
            Divider().padding(.vertical, Spacing.l)
            ForEach(0..<3) { _ in
                HStack(spacing: 12) {
                    SkeletonCover().frame(width: 40, height: 40)
                    SkeletonBar(width: 130)
                }
                .frame(minHeight: 40, maxHeight: 48)
            }
            Spacer(minLength: 0)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Open ListenUp to show your book")
    }
}

/// Another book in progress. A tap plays it and opens the player.
private struct UpNextRow: View {
    let book: WidgetBook
    let showsCover: Bool

    var body: some View {
        Link(destination: WidgetTap.play(bookId: book.id).url) {
            HStack(spacing: 12) {
                if showsCover { WidgetCoverView(book: book).frame(width: 40, height: 40) }
                VStack(alignment: .leading, spacing: 0) {
                    Text(verbatim: book.title).font(.subheadline).lineLimit(1).privacySensitive()
                    WidgetDetail(text: book.timeLeft.full, font: .caption)
                }
                Spacer(minLength: 0)
                if showsCover {
                    Image(systemName: "play.fill").font(.footnote).foregroundStyle(.secondary)
                }
            }
            .frame(minHeight: 40, maxHeight: showsCover ? 48 : nil)
            .contentShape(.rect)
        }
        .accessibilityLabel("Play \(book.title), \(book.timeLeft.full)")
    }
}
