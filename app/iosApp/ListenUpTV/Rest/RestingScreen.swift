import Nuke
import SwiftUI

/// Mostly black: the book that plays, or else covers of the open library, or else only the mark. Never at one place for
/// long, and never bright.
struct RestingScreen: View {
    @State private var isShown = false
    @State private var began = Date.now
    /// Once the sleep timer has paused the book, somebody is asleep: nothing shows until they are awake again.
    @State private var isAsleep = false

    var body: some View {
        ZStack {
            Color.black
            if TelevisionPlayer.isListening {
                let player = TelevisionPlayer.current
                Wandering(began: began) { DimBook(player: player) }
                    .onChange(of: PlayerWords.isLastMinute(player.observer), initial: true) { _, isLast in
                        isAsleep = isLast
                    }
            } else if isAsleep {
                EmptyView()
            } else if ScreenRest.shared.covers.isEmpty {
                Wandering(began: began) { DimMark(began: began) }
            } else {
                PassingCovers(covers: ScreenRest.shared.covers, began: began)
            }
        }
        .opacity(isShown ? 1 : 0)
        .ignoresSafeArea()
        .background(.black)
        .onAppear { withAnimation(.easeInOut(duration: 3)) { isShown = true } }
        .accessibilityHidden(true)
    }
}

/// Moves its content about the whole screen, or, for those who want things to hold still, fades it from place to place.
private struct Wandering<Content: View>: View {
    let began: Date
    @ViewBuilder let content: Content

    @Environment(\.accessibilityReduceMotion) private var reducesMotion
    @State private var size: CGSize = .zero

    var body: some View {
        GeometryReader { room in
            let across = room.size.width - size.width
            let down = room.size.height - size.height
            if reducesMotion {
                FromPlaceToPlace { _, place in
                    measured.offset(x: across * place.x, y: down * place.y)
                }
            } else {
                TimelineView(.animation(minimumInterval: 1 / 30)) { time in
                    let seconds = time.date.timeIntervalSince(began)
                    measured.offset(
                        x: RestRules.drifted(seconds * RestRules.driftAcross, room: across, start: 0.13),
                        y: RestRules.drifted(seconds * RestRules.driftDown, room: down, start: 0.37)
                    )
                }
            }
        }
    }

    private var measured: some View {
        content.onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
    }
}

/// Stands still for half a minute, fades, and comes back somewhere else.
private struct FromPlaceToPlace<Content: View>: View {
    @ViewBuilder let content: (_ turn: Int, _ place: CGPoint) -> Content

    @State private var turn = 0
    @State private var isShown = false

    var body: some View {
        content(turn, RestRules.place(turn))
            .opacity(isShown ? 1 : 0)
            .task {
                while !Task.isCancelled {
                    withAnimation(.easeInOut(duration: 3)) { isShown = true }
                    try? await Task.sleep(for: .seconds(27))
                    withAnimation(.easeInOut(duration: 3)) { isShown = false }
                    try? await Task.sleep(for: .seconds(3))
                    turn += 1
                }
            }
    }
}

private struct DimBook: View {
    let player: TelevisionPlayer

    var body: some View {
        let observer = player.observer
        let isLast = PlayerWords.isLastMinute(observer)
        VStack(alignment: .leading, spacing: Spacing.xs) {
            DimCover(book: observer.loadedBook, size: 260)
            Text(player.part.part?.name ?? observer.bookTitle)
                .font(.headline)
                .lineLimit(2)
                .foregroundStyle(Color(white: 0.5))
                .padding(.top, Spacing.m)
            Text(isLast ? String(localized: "tv.sleep_pausing_soon") : PlayerWords.left(player))
                .font(.callout)
                .foregroundStyle(Color(white: 0.44))
        }
        .frame(width: 420, alignment: .leading)
        .opacity(isLast ? 0.5 : 1)
        .animation(.linear(duration: 50), value: isLast)
    }
}

/// A cover no brighter than any other.
private struct DimCover: View {
    let book: BookRow
    let size: CGFloat

    @State private var light: Double?

    var body: some View {
        CoverSquare(book: book)
            .frame(width: size)
            .opacity(RestRules.dimmed(light: light))
            .task(id: book.id) { light = await CoverWash.colour(of: book)?.light }
    }
}

/// The library's covers, coming and going.
private struct PassingCovers: View {
    let covers: [BookRow]
    let began: Date

    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    private static let size: CGFloat = 230
    private static let slide: CGFloat = 90
    /// Not in the order they stand on Home, where neighbours are often of one series.
    private static let step = 5

    var body: some View {
        GeometryReader { room in
            let across = room.size.width - Self.size
            let down = room.size.height - Self.size - Self.slide
            if reducesMotion {
                FromPlaceToPlace { turn, place in
                    cover(turn).offset(x: across * place.x, y: down * place.y)
                }
            } else {
                TimelineView(.animation(minimumInterval: 1 / 30)) { time in
                    ZStack(alignment: .topLeading) {
                        ForEach(RestRules.passing(at: time.date.timeIntervalSince(began))) { passing in
                            cover(passing.number)
                                .opacity(passing.alpha)
                                .offset(
                                    x: across * passing.across, y: down * passing.down + Self.slide * passing.slide
                                )
                        }
                    }
                }
            }
        }
    }

    private func cover(_ number: Int) -> some View {
        DimCover(book: covers[number * Self.step % covers.count], size: Self.size)
    }
}

/// The mark, slowly breathing.
private struct DimMark: View {
    let began: Date

    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 15, paused: reducesMotion)) { time in
            let breath = reducesMotion ? 0 : sin(time.date.timeIntervalSince(began) * 2 * .pi / 6)
            Image(.brandMark)
                .resizable()
                .scaledToFit()
                .frame(width: 160)
                .opacity(0.32 + 0.06 * breath)
        }
    }
}
