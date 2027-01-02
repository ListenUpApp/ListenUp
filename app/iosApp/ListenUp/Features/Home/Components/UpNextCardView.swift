import SwiftUI

/// The next book in a reading order you follow, in Home's Continue Listening row: "Up Next · 8 of 12", the book and the
/// order's name. The next part of a book has its own name and says which book it is from, and one left halfway shows
/// how far it was heard, as a book in progress does. A tap opens the book like every card there; the menu plays the
/// book or the part, and also offers Show Reading Order. Out of reach and not downloaded, it dims and says "Needs a
/// connection", as a book in progress does.
struct UpNextCardView: View {
    let item: UpNextItem
    /// A rail card's fixed width, or nil to fill a row column.
    let width: CGFloat?
    var selection: BookSelectionObserver?
    let onPlayPart: (UpNextItem) -> Void

    @Environment(\.restrictedBooks) private var restrictedBooks
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        SelectableBookCard(
            bookId: item.bookId, selection: selection, orderSeriesId: item.seriesId,
            onPlay: item.part == nil ? nil : { onPlayPart(item) }
        ) { content }
            .bookCardStop(
                RestrictedMarker.label(
                    UpNextText.label(item),
                    isRestricted: restrictedBooks?.isRestricted(item.bookId) == true
                ),
                bookId: item.bookId,
                selection: selection
            )
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 6) {
            BookCoverImage(bookId: item.bookId, coverPath: item.coverPath, coverHash: item.coverHash)
                .aspectRatio(1, contentMode: .fit)
                .frame(width: width)
                .clipShape(RoundedRectangle(cornerRadius: Radius.s, style: .continuous))
                .overlay(alignment: .bottom) {
                    if let heard = item.heard { ArtProgressLine(progress: heard.fraction) }
                }
                .restrictedMarker(bookId: item.bookId, isSelecting: selection?.isSelecting ?? false)
                .coverHoverEffect(cornerRadius: Radius.s)
                .shadow(color: .black.opacity(0.12), radius: 6, x: 0, y: 3)
                .bookSelectionCircle(bookId: item.bookId, selection: selection)
                .opacity(contentOpacity)

            Text(UpNextText.place(number: item.number, total: item.total))
                .font(.caption.weight(.semibold))
                .foregroundStyle(Color.luTintInk)
                .padding(.horizontal, Spacing.xs)
                .padding(.vertical, 3)
                .background(
                    Color.luTint.opacity(0.12), in: RoundedRectangle(cornerRadius: Radius.m, style: .continuous)
                )
                .opacity(contentOpacity)

            VStack(alignment: .leading, spacing: 1) {
                Group {
                    Text(item.title).font(.subheadline)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 3 : 1)
                    // In full at the largest sizes: the order is why the card is here.
                    Text(item.from ?? item.orderName).font(.footnote).foregroundStyle(.secondary)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
                }
                .opacity(contentOpacity)
                if item.needsConnection || item.heard != nil {
                    Text(HomeCardText.caption(
                        remainingMs: item.heard?.remainingMs ?? 0, needsConnection: item.needsConnection
                    ))
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(item.needsConnection ? Color.secondary : Color.luTintInk)
                }
            }
        }
        .frame(width: width, alignment: .leading)
        .contentShape(Rectangle())
    }

    /// Half for a card that needs a connection it does not have.
    private var contentOpacity: Double { item.needsConnection ? 0.5 : 1 }
}
