import SwiftUI
import ListenupContract
@preconcurrency import Shared

/// The end of a book. It never goes on by itself: whoever was listening may be asleep.
struct FinishedView: View {
    let player: TelevisionPlayer
    let finished: FinishedModel

    @FocusState private var isOnNext: Bool

    var body: some View {
        EndingPage(book: player.observer.loadedBook, name: player.observer.bookTitle) {
            Text(String(localized: "home.how_was_it")).font(.callout).foregroundStyle(.secondary)
            StarRating(yours: finished.yourHalfStars) { player.observer.rate(halfStars: $0) }
        } next: {
            if let next = finished.next {
                NextUp(
                    follows: next.orderName ?? next.seriesName,
                    book: BookRow(
                        id: next.id, title: next.title, authorNames: "", hasDocuments: false,
                        coverPath: next.coverPath, coverHash: next.coverHash
                    ),
                    name: next.title,
                    about: [
                        next.sequenceLabel.map { String(localized: .playerNpNextInSeriesBook($0)) },
                        DurationFormatting.abbreviated(ms: next.durationMs)
                    ]
                )
            }
        } actions: {
            if finished.next != nil {
                Button(PlayerCardModel.Action.playNextBook.title, systemImage: "play.fill") {
                    player.observer.onCardAction(.playNextBook)
                }
                .focused($isOnNext)
            } else {
                Button(PlayerCardModel.Action.listenAgain.title, systemImage: "arrow.clockwise") {
                    player.observer.onCardAction(.listenAgain)
                }
            }
            Button(String(localized: "common.done")) { player.isOpen = false }
        }
        // With nothing to go on to, the stars have it.
        .onChange(of: finished.next?.id, initial: true) { if finished.next != nil { isOnNext = true } }
    }
}

/// The end of a part of a book that a reading order played on its own. What comes next is the order's, and the book
/// isn't finished by it, so there are no stars.
struct PartFinishedView: View {
    let player: TelevisionPlayer
    let ended: PartEndedValue

    var body: some View {
        EndingPage(book: player.observer.loadedBook, name: ended.part.name) {
            Text(PlayerWords.from(part: ended.part.name, book: player.observer.bookTitle)).foregroundStyle(.secondary)
            ForEach(notes, id: \.self) { Text($0) }
        } next: {
            if let next = ended.next {
                NextUp(
                    follows: next.orderName, book: next.book, name: next.name,
                    about: [
                        next.partName.map { PlayerWords.from(part: $0, book: next.book.title) },
                        String(localized: .tvPlaceOfAll(Int32(next.number), Int32(next.total))),
                        DurationFormatting.abbreviated(ms: next.durationMs)
                    ]
                )
            }
        } actions: {
            if ended.next != nil {
                Button(String(localized: "part.play_next").titleStyled, systemImage: "play.fill") {
                    player.playNextPart()
                }
            }
            withTheBook
            if ended.next == nil {
                Button(PlayerCardModel.Action.listenAgain.title, systemImage: "arrow.clockwise") {
                    player.listenAgainToPart()
                }
            }
            Button(String(localized: "common.done")) { player.isOpen = false }
        }
    }

    private var notes: [String] {
        [
            ended.next == nil ? ended.completedOrder.map { String(localized: .partLastInOrder($0)) } : nil,
            ended.book == .markFinished ? String(localized: "part.heard_every") : nil,
            ended.book == .markedFinished ? String(localized: "part.book_marked_finished") : nil,
            ended.isTimerUp ? String(localized: "part.timer_stopped") : nil
        ].compactMap(\.self)
    }

    /// Always at the same place, so that taking it back needs no other button.
    @ViewBuilder
    private var withTheBook: some View {
        if ended.book != .over {
            Button(bookWords.titleStyled) {
                switch ended.book {
                case .keepPlaying: player.keepPlayingTheBook()
                case .markFinished: player.markBookFinished()
                case .markedFinished: player.undoMarkBookFinished()
                case .over: break
                }
            }
        }
    }

