import SwiftUI

/// A cover on Home. It lifts when it has the focus.
struct HomeCardView: View {
    let card: HomeCard
    let size: CGFloat
    /// Small covers say their names only in focus. The room for them is always there, so nothing jumps.
    let showsWords: Bool
    /// A part in the row says which book it is from. The others leave the same room, so the row keeps its height as it
    /// scrolls.
    let isBesideParts: Bool
    /// Plays the part that comes next. Nil for any other card, whose menu plays the book.
    let playPart: (() -> Void)?
    let open: () -> Void

    private var player: TelevisionPlayer { .current }
    /// A part that comes next is not what plays, though its book may be.
    private var isPlaying: Bool {
        card.listener == nil && card.entryId == nil && player.observer.currentBookId == card.book.id
            && player.observer.isPlaybackActive
    }

    /// "Playing · 21 hr, 8 min left" under the book that plays.
    private var shown: HomeCard {
        guard isPlaying else { return card }
        return card.playing(
            player.part.part, positionMs: player.observer.displayBookPositionMs,
            bookLeftMs: player.observer.progress.bookRemainingMs
        )
    }

    var body: some View {
        let shown = shown
        Button(action: open) {
            CoverSquare(book: card.book)
                .overlay(alignment: .bottom) { CoverProgress(fraction: card.fraction) }
                .overlay(alignment: .bottomTrailing) { face }
                .overlay(alignment: .bottomLeading) { bars }
                .frame(width: size)
                .hoverEffect(.highlight)
            Group {
                Text(shown.name).lineLimit(1)
                if let from = shown.from { Text(from).font(.caption).lineLimit(1) }
                Text(shown.line ?? " ")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                if isBesideParts, shown.from == nil { Text(" ").font(.caption) }
            }
            .opacity(showsWords ? 1 : 0)
        }
        .buttonStyle(.borderless)
        .bookMenu(card.book, playPart: playPart)
        .playsOnPlayPause(playPart)
        .frame(width: size)
        .accessibilityLabel(shown.spoken)
    }

    @ViewBuilder
    private var bars: some View {
        if isPlaying {
            PlayingBars(isPlaying: true)
                .foregroundStyle(Color(.brandCoral))
                .padding(Spacing.m)
                .background(.black, in: .circle)
                .padding(Spacing.s)
                .padding(.bottom, card.fraction == nil ? 0 : Spacing.xxl)
        }
    }

    @ViewBuilder
    private var face: some View {
        if let listener = card.listener {
            ListenerFace(listener: listener)
        }
    }
}

private extension View {
    /// The remote's Play/Pause plays the part in focus. While something plays it pauses that, as on any other card.
    @ViewBuilder
    func playsOnPlayPause(_ playPart: (() -> Void)?) -> some View {
        if let playPart {
            onPlayPauseCommand {
                if TelevisionPlayer.isListening {
                    TelevisionPlayer.current.observer.primaryAction()
                } else {
                    playPart()
                }
            }
        } else {
            self
        }
    }
}

/// Somebody's initials in the corner of the book they are in.
private struct ListenerFace: View {
    let listener: HomeCard.Listener

    var body: some View {
        FaceView(
            face: ProfileFaceValue(
                id: listener.userId, name: listener.name, firstName: listener.firstName, userId: listener.userId
            ),
            size: 76
        )
        .padding(Spacing.xs)
        .background(.black, in: .circle)
        .padding(Spacing.xs)
    }
}

/// A shelf: its first four covers, and always its name, which four small covers don't say.
struct HomeShelfView: View {
    let shelf: HomeShelf
    /// Nil for as wide as its place is.
    var size: CGFloat?
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            CoverMosaic(covers: shelf.covers)
                .frame(width: size, height: size)
                .hoverEffect(.highlight)
            Text(shelf.name).lineLimit(1)
            Text(BookCountWords.line(books: shelf.bookCount, finished: 0)).font(.caption).foregroundStyle(.secondary)
        }
        .buttonStyle(.borderless)
        .frame(width: size)
    }
}
