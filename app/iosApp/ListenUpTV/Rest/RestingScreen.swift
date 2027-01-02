import SwiftUI

/// Nobody has touched the remote for a while: the book that plays crosses the screen over covers of the library, or
/// covers of the open library come and go, or else only the mark. Never at one place for long, and never bright.
struct RestingScreen: View {
    @State private var stage = RestStage()

    var body: some View {
        ZStack {
            Color.black
            switch stage.shown {
            case .book:
                if let pictures = stage.pictures, let words = stage.words {
                    RestingPlayer(pictures: pictures, words: words, stage: stage)
                }
            case .dark: EmptyView()
            case .library: Library(began: stage.began)
            }
            if stage.isCurtainMoving {
                TimelineView(.animation) { time in
                    Color.black.opacity(stage.curtain.at(stage.seconds(at: time.date)))
                }
            } else {
                Color.black.opacity(stage.curtain.to)
            }
        }
        .ignoresSafeArea()
        .task(id: next) { await stage.go(to: next) }
        .task(id: isListening) { await stage.follow(isListening: isListening) }
        .onChange(of: isLastMinute, initial: true) { stage.hear(isListening: isListening, isLastMinute: isLastMinute) }
        .onChange(of: isListening) { stage.hear(isListening: isListening, isLastMinute: isLastMinute) }
        .onChange(of: words, initial: true) { _, words in stage.say(words) }
        .onAppear { ScreenRest.shared.letGoOfPictures() }
        // It would speak over the book.
        .accessibilityHidden(true)
    }

    private var player: TelevisionPlayer? { TelevisionPlayer.holdingBook }
    private var isListening: Bool { player != nil && TelevisionPlayer.isListening }
    private var isLastMinute: Bool { player.map { PlayerWords.isLastMinute($0.observer) } ?? false }

    private var next: RestStage.Showing {
        guard let player, isListening || (stage.stays && !stage.isAsleep) else {
            return stage.isAsleep && !isListening ? .dark : .library
        }
        return .book(player.observer.loadedBook)
    }

    private var words: RestWords? { player.map(RestWords.init) }
}

/// The words under the cover in front.
struct RestWords: Equatable {
    let bookId: String
    let title: String
    let author: String
    let place: Place

    /// "Chapter 12 · 6h 41m left", or what the book is about to do. In two, because a long chapter gives way to the time.
    struct Place: Hashable {
        let before: String?
        let left: String

        init(chapter: String?, left: String, isListening: Bool, isLastMinute: Bool) {
            if !isListening {
                before = String(localized: "player.mini_paused")
                self.left = left
            } else if isLastMinute {
                before = nil
                self.left = String(localized: "tv.sleep_pausing_soon")
            } else {
                before = chapter
                self.left = left
            }
        }
    }

    init(_ player: TelevisionPlayer) {
        let observer = player.observer
        bookId = observer.currentBookId ?? ""
        title = player.part.part?.name ?? observer.bookTitle
        author = observer.authorName
        place = Place(
            chapter: PlayerWords.chapter(observer),
            left: player.part.part?.timeLeft(at: observer.displayBookPositionMs) ?? PlayerWords.left(player),
            isListening: TelevisionPlayer.isListening,
            isLastMinute: PlayerWords.isLastMinute(observer)
        )
    }
}

extension PartValue {
    /// "1 hr, 39 min left", in the words of a book: on a resting screen nothing else says how long anything is.
    func timeLeft(at positionMs: Int64) -> String { DurationFormatting.timeLeft(ms: leftMs(at: positionMs)) }
}

/// What a resting screen shows, one picture at a time, and the dark between two. The next is made in that dark, so that
/// only one is ever kept.
@Observable
final class RestStage {
    enum Showing: Hashable {
        case book(BookRow)
        /// Once the sleep timer has paused the book, somebody is asleep: nothing shows until they are awake again.
        case dark
        case library
    }

    /// How long one picture takes to go dark, and the next to come out of the dark.
    private static let closesIn = 0.7
    private static let opensIn = 0.9
    /// How long a book that was paused from elsewhere stays, before the screen shows what it does when nothing plays.
    private static let pausedStays = Duration.seconds(300)