    private var bookWords: String {
        switch ended.book {
        case .keepPlaying: String(localized: "part.keep_playing")
        case .markFinished: String(localized: "part.mark_book_finished")
        case .markedFinished, .over: String(localized: "part.undo")
        }
    }
}

/// The cover on the left; what ended, what comes next and what can be done on the right.
private struct EndingPage<Under: View, Next: View, Actions: View>: View {
    let book: BookRow
    let name: String
    @ViewBuilder let under: Under
    @ViewBuilder let next: Next
    @ViewBuilder let actions: Actions

    var body: some View {
        HStack(spacing: 110) {
            CoverSquare(book: book).frame(width: 560).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 24) {
                VStack(alignment: .leading, spacing: Spacing.s) {
                    Text(String(localized: "tv.finished_label")).font(.callout).foregroundStyle(.secondary)
                    Text(name).font(.title2.bold()).lineLimit(3).accessibilityAddTraits(.isHeader)
                }
                under
                next.padding(.top, Spacing.xl)
                HStack(spacing: 24) { actions }
                    .padding(.top, Spacing.m)
                    .focusSection()
            }
            Spacer(minLength: 0)
        }
        .frame(maxHeight: .infinity)
        .onAppear { VoiceOverAnnouncement.post(String(localized: .partFinishedA11Y(name))) }
    }
}

private struct NextUp: View {
    let follows: String
    let book: BookRow
    let name: String
    let about: [String?]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(String(localized: .homeNextInOrderIos(follows))).font(.callout).foregroundStyle(.secondary)
            HStack(spacing: 32) {
                CoverSquare(book: book, cornerRadius: Radius.m).frame(width: 200).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: Spacing.xxs) {
                    Text(name).font(.headline).lineLimit(2)
                    Text(about.compactMap(\.self).joined(separator: " · ")).font(.callout).foregroundStyle(.secondary)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// Five stars for a remote: Left and Right change them by half a star, and a click keeps them.
struct StarRating: View {
    /// 2 to 10, or nil when not rated yet.
    let yours: Int?
    let onRate: (Int) -> Void

    @FocusState private var isFocused: Bool
    @State private var shown = 0

    private static let stars = 5

    var body: some View {
        Button { if shown > 0 { onRate(shown) } } label: {
            HStack(spacing: Spacing.m) {
                ForEach(0..<Self.stars, id: \.self) { Image(systemName: Self.symbol(at: $0, halfStars: shown)) }
            }
            .font(.title3)
        }
        .focused($isFocused)
        .onMoveCommand { direction in
            switch direction {
            case .left: shown = Self.moved(shown, by: -1)
            case .right: shown = Self.moved(shown, by: 1)
            default: break
            }
        }
        .onChange(of: yours, initial: true) { shown = yours ?? 0 }
        // Going on without a click keeps nothing.
        .onChange(of: isFocused) { if !isFocused { shown = yours ?? 0 } }
        .accessibilityLabel(String(localized: "home.how_was_it"))
        .accessibilityValue(
            shown == 0
                ? String(localized: "rating.stars_unrated")
                : String(localized: .ratingStarsA11Y(ListenerRatingLimits.shared.starsLabel(halfStars: Double(shown))))
        )
        .accessibilityAdjustableAction { direction in
            shown = Self.moved(shown, by: direction == .increment ? 1 : -1)
        }
    }

    /// Between the least and the most a book can get, so that nothing shows which can't be saved.
    static func moved(_ halfStars: Int, by step: Int) -> Int {
        let limits = ListenerRatingLimits.shared
        return min(max(halfStars + step, Int(limits.MIN_HALF_STARS)), Int(limits.MAX_HALF_STARS))
    }

    static func symbol(at index: Int, halfStars: Int) -> String {
        switch halfStars - index * 2 {
        case 2...: "star.fill"
        case 1: "star.leadinghalf.filled"
        default: "star"
        }
    }
}
