import Foundation

/// A cover on Home and the words under it.
struct HomeCard: Identifiable, Equatable {
    let book: BookRow
    /// The part of the book they are in or that comes next, if a reading order plays one: say a story of a collection.
    var part: String?
    /// The part to start, by its place in the reading order, if that is what comes next.
    var entryId: String?
    /// Whether it comes after what they finished, so that a book is meant as itself: not the part they were in.
    var isNext = false
    /// The one thing worth knowing about the book here: what is left of it, or who wrote it.
    var line: String?
    /// How far a started book is.
    var fraction: Double?
    /// Who else is listening to it.
    var listener: Listener?

    struct Listener: Equatable {
        let userId: String
        let name: String

        var firstName: String { name.split(separator: " ").first.map(String.init) ?? name }
    }

    /// Two people may be listening to one book, and two of its parts may come next.
    var id: String { [book.id, entryId, listener?.userId].compactMap(\.self).joined(separator: ":") }

    /// What it is called: a part goes by its own name.
    var name: String { part ?? book.title }

    /// "from Low Water and Other Stories": the book a part is from. Nil for a book.
    var from: String? { part.map { PartLine.from(part: $0, book: book.title) } }

    /// What a press on a card does.
    enum Press: Equatable { case playPart(String), playWholeBook, play, open }

    /// What they are in the middle of plays, and so does a part wherever it stands: its book's page can't start it. Of
    /// anything else they see first what it is.
    func press(in row: HomeRow.Kind) -> Press {
        if let entryId { return .playPart(entryId) }
        guard row == .continueListening else { return .open }
        return isNext ? .playWholeBook : .play
    }

    /// The card of the book in the player. While it plays, `playing(_:positionMs:bookLeftMs:)` says more than this. Nil
    /// once the book has finished or has left the library: there is nothing to go on with.
    static func loaded(_ book: BookRow, part: String?, in player: PlayerSnapshot) -> HomeCard? {
        guard !player.isFinished, player.errorCode != "PLAYBACK_NO_LONGER_AVAILABLE" else { return nil }
        let isPaused = !player.isPreparing && !player.isErrored
        return HomeCard(book: book, part: part, line: isPaused ? String(localized: "player.mini_paused") : nil)
    }

    /// The card while its book plays. What plays is a moment ahead of what was saved, and may be another part.
    func playing(_ heard: PartValue?, positionMs: Int64, bookLeftMs: Int64) -> HomeCard {
        var card = self
        card.part = heard?.name
        card.line = String(localized: .playerSheetPlayingLeft(
            DurationFormatting.countingDown(ms: heard?.leftMs(at: positionMs) ?? bookLeftMs)
        ))
        return card
    }

    /// What VoiceOver says. What is next says how far it was heard; a card in progress says what is left instead.
    var spoken: String {
        if let listener { return String(localized: .tvListenerA11Y(listener.firstName, name)) }
        let words = CoverAccessibility.label(title: name, author: from ?? book.authorNames) ?? ""
        let heard = entryId == nil ? nil : fraction.map {
            String(format: String(localized: "library.card_progress_a11y"), Int(($0 * 100).rounded()))
        }
        return [words, line == book.authorNames ? nil : line, heard].compactMap(\.self).joined(separator: ", ")
    }
}

/// One of the listener's own shelves: its first covers, its name and how much is on it.
struct HomeShelf: Identifiable, Equatable {
    let id: String
    let name: String
    let bookCount: Int
    let covers: [BookRow]
}

/// One row of Home. A row with nothing in it isn't there.
struct HomeRow: Identifiable, Equatable {
    enum Kind { case continueListening, somethingNew, upNext, recentlyAdded, soFar, shelves, others }

    enum Content: Equatable {
        case books([HomeCard])
        case shelves([HomeShelf])

        var isEmpty: Bool {
            switch self {
            case .books(let books): books.isEmpty
            case .shelves(let shelves): shelves.isEmpty
            }
        }
    }

    let kind: Kind
    let content: Content

    var id: Kind { kind }

    /// Whether one of its books is a part, whose words take a line more.
    var hasParts: Bool {
        if case .books(let cards) = content { cards.contains { $0.part != nil } } else { false }
    }

