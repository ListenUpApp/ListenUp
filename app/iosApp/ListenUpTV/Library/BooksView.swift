import SwiftUI
@preconcurrency import Shared

/// Every book, ten covers at a time.
struct BooksView: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer = BooksObserver(viewModel: KoinHelper.shared.getLibraryViewModel())

    private static let columns = Array(repeating: GridItem(.flexible(), spacing: 40, alignment: .top), count: 5)

    var body: some View {
        content.onAppear { observer.onScreenVisible() }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.page {
        case .loading:
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        case .arriving:
            VStack(spacing: 32) {
                ProgressView()
                Text(String(localized: "tv.arriving")).foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .empty:
            MessageView(
                title: String(localized: "library.empty_title"),
                text: String(localized: "tv.empty_text")
            ) { refreshButton }
        case .failed(let message):
            MessageView(title: String(localized: "tv.couldnt_load"), text: message) { refreshButton }
        case .books:
            grid
        }
    }

    private var refreshButton: some View {
        Button(String(localized: "common.try_again").titleStyled) { observer.refresh() }
    }

    private var grid: some View {
        ScrollView {
            HStack {
                Text(String(localized: "library.books"))
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                SignInAgain(isSignedOut: isSignedOut) {}
            }
            .padding(.top, Spacing.xxl)
            .padding(.bottom, Spacing.xl)
            LazyVGrid(columns: Self.columns, spacing: 48) {
                ForEach(observer.books) { book in
                    BookTile(book: book, status: observer.status[book.id]) { places.open(book.id) }
                }
            }
        }
        .scrollClipDisabled()
    }
}
