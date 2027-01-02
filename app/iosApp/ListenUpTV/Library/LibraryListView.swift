import SwiftUI
@preconcurrency import Shared

/// One list of the library as a grid, or why there is none.
struct LibraryListView<Row: Identifiable & Equatable, Tile: View, Tools: View>: View where Row.ID == String {
    let columns: Int
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool
    let observer: LibraryListObserver<Row>
    /// The cover whose colour lies behind the page while this is in focus.
    let cover: (Row) -> BookRow?
    @ViewBuilder let tile: (Row) -> Tile
    /// What can be chosen about the list, at its top.
    @ViewBuilder let tools: Tools

    @Environment(\.dynamicTypeSize) private var textSize
    @FocusState private var focused: String?
    @State private var wash = CoverWash()
    @State private var moves = FastMoves()
    @State private var letter: String?

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { WashView(colour: wash.colour).ignoresSafeArea() }
            .overlay(alignment: .trailing) { letterSign }
            .keepsFocus($focused, in: [observer.rows.map(\.id)])
            .onAppear { observer.onScreenVisible() }
            .onChange(of: focused) { showLetter() }
            .task(id: focused) {
                await wash.follow(observer.rows.first { $0.id == focused }.flatMap(cover))
            }
            .task(id: focused) {
                try? await Task.sleep(for: .milliseconds(700))
                if !Task.isCancelled { letter = nil }
            }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.page.seen(isSignedOut: isSignedOut) {
        case .signedOut: SignedOutPage()
        case .unreachable:
            MessageView(
                symbol: "wifi.slash", title: String(localized: "tv.server_unreachable").titleStyled,
                text: String(localized: "tv.failed_text")
            ) { refreshButton }
        case .loading:
            ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
        case .arriving:
            VStack(spacing: 32) {
                ProgressView()
                Text(String(localized: "tv.arriving")).foregroundStyle(.secondary)
            }
            .focusable()
        case .empty:
            MessageView(
                title: String(localized: "library.empty_title").titleStyled, text: String(localized: "tv.empty_text")
            ) { refreshButton }
        case .nothingHere:
            MessageView(title: String(localized: "tv.nothing_here").titleStyled, text: nil) { refreshButton }
        case .failed(let message):
            MessageView(title: String(localized: "tv.couldnt_load"), text: message) { refreshButton }
        case .noMatch, .rows:
            // One page for both, so that the choice at the top keeps the focus when it leaves nothing to show.
            grid
        }
    }

    private var refreshButton: some View {
        Button(String(localized: "common.try_again").titleStyled) { observer.refresh() }
    }

    private var grid: some View {
        ScrollView {
            HStack(spacing: 32) {
                SignInAgain(isSignedOut: isSignedOut) {}
                tools
            }
            .focusSection()
            .padding(.bottom, Spacing.xl)
            if observer.page == .noMatch {
                MessageView(
                    title: String(localized: "shelf.no_books_title").titleStyled, text: observer.choice.whyNothing
                ) {}
                .padding(.top, 200)
            }
            LazyVGrid(columns: .television(textSize.isAccessibilitySize ? min(columns, 4) : columns), spacing: 48) {
                ForEach(observer.rows) { tile($0).focused($focused, equals: $0.id) }
            }
            .focusSection()
        }
        .scrollClipDisabled()
    }

    @ViewBuilder
    private var letterSign: some View {
        if let letter {
            Text(letter)
                .font(.title.bold())
                .frame(width: 160, height: 160)
                .glassEffect(.regular, in: .rect(cornerRadius: Radius.xl))
                .accessibilityHidden(true)
        }
    }

    private func showLetter() {
        guard moves.move(at: .now), let focused, let index = observer.rows.firstIndex(where: { $0.id == focused })
        else { return }
        letter = LetterRun.letter(at: index, in: observer.letters)
    }
}

extension [GridItem] {
    /// Columns of one width across the whole television.
    static func television(_ count: Int) -> [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 40, alignment: .top), count: count)
    }
}
