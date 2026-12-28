import SwiftUI
@preconcurrency import Shared

/// Every book, ten covers at a time.
struct BooksView: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @State private var observer = BooksObserver(viewModel: KoinHelper.shared.getLibraryViewModel())
    @State private var isSigningIn = false
    @State private var welcome = WelcomeHold()

    private static let columns = Array(repeating: GridItem(.flexible(), spacing: 40, alignment: .top), count: 5)

    var body: some View {
        content
            .onAppear { observer.onScreenVisible() }
            .fullScreenCover(isPresented: $isSigningIn) {
                SignInView(welcome: welcome, isInLibrary: !isSignedOut).background(.black)
            }
            .onChange(of: isSignedOut || welcome.isCodeOnScreen) { _, isStillNeeded in
                if !isStillNeeded { isSigningIn = false }
            }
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
                Spacer()
                if isSignedOut {
                    Text(String(localized: "shell.session_lapsed_title")).foregroundStyle(.secondary)
                    Button(String(localized: "auth.sign_in").titleStyled) { isSigningIn = true }
                }
            }
            .focusSection()
            .padding(.bottom, Spacing.xl)
            LazyVGrid(columns: Self.columns, spacing: 48) {
                ForEach(observer.books) { book in
                    BookTile(book: book, status: observer.status[book.id])
                }
            }
        }
        .scrollClipDisabled()
    }
}
