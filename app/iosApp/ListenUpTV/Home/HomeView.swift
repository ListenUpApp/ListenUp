import SwiftUI
@preconcurrency import Shared

/// Rows of covers. The book they were last in is first, and already in focus.
struct HomeView: View {
    let isSignedOut: Bool

    @State private var observer = HomeObserver(
        home: KoinHelper.shared.getHomeViewModel(), discover: KoinHelper.shared.getDiscoverViewModel()
    )
    @State private var partStarter = PartStarterObserver(viewModel: KoinHelper.shared.getPartStarterViewModel())
    /// The card in focus, by row: one book may be in several.
    @FocusState private var focused: Spot?
    @State private var wash = CoverWash()
    @Environment(LibraryPlaces.self) private var places

    struct Spot: Hashable {
        let row: HomeRow.Kind
        let id: String
    }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { WashView(colour: wash.colour).ignoresSafeArea() }
            .task(id: focused) { await wash.follow(book(at: focused)) }
            .onChange(of: partStarter.startCount) { TelevisionPlayer.current.isOpen = true }
            .alert(
                partStarter.question.map(PartText.title) ?? "",
                isPresented: Binding(
                    get: { partStarter.question != nil }, set: { if !$0 { partStarter.dismissQuestion() } }
                ),
                presenting: partStarter.question
            ) { question in
                Button(String(localized: "common.play")) { partStarter.playAnyway(question) }
                Button(String(localized: "common.cancel"), role: .cancel) {}
            } message: { question in
                Text(PartText.message(question))
            }
            .onChange(of: loaded, initial: true) { _, card in observer.follow(loaded: card) }
            .onChange(of: observer.page) { before, page in
                ScreenRest.shared.covers = page.covers
                if !before.hasRows, case .rows(let rows, _) = page { focused = first(of: rows) }
            }
    }

    private var loaded: HomeCard? { TelevisionPlayer.loadedCard }

    @ViewBuilder
    private var content: some View {
        switch observer.page {
        case .loading:
            // With nothing to hold the focus, the sidebar would take it and open.
            ProgressView().accessibilityLabel(String(localized: "tv.loading_a11y")).focusable()
        case .failed:
            MessageView(title: String(localized: "home.couldnt_load"), text: String(localized: "tv.failed_text")) {
                tryAgain
            }
        case .empty:
            MessageView(
                title: String(localized: "library.empty_title").titleStyled, text: String(localized: "tv.empty_text")
            ) { tryAgain }
        case .arriving(let arrived, let soFar):
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    ArrivingView(arrived: arrived).focusable(soFar == nil)
                    if let soFar { row(soFar) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollClipDisabled()
        case .rows(let rows, let notice):
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    header(notice)
                    ForEach(rows) { row($0) }
                }
            }
            .scrollClipDisabled()
            .defaultFocus($focused, first(of: rows))
        }
    }

    private var tryAgain: some View {
        Button(String(localized: "common.try_again").titleStyled) { observer.tryAgain() }
    }

    @ViewBuilder
    private func header(_ notice: HomeNotice?) -> some View {
        SignInAgain(isSignedOut: isSignedOut) {
            if let notice {
                Label(notice.text, systemImage: notice.symbol)
                    .foregroundStyle(.secondary)
                if notice == .listeningNotLoaded { tryAgain }
            }
        }
    }

    private func row(_ row: HomeRow) -> some View {
        VStack(alignment: .leading, spacing: 28) {
            Text(row.kind.title).font(.title3.bold()).accessibilityAddTraits(.isHeader)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 40) {
                    switch row.content {
                    case .books(let cards):
                        ForEach(cards) { card in
                            let spot = Spot(row: row.kind, id: card.id)
                            HomeCardView(
                                card: card, size: row.kind.coverSize,
                                showsWords: row.kind.isLarge || focused == spot, isBesideParts: row.hasParts,
                                playPart: card.entryId.map { part in { play(part, of: card.book) } }
                            ) { open(card, in: row.kind) }
                            .focused($focused, equals: spot)
                        }
                    case .shelves(let shelves):
                        ForEach(shelves) { shelf in
                            HomeShelfView(shelf: shelf, size: row.kind.coverSize) { places.open(.shelf(shelf.id)) }
                                .focused($focused, equals: Spot(row: row.kind, id: shelf.id))
                        }
                    }
                }
            }
            .scrollClipDisabled()
        }
        .focusSection()
    }

    /// What they are in the middle of plays. Of anything else they see first what it is.
    private func open(_ card: HomeCard, in row: HomeRow.Kind) {
        if row != .continueListening {
            places.open(.book(card.book.id))
        } else if let part = card.entryId {
            play(part, of: card.book)
        } else {
            TelevisionPlayer.current.play(card.book.id)
        }
    }

    private func play(_ part: String, of book: BookRow) { partStarter.play(part, of: book.title) }

    private func first(of rows: [HomeRow]) -> Spot? {
        guard let row = rows.first else { return nil }
        return switch row.content {
        case .books(let cards): cards.first.map { Spot(row: row.kind, id: $0.id) }
        case .shelves(let shelves): shelves.first.map { Spot(row: row.kind, id: $0.id) }
        }
    }

    private func book(at spot: Spot?) -> BookRow? {
        guard let spot else { return nil }
        let rows: [HomeRow] = switch observer.page {
        case .rows(let rows, _): rows
        case .arriving(_, let soFar): [soFar].compactMap(\.self)
        case .loading, .failed, .empty: []
        }
        return switch rows.first(where: { $0.kind == spot.row })?.content {
        case .books(let cards): cards.first { $0.id == spot.id }?.book
        case .shelves(let shelves): shelves.first { $0.id == spot.id }?.covers.first
        case nil: nil
        }
    }
}

private extension HomeRow.Kind {
    var title: String {
        switch self {
        case .continueListening: String(localized: "home.continue_listening_ios")
        case .somethingNew: String(localized: "home.welcome_headline").titleStyled
        case .upNext: String(localized: "series.order_up_next").titleStyled
        case .recentlyAdded: String(localized: "discover.recently_added_ios")
        case .soFar: String(localized: "tv.here_so_far").titleStyled
        case .shelves: String(localized: "home.my_shelves_ios")
        case .others: String(localized: "tv.others_listening").titleStyled
        }
    }

    /// Whether they pick up a book here.
    var isLarge: Bool { self == .continueListening || self == .somethingNew }

    /// Four across, or six: Apple's own grids.
    var coverSize: CGFloat { isLarge ? 410 : 260 }
}

private extension HomeNotice {
    var symbol: String { self == .listeningNotLoaded ? "exclamationmark.triangle" : "wifi.slash" }

    var text: String {
        switch self {
        case .serverUnreachable: String(localized: "tv.server_unreachable")
        case .offline: String(localized: "tv.offline")
        case .listeningNotLoaded: String(localized: "home.couldnt_load_listening")
        }
    }
}

/// A library on its way here for the first time, or again after tvOS made room.
private struct ArrivingView: View {
    let arrived: HomeSources.Arrived?

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text(String(localized: "tv.arriving").titleStyled).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            if let arrived {
                Text(String(localized: .homeArrivingCount(arrived.books.formatted(), arrived.total.formatted())))
                    .foregroundStyle(.secondary)
                ProgressView(value: Double(arrived.books), total: Double(arrived.total))
                    .tint(Color(.brandCoral))
                    .frame(width: 900)
            } else {
                ProgressView()
            }
            Text(String(localized: "home.arriving_body")).foregroundStyle(.secondary)
        }
    }
}