    init?(_ kind: Kind, _ content: Content) {
        guard !content.isEmpty else { return nil }
        self.kind = kind
        self.content = content
    }
}

/// Something that keeps new things away. Trying again may help, except where their sign-in has lapsed.
enum HomeNotice: Equatable { case serverUnreachable, offline, listeningNotLoaded, signedOut }

/// What Home is made from.
struct HomeSources: Equatable {
    /// A list that arrives on its own.
    enum Part<Value: Equatable>: Equatable {
        case loading
        case ready(Value)
        case failed

        var value: Value? { if case .ready(let value) = self { value } else { nil } }
    }

    struct Listening: Equatable {
        var inProgress: [HomeCard] = []
        /// The one that follows a book finished lately.
        var next: HomeCard?
        /// Something to begin, with nothing in progress.
        var candidate: HomeCard?
        var upNext: [HomeCard] = []
        var shelves: [HomeShelf] = []
        var isArriving = false
        var arrived: Arrived?
        var notice: HomeNotice?
    }

    /// How many of a library's books are here, once both numbers are known.
    struct Arrived: Equatable {
        let books: Int
        let total: Int
    }

    var listening: Part<Listening> = .loading
    var failure: String?
    var fresh: Part<[HomeCard]> = .loading
    var recent: Part<[HomeCard]> = .loading
    var others: Part<[HomeCard]> = .loading
    /// The book in the player, playing or paused, while there is something of it to go on with.
    var loaded: HomeCard?
}

/// What Home shows.
enum HomePage: Equatable {
    case loading
    /// Home could not be read at all.
    case failed(String)
    /// The first books are on their way, and nothing is in progress yet.
    case arriving(HomeSources.Arrived?, soFar: HomeRow?)
    /// Nothing to go on with, and why: the library can't come until that is put right.
    case stopped(HomeNotice, soFar: HomeRow?)
    case empty
    case rows([HomeRow], notice: HomeNotice?)

    /// The row at the top, if there are covers at all.
    var firstRow: HomeRow? {
        switch self {
        case .rows(let rows, _): rows.first
        case .arriving(_, let soFar), .stopped(_, let soFar): soFar
        case .loading, .failed, .empty: nil
        }
    }

    var hasRows: Bool { if case .rows = self { true } else { false } }

    /// The person's own books on it, each once.
    var covers: [BookRow] {
        guard case .rows(let rows, _) = self else { return [] }
        let books = rows.filter { $0.kind != .others }.flatMap { row -> [BookRow] in
            if case .books(let cards) = row.content { cards.map(\.book) } else { [] }
        }
        var seen: Set<String> = []
        return books.filter { seen.insert($0.id).inserted }
    }

    /// The most books the first row holds.
    static let mostInFirstRow = 10

    /// The covers that show while the library arrives.
    var coversSoFar: [HomeCard] {
        switch self {
        case .arriving(_, let soFar), .stopped(_, let soFar):
            if case .books(let books) = soFar?.content { books } else { [] }
        case .loading, .failed, .empty, .rows: []
        }
    }

    /// The covers on screen, as they are now, and after them the new ones. The newest books would push each other out
    /// about twice a second.
    private static func kept(_ shown: [HomeCard], with recent: [HomeCard]) -> [HomeCard] {
        let kept = shown.map { card in recent.first { $0.id == card.id } ?? card }
        let added = recent.filter { card in !shown.contains { $0.id == card.id } }
        return Array((kept + added).prefix(mostInFirstRow))
    }

    /// `shown` is what `coversSoFar` was on the page before this one.
    init(_ sources: HomeSources, shown: [HomeCard] = []) {
        guard let listening = sources.listening.value else {
            self = if case .failed = sources.listening { .failed(sources.failure ?? "") } else { .loading }
            return
        }
        let recent = sources.recent.value ?? []
        let started = Self.started(listening, loaded: sources.loaded)
        if started.isEmpty, listening.notice != .listeningNotLoaded {
            if listening.isArriving {
                let soFar = HomeRow(.soFar, .books(Self.kept(shown, with: recent)))
                if let notice = listening.notice {
                    self = .stopped(notice, soFar: soFar)
                } else {
                    self = .arriving(listening.arrived, soFar: soFar)
                }
                return
            }
            if sources.fresh == .loading || sources.recent == .loading {
                self = .loading
                return
            }
        }
        let first = started.isEmpty && listening.notice != .listeningNotLoaded
            ? HomeRow(.somethingNew, .books(Self.new(listening, fresh: sources.fresh.value ?? [])))
            : HomeRow(.continueListening, .books(started))
        let rows = [
            first,
            HomeRow(.upNext, .books(listening.upNext.filter { next in !(first?.holds(next) ?? false) })),
            HomeRow(.recentlyAdded, .books(recent)),
            HomeRow(.shelves, .shelves(listening.shelves)),
            HomeRow(.others, .books(sources.others.value ?? []))
        ].compactMap(\.self)
        self = if !rows.isEmpty {
            .rows(rows, notice: listening.notice)
        } else if let notice = listening.notice {
            .stopped(notice, soFar: nil)
        } else {
            .empty
        }
    }

