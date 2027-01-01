import NukeUI
import SwiftUI

/// A book in a grid: its cover, which lifts when it has the focus, and its name and one more line beneath.
struct BookTile: View {
    let book: BookRow
    let line: String?
    let status: LibraryCardState?
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            CoverSquare(book: book)
                .overlay(alignment: .bottom) { CoverProgress(fraction: status?.fraction.map(Double.init)) }
                .overlay(alignment: .bottomTrailing) { tick }
                .hoverEffect(.highlight)
            Text(book.title).lineLimit(1)
            Text(line ?? " ")
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .buttonStyle(.borderless)
        .bookMenu(book)
        .accessibilityLabel(CoverAccessibility.label(title: book.title, author: line) ?? "")
        .accessibilityValue(status?.lastLine ?? "")
    }

    @ViewBuilder
    private var tick: some View {
        if status?.isFinished == true {
            Image(systemName: "checkmark")
                .font(.caption.bold())
                .padding(Spacing.s)
                .background(.black.opacity(0.7), in: .circle)
                .padding(Spacing.s)
        }
    }
}

/// How far a started book is, along the foot of its cover.
struct CoverProgress: View {
    let fraction: Double?

    var body: some View {
        if let fraction {
            Capsule()
                .fill(.black.opacity(0.7))
                .overlay {
                    GeometryReader { track in
                        Capsule()
                            .fill(Color(.brandCoral))
                            .frame(width: max(track.size.height, track.size.width * fraction))
                    }
                    .padding(Spacing.xxs)
                }
                .frame(height: 18)
                .padding(Spacing.s)
        }
    }
}

/// A cover whole on a square, however tall it is, or a plain tile with the book's name until it is there.
struct CoverSquare: View {
    let book: BookRow
    var cornerRadius = Radius.l
    /// Whether the book's name stands in for its cover. In a small square it would be cut off.
    var showsName = true

    @Environment(\.displayScale) private var displayScale
    @State private var width: CGFloat = 0
    /// A lazy grid may keep the state of every tile it has passed, and `LazyImage` its picture with it: only the memory
    /// cache, which has a limit, may hold covers that nobody sees.
    @State private var isOnScreen = false

    var body: some View {
        Color(white: 0.12)
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                LazyImage(request: request) { state in
                    if let image = state.image {
                        image.resizable().scaledToFit()
                    } else if showsName, isReady {
                        CoverName(book: book)
                    }
                }
            }
            .clipShape(.rect(cornerRadius: cornerRadius))
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            .onAppear { isOnScreen = true }
            .onDisappear { isOnScreen = false }
    }

    /// Whether the tile can ask for its cover. One that is still in memory shows at once, without the name before it.
    private var isReady: Bool { width > 0 && isOnScreen }

    /// Nil until the tile has a size, so that covers are only ever kept as small as they are shown, and nil again once
    /// it has scrolled away.
    private var request: ImageRequest? {
        guard isReady else { return nil }
        return CoverImageRequest.book(
            bookId: book.id,
            coverPath: book.coverPath,
            coverHash: book.coverHash,
            targetPixels: (width * displayScale).rounded(),
            isShownWhole: true,
            serverBase: ImageServerBase.shared.url
        )
    }
}

/// What stands for a cover where there is none: a plain tile with the book's name.
struct CoverName: View {
    let book: BookRow

    var body: some View {
        VStack(alignment: .leading) {
            Text(book.title).font(.headline).lineLimit(4)
            Spacer()
            Text(book.authorNames).font(.caption).lineLimit(2)
        }
        .multilineTextAlignment(.leading)
        .padding(Spacing.xl)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Color(white: 0.22))
    }
}
