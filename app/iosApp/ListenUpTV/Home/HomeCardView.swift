import SwiftUI

/// A cover on Home. It lifts when it has the focus.
struct HomeCardView: View {
    let card: HomeCard
    let size: CGFloat
    /// Small covers say their names only in focus. The room for them is always there, so nothing jumps.
    let showsWords: Bool

    var body: some View {
        // Playing a book and its own page are still to come.
        Button {} label: {
            CoverSquare(book: card.book)
                .overlay(alignment: .bottom) { CoverProgress(fraction: card.fraction) }
                .overlay(alignment: .bottomTrailing) { face }
                .frame(width: size)
                .hoverEffect(.highlight)
            Group {
                Text(card.book.title).lineLimit(1)
                Text(card.line ?? " ")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .opacity(showsWords ? 1 : 0)
        }
        .buttonStyle(.borderless)
        .frame(width: size)
        .accessibilityLabel(spoken)
    }

    @ViewBuilder
    private var face: some View {
        if let listener = card.listener {
            ListenerFace(listener: listener)
        }
    }

    private var spoken: String {
        if let listener = card.listener {
            return String(localized: .tvListenerA11Y(listener.firstName, card.book.title))
        }
        let book = CoverAccessibility.label(title: card.book.title, author: card.book.authorNames) ?? ""
        return [book, card.line == card.book.authorNames ? nil : card.line].compactMap(\.self).joined(separator: ", ")
    }
}

/// Somebody's initials in the corner of the book they are in.
private struct ListenerFace: View {
    let listener: HomeCard.Listener

    var body: some View {
        FaceView(
            face: ProfileFaceValue(
                id: listener.userId, name: listener.name, firstName: listener.firstName, userId: listener.userId
            ),
            size: 76
        )
        .padding(Spacing.xs)
        .background(.black, in: .circle)
        .padding(Spacing.xs)
    }
}

/// A shelf: its first four covers, and always its name, which four small covers don't say.
struct HomeShelfView: View {
    let shelf: HomeShelf
    let size: CGFloat

    private static let places = 4

    var body: some View {
        // A shelf's own page is still to come.
        Button {} label: {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 2), spacing: 6) {
                ForEach(0..<Self.places, id: \.self) { place in
                    if shelf.covers.indices.contains(place) {
                        CoverSquare(book: shelf.covers[place], cornerRadius: 0)
                    } else {
                        Color(white: 0.17).aspectRatio(1, contentMode: .fit)
                    }
                }
            }
            .frame(width: size, height: size)
            .clipShape(.rect(cornerRadius: Radius.l))
            .hoverEffect(.highlight)
            Text(shelf.name).lineLimit(1)
            Text(count).font(.caption).foregroundStyle(.secondary)
        }
        .buttonStyle(.borderless)
        .frame(width: size)
    }

    private var count: String {
        shelf.bookCount == 1
            ? String(localized: "home.shelf_one_book") : String(localized: .homeShelfBooksCount(Int32(shelf.bookCount)))
    }
}
