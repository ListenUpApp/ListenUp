import SwiftUI

/// The listener's history by day, of every book or of one, opening at a day when it is asked to.
struct ListeningHistoryView: View {
    var bookId: String?
    /// The day to open at, ISO-8601, or nil for the top.
    var openAt: String?

    var body: some View {
        WithObserver { deps in
            ListeningHistoryObserver(
                viewModel: deps.createListeningHistoryViewModel(bookId: bookId, openAt: openAt),
                bookId: bookId
            )
        } content: { observer in
            ListeningHistoryScreen(observer: observer)
        }
    }
}

/// The history, and the sitting that is open: a sheet over the list, or beside it where the width allows both.
struct ListeningHistoryScreen: View {
    let observer: ListeningHistoryObserver

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Zero until it is measured, when neither a sheet nor a pane is right yet.
    @State private var width: CGFloat = 0

    private var paneWidth: CGFloat? {
        HistoryLayout.paneWidth(forWidth: width, isLargeText: dynamicTypeSize.isAccessibilitySize)
    }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .safeAreaInset(edge: .trailing, spacing: 0) { pane }
            .background(Color.luSurface)
            .onGeometryChange(for: CGFloat.self, of: { $0.size.width }, action: { width = $0 })
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.large)
            .sheet(isPresented: sheetBinding) {
                if let detail = observer.detail, let clock {
                    SittingSheet(detail: detail, clock: clock, observer: observer)
                }
            }
            // It plays now, so the sheet has done its job; a pane beside the list hides nothing and stays.
            .onChange(of: observer.jumpCount) { _, _ in
                if paneWidth == nil { observer.close() }
            }
    }

    private var title: String {
        String(localized: observer.bookId == nil ? "history.title_ios" : "history.your_listening_ios")
    }

    @ViewBuilder
    private var content: some View {
        switch observer.phase {
        case .loading:
            HistorySkeleton()
        case .empty:
            HistoryNote(text: String(localized: "history.empty"))
        case .error:
            HistoryNote(text: String(localized: "history.couldnt_load"), onRetry: { observer.retry() })
        case .ready(let history):
            HistoryList(
                history: history,
                isOneBook: observer.bookId != nil,
                openId: observer.isDetailOpen ? observer.detail?.sitting.id : nil,
                onPress: press
            )
        }
    }

    @ViewBuilder
    private var pane: some View {
        if let paneWidth, observer.isDetailOpen, let detail = observer.detail, let clock {
            SittingPane(detail: detail, clock: clock, observer: observer)
                .frame(width: paneWidth)
                .frame(maxHeight: .infinity)
        }
    }

    private var clock: HistoryClock? {
        if case .ready(let history) = observer.phase { history.clock } else { nil }
    }

    private var sheetBinding: Binding<Bool> {
        Binding(
            get: { width > 0 && paneWidth == nil && observer.isDetailOpen },
            set: { if !$0 { observer.close() } }
        )
    }

    /// Opens a sitting; pressing the one already open beside the list closes it.
    private func press(_ sitting: Sitting) {
        if observer.isDetailOpen, observer.detail?.sitting.id == sitting.id {
            observer.close()
        } else {
            observer.open(sitting.id)
        }
    }
}

/// When a sitting fits beside the list. Width-driven: an iPad window can be narrower than a phone in landscape.
enum HistoryLayout {
    /// The least the list needs beside a pane: a row's cover, title and places.
    static let minimumListWidth: CGFloat = 440
    static let paneRange: ClosedRange<CGFloat> = 360...440
    /// The widest column of days that still reads as one.
    static let maximumListWidth: CGFloat = 700

    /// The pane's width in a screen `width` points wide, or nil where a sitting opens in a sheet.
    static func paneWidth(forWidth width: CGFloat, isLargeText: Bool = false) -> CGFloat? {
        // At the accessibility sizes neither column could hold a line of text.
        guard !isLargeText, width >= minimumListWidth + paneRange.lowerBound else { return nil }
        return min(width - minimumListWidth, paneRange.upperBound)
    }
}

/// One calm line, and Try Again where that could help.
struct HistoryNote: View {
    let text: String
    var onRetry: (() -> Void)?

    var body: some View {
        VStack(spacing: Spacing.m) {
            Text(text)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            if let onRetry {
                Button(String(localized: "common.try_again"), action: onRetry)
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .controlSize(.large)
            }
        }
        .padding(Spacing.xxl)
        .frame(maxWidth: 480)
    }
}

/// Two days' worth of grey rows while the history is read.
struct HistorySkeleton: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.xl) {
                ForEach([3, 2], id: \.self) { day($0) }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.m)
            .readableWidth(HistoryLayout.maximumListWidth)
        }
        .scrollDisabled(true)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "history.loading_a11y"))
    }

    private func day(_ rowCount: Int) -> some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            bar(width: 110, height: 14)
            VStack(alignment: .leading, spacing: Spacing.m) {
                ForEach(0..<rowCount, id: \.self) { _ in
                    HStack(spacing: Spacing.s) {
                        RoundedRectangle(cornerRadius: Radius.s)
                            .fill(Color.luFill)
                            .frame(width: 54, height: 54)
                        VStack(alignment: .leading, spacing: Spacing.xs) {
                            bar(width: 160, height: 14)
                            bar(width: 220, height: 10)
                        }
                    }
                }
            }
            .padding(Spacing.m)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.xxl))
        }
        .shimmer()
    }

    private func bar(width: CGFloat, height: CGFloat) -> some View {
        Capsule().fill(Color.luFill).frame(width: width, height: height)
    }
}