    let began = Date.now
    private(set) var shown: Showing
    private(set) var pictures: RestingPictures?
    private(set) var words: RestWords?
    private(set) var curtain = RestFade(from: 0, to: 0)
    private(set) var isCurtainMoving = false
    private(set) var light = RestLight(mood: .playing)
    private(set) var isAsleep = false
    private(set) var stays: Bool

    init() {
        let made = ScreenRest.shared.pictures
        pictures = made
        stays = made != nil
        if made != nil, let player = TelevisionPlayer.holdingBook {
            shown = .book(player.observer.loadedBook)
        } else {
            shown = .library
        }
    }

    func seconds(at date: Date) -> Double { max(date.timeIntervalSince(began), 0) }

    private var now: Double { seconds(at: .now) }

    func go(to next: Showing) async {
        if next != shown || !hasPictures(for: next) {
            await moveCurtain(to: 1, lasts: Self.closesIn)
            guard !Task.isCancelled else { return }
            let before = pictures?.behind
            pictures = nil
            words = nil
            shown = next
            if case .book(let book) = next {
                let painted = await RestingPainter.paint(book, before: before)
                guard !Task.isCancelled else { return }
                pictures = painted
                words = TelevisionPlayer.holdingBook.map(RestWords.init)
            }
        }
        if next == .dark {
            // It has nothing to hide, and may have been stopped half way.
            isCurtainMoving = false
        } else {
            await moveCurtain(to: 0, lasts: Self.opensIn)
        }
    }

    /// Stopped by the next that moves it, which goes on from where it is.
    private func moveCurtain(to next: Double, lasts: Double) async {
        curtain = curtain.turned(to: next, at: now, lasts: lasts)
        isCurtainMoving = true
        try? await Task.sleep(for: .seconds(lasts))
        if !Task.isCancelled { isCurtainMoving = false }
    }

    private func hasPictures(for next: Showing) -> Bool {
        guard case .book(let book) = next else { return true }
        return pictures?.bookId == book.id
    }

    func follow(isListening: Bool) async {
        if !isListening { try? await Task.sleep(for: Self.pausedStays) }
        if !Task.isCancelled { stays = isListening }
    }

    func hear(isListening: Bool, isLastMinute: Bool) {
        if isListening { isAsleep = isLastMinute }
        let mood: RestMood = !isListening ? .paused : isLastMinute ? .lastMinute : .playing
        // Whoever fell asleep sees it stay dark as the book pauses.
        if isListening || !isAsleep { light = light.turned(to: mood, at: now) }
    }

    /// The book on the stage goes with its own words, not with those of the one that comes after it.
    func say(_ next: RestWords?) {
        guard let next, next.bookId == pictures?.bookId else { return }
        words = next
    }
}

/// What shows while nothing plays.
private struct Library: View {
    let began: Date

    var body: some View {
        if ScreenRest.shared.covers.isEmpty {
            WanderingMark(began: began)
        } else {
            PassingCovers(covers: ScreenRest.shared.covers, began: began)
        }
    }
}

/// The mark, crossing the whole screen, or, for those who want things to hold still, fading from place to place.
private struct WanderingMark: View {
    let began: Date

    @Environment(\.accessibilityReduceMotion) private var reducesMotion
    private static let size = CGSize(width: 160, height: 150)

    var body: some View {
        ZStack(alignment: .topLeading) {
            if reducesMotion {
                FromPlaceToPlace { turn, _ in
                    mark.offset(RestMotion.frontStill(turn: turn, size: Self.size))
                }
            } else {
                TimelineView(.animation) { time in
                    mark.offset(RestMotion.front(at: time.date.timeIntervalSince(began), size: Self.size))
                }
            }
        }
        .frame(width: RestMotion.screen.width, height: RestMotion.screen.height, alignment: .topLeading)
        .environment(\.layoutDirection, .leftToRight)
    }

    private var mark: some View {
        DimMark(began: began).frame(width: Self.size.width, height: Self.size.height)
    }
}

extension View {
    func offset(_ place: CGPoint) -> some View { offset(x: place.x, y: place.y) }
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
                TimelineView(.animation) { time in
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
