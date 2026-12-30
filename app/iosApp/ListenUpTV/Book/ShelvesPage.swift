import SwiftUI

/// Puts a book on shelves and takes it off. A click does it at once, and the page stays for the next.
struct ShelvesPage: View {
    let book: BookRow
    let wash: Color

    @State private var slot = ObserverSlot<String, BookPageObserver>()
    private var observer: BookPageObserver { slot.resolve(id: book.id) { BookPageObserver(bookId: book.id) } }

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SplitPage(book: book, title: String(localized: "book.detail_add_to_shelf_ios"), wash: wash) {
            Spacer()
            if observer.hasShelfFailed {
                Text(String(localized: "tv.shelf_not_saved"))
                    .onAppear { VoiceOverAnnouncement.post(String(localized: "tv.shelf_not_saved")) }
            } else if observer.shelves?.isEmpty == false {
                Text(String(localized: "tv.shelves_note")).foregroundStyle(.secondary)
            }
        } list: {
            if let shelves = observer.shelves {
                if shelves.isEmpty { noShelves } else { rows(shelves) }
            } else {
                ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
            }
        }
        // The page underneath says what became of the book.
        .onChange(of: observer.state == .gone, initial: true) { _, isGone in if isGone { dismiss() } }
    }

    private var noShelves: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text(String(localized: "library.you_dont_have_any_shelves")).font(.title3.bold())
            Text(String(localized: "tv.shelves_empty")).foregroundStyle(.secondary)
        }
        .frame(maxWidth: 900, alignment: .leading)
        .focusable()
        .accessibilityElement(children: .combine)
    }

    private func rows(_ shelves: [ShelfChoice]) -> some View {
        ScrollView {
            LazyVStack(spacing: 20) {
                ForEach(shelves) { shelf in
                    Button { observer.toggle(shelf) } label: {
                        HStack(spacing: Spacing.l) {
                            Image(systemName: shelf.hasBook ? "checkmark.circle.fill" : "circle")
                            Text(shelf.name).lineLimit(2).multilineTextAlignment(.leading)
                            Spacer()
                            Text(shelf.countWords).opacity(0.7)
                        }
                    }
                    .accessibilityAddTraits(shelf.hasBook ? .isSelected : [])
                }
            }
            .padding(.vertical, Spacing.xxl)
            .padding(.horizontal, Spacing.xxl)
        }
        .scrollClipDisabled()
    }
}

private extension ShelfChoice {
    var countWords: String {
        bookCount == 1
            ? String(localized: "home.shelf_one_book") : String(localized: .homeShelfBooksCount(Int32(bookCount)))
    }
}
