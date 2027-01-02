import SwiftUI

/// One book: what it is, one button that matters, and the rest of its series.
struct BookView: View {
    let bookId: String

    @State private var slot = ObserverSlot<String, BookPageObserver>()
    @State private var wash = CoverWash()
    @State private var sheet: Sheet?
    /// A click without a connection asks again, and plays the moment it can.
    @State private var search = ServerSearch()
    @FocusState private var focused: Spot?

    @Environment(LibraryPlaces.self) private var places
    @Environment(\.isSignedOut) private var isSignedOut
    @Environment(\.dynamicTypeSize) private var textSize

    private enum Spot: Hashable { case play, chapters, shelf, about, other(String) }

    private enum Sheet: Identifiable {
        case chapters, shelves, about

        var id: Self { self }
    }

    private var observer: BookPageObserver { slot.resolve(id: bookId) { BookPageObserver(bookId: bookId) } }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { WashView(colour: wash.colour).ignoresSafeArea() }
            .task(id: observer.state.page?.book) { await wash.follow(observer.state.page?.book) }
            .fullScreenCover(item: $sheet) { sheetPage($0) }
            // Its chapters have nothing left to show, and this page says what became of the book.
            .onChange(of: observer.state == .gone) { _, isGone in if isGone { sheet = nil } }
            .onChange(of: observer.state.page?.action) { _, action in
                guard let action, action != .unavailable else { return }
                if search.found() { play() }
            }
            .onChange(of: focused) { if focused != .play { search.moveOn() } }
            .keepsFocus($focused, in: spots)
            .onDisappear { search.end() }
            .task(id: search.clicks) {
                guard search.isLooking else { return }
                try? await Task.sleep(for: ServerSearch.time)
                if !Task.isCancelled { search.end() }
            }
            .onChange(of: trouble) { _, trouble in if let trouble { VoiceOverAnnouncement.post(trouble) } }
    }

    private var spots: [[Spot]] {
        guard let page = observer.state.page else { return [] }
        return [
            [.play] + (page.chapters.isEmpty ? [] : [.chapters]) + [.shelf],
            page.about == nil ? [] : [.about],
            (page.series?.others ?? []).map { .other($0.id) }
        ]
    }

    /// Why the book can't play now, if the page knows of something.
    private var trouble: String? {
        switch observer.state.page?.firstStep(isSignedOut: isSignedOut) {
        case .signIn: String(localized: "shell.session_lapsed_title")
        case .askAgain:
            search.isLooking ? String(localized: "tv.looking_for_server") : String(localized: "tv.server_unreachable")
        case .play, nil: nil
        }
    }

    private func play() { TelevisionPlayer.current.play(bookId) }

    @ViewBuilder
    private var content: some View {
        switch observer.state {
        case .loading: ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
        case .gone:
            MessageView(
                title: String(localized: "player.title_playback_no_longer_available"),
                text: String(localized: "tv.cause_playback_no_longer_available")
            ) {
                Button(String(localized: "tv.go_to_books").titleStyled) { places.openBooks() }
            }
        case .ready(let page):
            ScrollView {
                VStack(alignment: .leading, spacing: 70) {
                    HStack(alignment: .top, spacing: 80) {
                        CoverSquare(book: page.book)
                            .frame(width: textSize.isAccessibilitySize ? 410 : 460)
                            .accessibilityHidden(true)
                        words(page)
                    }
                    others(page)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollClipDisabled()
            .defaultFocus($focused, .play)
            // The waiting page had the focus, which would go to whatever is nearest.
            .onAppear { focused = .play }
            // Go to Book opens this page under the player, where it can't have the focus yet.
            .task(id: TelevisionPlayer.current.isOpen) {
                guard !TelevisionPlayer.current.isOpen else { return }
                try? await Task.sleep(for: .milliseconds(100))
                if !Task.isCancelled { focused = .play }
            }
        }
    }

    // MARK: - What it is

    /// Longer titles than this are set smaller, so that all of one can be read.
    private static let longTitle = 60

    private func words(_ page: BookPage) -> some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(page.book.title)
                .font(page.book.title.count > Self.longTitle ? .title3.bold() : .title2.bold())
                .accessibilityAddTraits(.isHeader)
            if !page.book.authorNames.isEmpty { Text(page.book.authorNames).font(.headline).lineLimit(2) }
            Text(page.voiceAndLength).font(.callout).foregroundStyle(.secondary)
            if let series = page.series { Text(series.place).font(.callout).foregroundStyle(.secondary) }
            if let about = page.about { description(about) }
            if let trouble {
                Label(trouble, systemImage: isSignedOut ? "person.crop.circle.badge.exclamationmark" : "wifi.slash")
                    .font(.callout)
                    .padding(.top, Spacing.s)
            }
            buttons(page).padding(.top, Spacing.l)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func description(_ about: String) -> some View {
        Button { sheet = .about } label: {
            Text(PlainWords.of(about))
                .font(.callout)
                .lineLimit(textSize.isAccessibilitySize ? 2 : 3)
                .multilineTextAlignment(.leading)
                .padding(Spacing.m)
        }
        .buttonStyle(QuietButtonStyle())
        .padding(.horizontal, -Spacing.m)
        .focused($focused, equals: .about)
        .accessibilityHint(String(localized: "tv.more"))
    }

    private func buttons(_ page: BookPage) -> some View {
        HStack(spacing: 28) {
            firstButton(page).focused($focused, equals: .play)
            if !page.chapters.isEmpty {
                Button(String(localized: "book.detail_chapters"), systemImage: "list.bullet") { sheet = .chapters }
                    .focused($focused, equals: .chapters)
            }
            Button(String(localized: "book.detail_add_to_shelf_ios"), systemImage: "plus") { sheet = .shelves }
                .focused($focused, equals: .shelf)
        }
        .focusSection()
    }

    /// One button whatever it does, so that it keeps the focus when that changes.
    private func firstButton(_ page: BookPage) -> some View {
        let step = page.firstStep(isSignedOut: isSignedOut)
        let label: (words: String, symbol: String) = switch step {
        case .play: (playWords(page), "play.fill")
        case .askAgain: (String(localized: "common.try_again").titleStyled, "arrow.clockwise")
        case .signIn: (String(localized: "auth.sign_in").titleStyled, "person.crop.circle")
        }
        return Button(label.words, systemImage: label.symbol) {
            switch step {
            case .play: play()
            case .askAgain:
                search.begin()
                observer.tryAgain()
            case .signIn: TelevisionPlayer.current.isSigningIn = true
            }
        }
    }

    private func playWords(_ page: BookPage) -> String {
        if let picked = observer.picked {
            return picked.leftMs > 0
                ? String(localized: .partResumeLeft(DurationFormatting.countingDown(ms: picked.leftMs)))
                : String(localized: "book.detail_listen_again_ios")
        }
        if page.isFinished { return String(localized: "book.detail_listen_again_ios") }
        if page.progress != nil, let left = page.leftMs {
            return String(localized: .tvResumeLeft(DurationFormatting.countingDown(ms: left)))
        }
        return String(localized: "book.detail_play_ios")
    }

    // MARK: - The rest of its series

    @ViewBuilder
    private func others(_ page: BookPage) -> some View {
        if let series = page.series, !series.others.isEmpty {
            VStack(alignment: .leading, spacing: 28) {
                Text(series.name).font(.title3.bold()).accessibilityAddTraits(.isHeader)
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 40) {
                        ForEach(series.others) { book in
                            BookTile(book: book, line: book.authorNames, status: nil) { places.open(.book(book.id)) }
                                .frame(width: 260)
                                .focused($focused, equals: .other(book.id))
                        }
                    }
                }
                .scrollClipDisabled()
            }
            .focusSection()
        }
    }

    // MARK: - Pages over it

    @ViewBuilder
    private func sheetPage(_ sheet: Sheet) -> some View {
        switch sheet {
        case .chapters:
            if let page = observer.state.page { BookChaptersPage(page: page, wash: wash.colour) }
        case .shelves:
            if let page = observer.state.page { ShelvesPage(book: page.book, wash: wash.colour) }
        case .about: AboutPage(bookId: bookId)
        }
    }
}

