import SwiftUI

/// The player, seen from a sofa and worked in the dark.
struct PlayerView: View {
    let player: TelevisionPlayer

    enum Sheet: Identifiable {
        case chapters, about, shelves

        var id: Self { self }
    }

    @State private var sheet: Sheet?
    @State private var isSlow = false
    @State private var wash = CoverWash()

    private var page: PlayerPage { PlayerPage(player.observer.snapshot, part: player.part, isSlow: isSlow) }

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .task(id: player.observer.currentBookId) { await wash.follow(player.observer.loadedBook) }
            .task(id: player.observer.isPreparing) {
                isSlow = false
                guard player.observer.isPreparing else { return }
                try? await Task.sleep(for: .seconds(2))
                isSlow = !Task.isCancelled
            }
            .onPlayPauseCommand { player.observer.primaryAction() }
            .fullScreenCover(item: $sheet) { sheet in
                sheetPage(sheet)
                    .onPlayPauseCommand { player.observer.primaryAction() }
            }
            .onChange(of: player.isOpen) { if !player.isOpen { sheet = nil } }
    }

    @ViewBuilder
    private var content: some View {
        switch page {
        case .controls:
            TransportView(player: player, wash: wash.colour, isCovered: sheet != nil) { sheet = $0 }
        case .starting:
            PlayerMessage(player: player, title: String(localized: "player.mini_starting"), isBusy: true) {
                Button(String(localized: "common.cancel")) {
                    player.observer.pause()
                    player.isOpen = false
                }
            }
            .background { background }
        case .reconnecting:
            PlayerMessage(
                player: player, title: String(localized: "player.reconnecting"),
                text: String(localized: "tv.place_dropped")
            ) {
                Button(String(localized: "common.try_again").titleStyled) { player.observer.retry() }
                chooseAnother
            }
            .background { background }
        case .problem(let card): ProblemView(player: player, card: card).background { background }
        case .finished(let finished):
            FinishedView(player: player, finished: finished)
                .asksBeforeLosingPlace(player.observer.storyStarter)
                .onDisappear { player.observer.storyStarter.dismissQuestion() }
                .background { background }
        case .partFinished(let ended):
            PartFinishedView(player: player, ended: ended)
                .asksBeforeLosingPlace(player.storyStarter)
                .onDisappear { player.storyStarter.dismissQuestion() }
                .background { background }
        case .waiting:
            ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
                .background { background }
        }
    }

    private var background: some View { WashView(colour: wash.colour).ignoresSafeArea() }

    private var chooseAnother: some View {
        Button(String(localized: "tv.choose_another").titleStyled) { player.isOpen = false }
    }

    @ViewBuilder
    private func sheetPage(_ sheet: Sheet) -> some View {
        switch sheet {
        case .chapters: PlayingChaptersPage(player: player, wash: wash.colour)
        case .about: AboutPage(bookId: player.observer.currentBookId ?? "", timeLeft: PlayerWords.left(player))
        case .shelves: ShelvesPage(book: player.observer.loadedBook, wash: wash.colour)
        }
    }
}

/// The small cover in the middle, what has happened, and what can be done about it.
struct PlayerMessage<Actions: View>: View {
    let player: TelevisionPlayer
    let title: String
    var text: String?
    var isBusy = false
    @ViewBuilder let actions: Actions

    var body: some View {
        VStack(spacing: 28) {
            CoverSquare(book: player.observer.loadedBook).frame(width: 300).accessibilityHidden(true)
            if isBusy { ProgressView() }
            Text(title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            Text(text ?? PlayerWords.underName(player)).foregroundStyle(.secondary).frame(maxWidth: 1200)
            HStack(spacing: 32) { actions }
                .padding(.top, Spacing.m)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onAppear { VoiceOverAnnouncement.post([title, text].compactMap(\.self).joined(separator: " ")) }
    }
}

/// The book can't play: why, and what to do about it.
private struct ProblemView: View {
    let player: TelevisionPlayer
    let card: PlayerCardModel

    var body: some View {
        if case .problem(let title, let cause, let placeSaved, let reference, _) = card.kind {
            let own = ownCause
            PlayerMessage(
                player: player, title: own == nil ? title : String(localized: "tv.cant_play"),
                text: [
                    own ?? cause, own == nil && placeSaved ? String(localized: "player.place_saved") : nil, reference
                ].compactMap(\.self).joined(separator: " ")
            ) {
                ForEach(choices, id: \.self) { action in
                    Button(words(for: action)) { act(action) }
                }
            }
        }
    }

    private var code: String { player.observer.snapshot.errorCode?.lowercased() ?? "" }

    /// Why, in words for a device that keeps no books. Nil where the player's own words hold here too.
    private var ownCause: String? {
        let key = "tv.cause_" + code
        let cause = String(localized: String.LocalizationValue(key))
        return cause == key ? nil : cause
    }

    /// Looking after the library is not for a television. And trying again won't teach one a new kind of file, so
    /// another book comes first then.
    private var choices: [PlayerCardModel.Action] {
        let all = [card.primary, card.secondary].compactMap(\.self).filter { $0 != .openInbox }
        return code == "playback_unsupported_format" ? all.reversed() : all
    }

    private func words(for action: PlayerCardModel.Action) -> String {
        switch action {
        case .dismiss, .closeBook: String(localized: "tv.choose_another").titleStyled
        case .retry: String(localized: "common.try_again").titleStyled
        default: action.title
        }
    }

    private func act(_ action: PlayerCardModel.Action) {
        switch action {
        case .signIn:
            player.isOpen = false
            player.isSigningIn = true
        case .dismiss, .closeBook:
            player.observer.onCardAction(action)
            player.isOpen = false
        default: player.observer.onCardAction(action)
        }
    }
}
