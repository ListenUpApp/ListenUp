import SwiftUI
import UIKit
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
    /// Whether something else of the page has it: the words over an empty page, or a button under them.
    @FocusState private var isOnWords: Bool
    @State private var wash = CoverWash()
    @State private var landing = HomeLanding()
    /// Counts the times the focus goes to the first card.
    @State private var landings = 0
    @State private var landed = 0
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
            .asksBeforeLosingPlace(partStarter)
            .onChange(of: loaded, initial: true) { _, card in observer.follow(loaded: card) }
            .onChange(of: page) { before, page in
                ScreenRest.shared.covers = page.covers
                landing.pageChanged(from: before, to: page, at: .now)
                if landing.isDue(from: before, to: page, isHere: isHere) { landings += 1 }
            }
            .onChange(of: isHere) { if !isHere { landing.focusLeft(at: .now) } }
            .task(id: landings) { await land() }
            .onReceive(NotificationCenter.default.publisher(for: UIFocusSystem.didUpdateNotification)) { update in
                let context = update.userInfo?[UIFocusSystem.focusUpdateContextUserInfoKey] as? UIFocusUpdateContext
                // Only a press on the remote has a heading. The system moves the focus without one.
                if let context, !context.focusHeading.isEmpty { landing.personMoved() }
            }
            .keepsFocus($focused, in: spots)
            .onChange(of: isSignedOut) { landing = HomeLanding() }
    }

    /// Puts the focus on the first card, once that is on screen: before, it can't take it.
    private func land() async {
        guard landings > landed else { return }
        landed = landings
        try? await Task.sleep(for: .milliseconds(100))
        if !Task.isCancelled { focused = page.firstRow.flatMap(first(of:)) }
    }

    private var isHere: Bool { focused != nil || isOnWords }

    private var page: HomePage { observer.page.seen(isSignedOut: isSignedOut) }

    private var loaded: HomeCard? { TelevisionPlayer.loadedCard }

    @ViewBuilder
    private var content: some View {
        switch page {
        case .loading:
            // With nothing to hold the focus, the sidebar would take it and open.
            ProgressView().accessibilityLabel(String(localized: "tv.loading_a11y")).focusable().focused($isOnWords)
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
                    ArrivingView(arrived: arrived).focusable(soFar == nil).focused($isOnWords)
                    if let soFar { row(soFar) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollClipDisabled()
        case .stopped(let notice, nil):
            MessageView(symbol: notice.symbol, title: notice.text.titleStyled, text: notice.explanation) {
                wayOn(from: notice)
            }
        case .stopped(let notice, let soFar?):
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    VStack(alignment: .leading, spacing: 24) {
                        Text(notice.text.titleStyled).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                        Text(notice.explanation).foregroundStyle(.secondary)
                        wayOn(from: notice)
                    }
                    .focusSection()
                    row(soFar)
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
            .defaultFocus($focused, rows.first.flatMap(first(of:)))
        }
    }

    private var tryAgain: some View {
        Button(String(localized: "common.try_again").titleStyled) {
            landing = HomeLanding()
            observer.tryAgain()
        }
        .focused($isOnWords)
    }

    @ViewBuilder
    private func wayOn(from notice: HomeNotice) -> some View {
        if notice == .signedOut { SignInButton().focused($isOnWords) } else { tryAgain }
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

    private func open(_ card: HomeCard, in row: HomeRow.Kind) {
        switch card.press(in: row) {
        case .playPart(let part): play(part, of: card.book)
        case .playWholeBook: TelevisionPlayer.current.playWholeBook(card.book.id)
        case .play: TelevisionPlayer.current.play(card.book.id)
        case .open: places.open(.book(card.book.id))
        }
    }

    private func play(_ part: String, of book: BookRow) { partStarter.play(part, of: book.title) }

    private func first(of row: HomeRow) -> Spot? { spots(of: row).first }

    private func spots(of row: HomeRow) -> [Spot] {
        switch row.content {
        case .books(let cards): cards.map { Spot(row: row.kind, id: $0.id) }
        case .shelves(let shelves): shelves.map { Spot(row: row.kind, id: $0.id) }
        }
    }

    private var spots: [[Spot]] { rows.map(spots(of:)) }

    private var rows: [HomeRow] {
        switch page {
        case .rows(let rows, _): rows
        case .arriving(_, let soFar), .stopped(_, let soFar): [soFar].compactMap(\.self)
        case .loading, .failed, .empty: []
        }
    }

    private func book(at spot: Spot?) -> BookRow? {
        guard let spot else { return nil }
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
    var symbol: String {
        switch self {
        case .serverUnreachable, .offline: "wifi.slash"
        case .listeningNotLoaded: "exclamationmark.triangle"
        case .signedOut: "person.crop.circle.badge.exclamationmark"
        }
    }

    var explanation: String {
        self == .signedOut
            ? String(localized: "tv.cause_auth_session_expired") : String(localized: "tv.failed_text")
    }

    var text: String {
        switch self {
        case .serverUnreachable: String(localized: "tv.server_unreachable")
        case .offline: String(localized: "tv.offline")
        case .listeningNotLoaded: String(localized: "home.couldnt_load_listening")
        case .signedOut: String(localized: "shell.session_lapsed_title")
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