/// What is left of a click that asked for the server.
///
/// Once the page says again that there is none, nothing is: a book must not start by itself in an empty room.
struct ServerSearch: Equatable {
    /// How long the page looks. The player's own Try Again gives up as late.
    static let time: Duration = .seconds(15)

    /// Whether the page says that it looks.
    private(set) var isLooking = false
    /// How often they asked. Each click has the whole time to itself.
    private(set) var clicks = 0
    /// Whether the book is to play when the server is found.
    private var isWaiting = false

    mutating func begin() {
        isLooking = true
        isWaiting = true
        clicks += 1
    }

    /// They went on to something else, which a book that starts would interrupt.
    mutating func moveOn() { isWaiting = false }

    mutating func end() {
        isLooking = false
        isWaiting = false
    }

    /// The book can play now. True if that is what they are waiting for.
    mutating func found() -> Bool {
        defer { isWaiting = false }
        return isWaiting
    }
}

/// The book's chapters, open on the one they are in. Choosing one plays from it.
private struct BookChaptersPage: View {
    let page: BookPage
    let wash: Color

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let current = page.chapters.first(where: \.isCurrent) ?? page.chapters.first
        let lines = page.chapters.map {
            ChapterLineValue(
                id: $0.id, number: $0.number, title: $0.title, durationMs: $0.durationMs, startMs: $0.startMs,
                book: $0.book, part: $0.part
            )
        }
        SplitPage(book: page.book, title: String(localized: "book.detail_chapters"), wash: wash) {
            if page.chapters.contains(where: \.isCurrent), let current,
               let place = ChapterPlace(of: current.id, in: lines) {
                ChapterPlaceView(place: place)
            }
        } list: {
            ChapterList(
                lines: lines,
                currentId: current?.id, left: nil, isPlaying: false
            ) { line in
                dismiss()
                TelevisionPlayer.current.play(page.book.id, from: line.startMs)
            }
        }
    }
}

/// Text that can be opened. The system's highlight is larger than the text and would cover the lines around it.
private struct QuietButtonStyle: ButtonStyle {
    @Environment(\.isFocused) private var isFocused

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(.white.opacity(isFocused ? 0.2 : 0), in: .rect(cornerRadius: Radius.m))
            .opacity(configuration.isPressed ? 0.7 : 1)
            .animation(.smooth(duration: 0.2), value: isFocused)
    }
}
