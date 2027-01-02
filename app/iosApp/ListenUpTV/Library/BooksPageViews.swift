import SwiftUI

/// One series, in order.
struct SeriesPageView: View {
    let seriesId: String

    @State private var slot = ObserverSlot<String, SeriesPageObserver>()
    private var observer: SeriesPageObserver { slot.resolve(id: seriesId) { SeriesPageObserver(seriesId: seriesId) } }

    var body: some View { BooksPageView(state: observer.state) { observer.load() } }
}

/// An author or a narrator, and what they wrote or read.
struct ContributorPageView: View {
    let contributorId: String
    let role: String?

    @State private var slot = ObserverSlot<String, ContributorPageObserver>()
    private var observer: ContributorPageObserver {
        slot.resolve(id: contributorId) { ContributorPageObserver(contributorId: contributorId, role: role) }
    }

    var body: some View { BooksPageView(state: observer.state) { observer.load() } }
}

/// The books on one shelf, in the order they were put there.
struct ShelfPageView: View {
    let shelfId: String

    @State private var slot = ObserverSlot<String, ShelfPageObserver>()
    @Environment(BookMenuObserver.self) private var menu
    private var observer: ShelfPageObserver { slot.resolve(id: shelfId) { ShelfPageObserver(shelfId: shelfId) } }

    var body: some View {
        // Coming back from a book that was just taken off the shelf reads it again.
        BooksPageView(state: observer.state) { observer.load() }
            .onAppear { observer.load() }
            .onChange(of: menu.shelfVisits) { observer.load() }
    }
}

/// Books that belong together, begun on the next to hear.
private struct BooksPageView: View {
    let state: BooksPageState
    let tryAgain: () -> Void

    @Environment(LibraryPlaces.self) private var places
    @Environment(\.dynamicTypeSize) private var textSize
    @FocusState private var focused: String?
    @State private var wash = CoverWash()
    /// Whoever comes back from a book finds the page as they left it.
    @State private var hasBegun = false

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { WashView(colour: wash.colour).ignoresSafeArea() }
            .task(id: focused) { await wash.follow(state.page?.books.first { $0.id == focused }?.book) }
    }

    @ViewBuilder
    private var content: some View {
        switch state {
        case .loading: ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
        case .failed(let why):
            MessageView(title: String(localized: "tv.couldnt_load"), text: why) {
                Button(String(localized: "common.try_again").titleStyled, action: tryAgain)
            }
        case .gone:
            MessageView(title: String(localized: "player.title_playback_no_longer_available"), text: nil) { goToBooks }
        case .ready(let page) where page.books.isEmpty:
            VStack(alignment: .leading) {
                header(page)
                MessageView(title: String(localized: "shelf.no_books_title").titleStyled, text: page.emptyText) {
                    goToBooks
                }
            }
        case .ready(let page): grid(page)
        }
    }

    private var goToBooks: some View {
        Button(String(localized: "tv.go_to_books").titleStyled) { places.openBooks() }
    }

    private func grid(_ page: BooksPage) -> some View {
        ScrollViewReader { scroll in
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    header(page)
                    LazyVGrid(
                        columns: .television(page.isShort || textSize.isAccessibilitySize ? 4 : 6), spacing: 48
                    ) {
                        ForEach(page.books) { placed in
                            BookTile(book: placed.book, line: placed.line, status: placed.state) {
                                places.open(.book(placed.id))
                            }
                            .focused($focused, equals: placed.id)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollClipDisabled()
            .defaultFocus($focused, page.startId)
            .keepsFocus($focused, in: [page.books.map(\.id)])
            .task {
                guard !hasBegun, let start = page.startId else { return }
                hasBegun = true
                // One far down a long series isn't there to take the focus until it is scrolled to.
                if page.books.first?.id != start { scroll.scrollTo(start, anchor: .center) }
                try? await Task.sleep(for: .milliseconds(100))
                if !Task.isCancelled { focused = start }
            }
        }
    }

    private func header(_ page: BooksPage) -> some View {
        HStack(spacing: 40) {
            if let person = page.person { ContributorPhoto(person: person, size: 130) }
            VStack(alignment: .leading, spacing: Spacing.xs) {
                Text(page.title).font(.title2.bold()).lineLimit(2).accessibilityAddTraits(.isHeader)
                Text(BookCountWords.line(books: page.books.count, finished: page.finishedCount))
                    .foregroundStyle(.secondary)
            }
        }
    }
}
