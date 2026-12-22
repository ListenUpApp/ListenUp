import SwiftUI

/// Finds books to put in a collection. Choosing one adds it and leaves the sheet open for the next.
///
/// A search that failed offers Try Again instead of the invitation to search; the shared alert has already said why.
struct AddBooksToCollectionSheet: View {
    let ready: AdminCollectionDetailReadyModel
    let onSearch: (String) -> Void
    let onSelect: (String) -> Void
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            content
                .searchable(
                    text: Binding(get: { ready.bookQuery }, set: { onSearch($0) }),
                    placement: .navigationBarDrawer(displayMode: .always),
                    prompt: String(localized: "admin.add_books_search_placeholder")
                )
                .background(Color.luSurface)
                .navigationTitle(String(localized: "admin.add_books"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(String(localized: "common.done"), action: onClose)
                    }
                }
        }
    }

    @ViewBuilder
    private var content: some View {
        if ready.isSearchingBooks {
            LoadingStateView()
        } else if ready.bookSearchFailed {
            Button(String(localized: "common.try_again")) { onSearch(ready.bookQuery) }
                .buttonStyle(.bordered)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if ready.bookResults.isEmpty {
            ContentUnavailableView(
                String(localized: "admin.add_books"),
                systemImage: "text.book.closed",
                description: Text(String(localized: "admin.add_books_search_placeholder"))
            )
        } else {
            results
        }
    }

    private var results: some View {
        List(ready.bookResults) { book in
            Button {
                onSelect(book.id)
            } label: {
                VStack(alignment: .leading, spacing: 1) {
                    Text(book.title)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                    if let author = book.author, !author.isEmpty {
                        Text(author)
                            .font(.caption)
                            .foregroundStyle(Color.secondary)
                    }
                }
            }
        }
    }
}
