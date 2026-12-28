import SwiftUI
@preconcurrency import Shared

/// One list of the library as a grid, or why there is none.
struct LibraryListView<Row: Identifiable & Equatable, Tile: View>: View {
    let title: String
    let columns: Int
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool
    let observer: LibraryListObserver<Row>
    @ViewBuilder let tile: (Row) -> Tile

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
        case .nothingHere:
            MessageView(title: String(localized: "tv.nothing_here").titleStyled, text: nil) { refreshButton }
        case .failed(let message):
            MessageView(title: String(localized: "tv.couldnt_load"), text: message) { refreshButton }
        case .rows:
            grid
        }
    }

    private var refreshButton: some View {
        Button(String(localized: "common.try_again").titleStyled) { observer.refresh() }
    }

    private var grid: some View {
        ScrollView {
            HStack {
                Text(title)
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                SignInAgain(isSignedOut: isSignedOut) {}
            }
            .padding(.top, Spacing.xxl)
            .padding(.bottom, Spacing.xl)
            LazyVGrid(columns: .television(columns), spacing: 48) {
                ForEach(observer.rows) { tile($0) }
            }
        }
        .scrollClipDisabled()
    }
}

extension [GridItem] {
    /// Columns of one width across the whole television.
    static func television(_ count: Int) -> [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 40, alignment: .top), count: count)
    }
}