    /// The page for somebody whose sign-in may have lapsed: then nothing more can come, and trying again won't help.
    func seen(isSignedOut: Bool) -> HomePage {
        guard isSignedOut else { return self }
        return switch self {
        case .arriving(_, let soFar), .stopped(_, let soFar): .stopped(.signedOut, soFar: soFar)
        case .failed, .empty: .stopped(.signedOut, soFar: nil)
        case .loading, .rows: self
        }
    }

    private static func started(_ listening: HomeSources.Listening, loaded: HomeCard?) -> [HomeCard] {
        let next = listening.next.flatMap { next in listening.inProgress.contains { $0.id == next.id } ? nil : next }
        let started = [next].compactMap(\.self) + listening.inProgress
        // In its closing credits a book is no longer in progress, and nor is a story heard before. It stays
        // within reach while the player can go on with it, paused too. A pause in the credits finishes the book.
        let loaded = loaded.flatMap { loaded in started.contains { $0.id == loaded.id } ? nil : loaded }
        return Array(([loaded].compactMap(\.self) + started).prefix(mostInFirstRow))
    }

    /// First what follows the series they finished, then books that open a series or stand alone.
    private static func new(_ listening: HomeSources.Listening, fresh: [HomeCard]) -> [HomeCard] {
        let others = fresh.filter { $0.book.id != listening.candidate?.book.id }
        return Array(([listening.candidate].compactMap(\.self) + others).prefix(mostInFirstRow))
    }
}

/// When the focus goes to Home's first card by itself: as the first covers come, and again as the whole library
/// does. Until then nothing here can hold it, and the sidebar takes it. Whoever has moved it since keeps it where they
/// put it.
struct HomeLanding: Equatable {
    private var hasMoved = false
    private var changedAt: ContinuousClock.Instant?

    /// How soon after another page came the focus may leave because what had it is gone.
    private static let settling: Duration = .milliseconds(500)

    mutating func personMoved() { hasMoved = true }

    mutating func pageChanged(from before: HomePage, to page: HomePage, at now: ContinuousClock.Instant) {
        if before.shape != page.shape { changedAt = now }
    }

    /// The focus went from Home to the sidebar. With the page unchanged only the person can have done that.
    mutating func focusLeft(at now: ContinuousClock.Instant) {
        if changedAt.map({ now - $0 > Self.settling }) ?? true { hasMoved = true }
    }

    /// `isHere` is whether something on the page before has the focus: that makes way for what comes.
    func isDue(from before: HomePage, to page: HomePage, isHere: Bool) -> Bool {
        guard !hasMoved || isHere else { return false }
        return page.firstRow != nil && (before.firstRow == nil || (page.hasRows && !before.hasRows))
    }
}

private extension HomePage {
    /// What there is on the page to hold the focus.
    enum Shape: Equatable {
        case loading, failed, empty, rows
        case arriving(hasCovers: Bool)
        case stopped(hasCovers: Bool)
    }

    var shape: Shape {
        switch self {
        case .loading: .loading
        case .failed: .failed
        case .empty: .empty
        case .rows: .rows
        case .arriving(_, let soFar): .arriving(hasCovers: soFar != nil)
        case .stopped(_, let soFar): .stopped(hasCovers: soFar != nil)
        }
    }
}

private extension HomeRow {
    func holds(_ card: HomeCard) -> Bool {
        if case .books(let books) = content { books.contains { $0.id == card.id } } else { false }
    }
}
