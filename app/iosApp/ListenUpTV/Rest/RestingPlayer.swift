import SwiftUI

/// The book that plays: its cover and words, slowly crossing the screen, over covers of other books or over its own
/// colours. Each frame only moves, turns and fades pictures that are made already.
struct RestingPlayer: View {
    let pictures: RestingPictures
    let words: RestWords
    let stage: RestStage

    @Environment(\.accessibilityReduceMotion) private var reducesMotion
    @Environment(\.layoutDirection) private var layoutDirection
    @ScaledMetric(relativeTo: .title3) private var titleLine = 50.0
    @ScaledMetric(relativeTo: .callout) private var otherLine = 40.0

    private static let wide = 620.0
    private static let wordsBelowCover = 30.0

    /// As tall as with a title of two lines. It holds for as long as the book is there: by another height they would be
    /// elsewhere on their way at once, and jump.
    private var size: CGSize {
        CGSize(
            width: Self.wide,
            height: pictures.coverSize.height + Self.wordsBelowCover + 2 * titleLine + 2 * otherLine
                + 2 * RestingWords.betweenLines
        )
    }

    var body: some View {
        Group {
            if reducesMotion {
                TimelineView(StandingStillSchedule(began: stage.began, lightSettles: stage.light.settles)) { time in
                    drawn(at: stage.seconds(at: time.date))
                }
            } else {
                TimelineView(.animation) { time in drawn(at: stage.seconds(at: time.date)) }
            }
        }
        // Places on the screen count from the left, whichever way the words run.
        .environment(\.layoutDirection, .leftToRight)
    }

    private func drawn(at seconds: Double) -> some View {
        let behind = BehindView(behind: pictures.behind)
        let still = reducesMotion ? RestMotion.still(at: seconds) : nil
        let place = still.map { RestMotion.frontStill(turn: $0.turn, size: size) }
            ?? RestMotion.front(at: seconds, size: size)
        let shows = still?.frontShows ?? 1
        return ZStack(alignment: .topLeading) {
            behind.moved(to: still?.behind ?? seconds)
            if let still { behind.moved(to: still.over).opacity(still.overShows) }
            FrontCover(pictures: pictures)
                .environment(\.layoutDirection, layoutDirection)
                .opacity(shows)
                .offset(place)
            // Over the picture instead of fading it, which would take a second picture as large as the screen.
            Color.black.opacity(stage.light.sheet(at: seconds))
            RestingWords(words: words)
                .frame(width: Self.wide, alignment: .topLeading)
                .environment(\.layoutDirection, layoutDirection)
                .opacity(shows * stage.light.words(at: seconds))
                .offset(place)
                .offset(y: pictures.coverSize.height + Self.wordsBelowCover)
        }
        .frame(width: RestMotion.screen.width, height: RestMotion.screen.height, alignment: .topLeading)
        .clipped()
    }
}

/// The wall or the ground, larger than the screen.
private struct BehindView: View {
    let behind: RestingPictures.Behind?

    @ViewBuilder func moved(to seconds: Double) -> some View {
        switch behind {
        case .wall(let picture, _):
            // Copies beside and below each other share the one picture. A single view that repeats it could be drawn
            // into a picture of its own, as large as all of them.
            ZStack(alignment: .topLeading) {
                ForEach(0..<(RestMotion.wallsShown * RestMotion.wallsShown), id: \.self) { copy in
                    Image(decorative: picture, scale: 1)
                        .resizable()
                        .frame(width: WallPainting.shown.width, height: WallPainting.shown.height)
                        .offset(
                            x: CGFloat(copy % RestMotion.wallsShown) * RestMotion.wall.width,
                            y: CGFloat(copy / RestMotion.wallsShown) * RestMotion.wall.height
                        )
                }
            }
            .rotationEffect(.degrees(RestMotion.wallTilt), anchor: .topLeading)
            .offset(RestMotion.wall(at: seconds))
        case .ground(let picture):
            Image(decorative: picture, scale: 1)
                .resizable()
                .frame(width: RestMotion.ground.width, height: RestMotion.ground.height)
                .offset(RestMotion.ground(at: seconds))
        case nil: EmptyView()
        }
    }

    var body: some View { moved(to: 0) }
}

private struct FrontCover: View {
    let pictures: RestingPictures

    @Environment(\.layoutDirection) private var layoutDirection

    private static let wide = 620.0
    private static let shade = CGSize(width: 1500, height: 1010)
    /// Where its middle is: a little beside the cover's, and as far below its foot as makes room for the words.
    private static let shadeAcross = 290.0
    private static let shadeBelowCover = 85.0
    private static let darkest = 0.93
    /// How far down the bell curve the shade ends.
    private static let bellEnds = 2.97

    /// From the middle out, as a bell curve that ends at nothing: there is no edge to see.
    private static let stops = (0...10).map { step -> Gradient.Stop in
        let share = Double(step) / 10
        let end = CoverGround.bell(bellEnds)
        let dark = (CoverGround.bell(share * bellEnds) - end) / (1 - end)
        return Gradient.Stop(color: .black.opacity(darkest * dark), location: share)
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            if let cover = pictures.cover {
                Image(decorative: cover, scale: 1)
                    .resizable()
                    .frame(width: pictures.coverSize.width, height: pictures.coverSize.height)
            }
        }
        .frame(width: Self.wide, height: pictures.coverSize.height, alignment: .topLeading)
        .background {
            if case .wall? = pictures.behind {
                let middle = layoutDirection == .rightToLeft ? Self.wide - Self.shadeAcross : Self.shadeAcross
                EllipticalGradient(
                    stops: Self.stops, center: .center, startRadiusFraction: 0, endRadiusFraction: 0.5
                )
                .frame(width: Self.shade.width, height: Self.shade.height)
                .offset(x: middle - Self.wide / 2, y: pictures.coverSize.height / 2 + Self.shadeBelowCover)
            }
        }
    }
}

/// Drawn as a picture of its own, so that the letters move by parts of a dot with the cover.
private struct RestingWords: View {
    static let betweenLines = 6.0
    /// Around the words, so that the picture doesn't cut their shadow.
    private static let shadowRoom = 28.0

    let words: RestWords

    @ScaledMetric(relativeTo: .title3) private var titleSize = 42.0
    @ScaledMetric(relativeTo: .callout) private var otherSize = 32.0

    var body: some View {
        VStack(alignment: .leading, spacing: Self.betweenLines) {
            Text(words.title)
                .font(.system(size: titleSize, weight: .semibold)) // scaled via @ScaledMetric
                .lineLimit(2)
                .foregroundStyle(.white.opacity(0.66))
            if !words.author.isEmpty { other(words.author) }
            // While one fades into the next both are here, in the same place.
            ZStack(alignment: .topLeading) {
                line(words.place).id(words.place).transition(.opacity)
            }
        }
        .contentTransition(.opacity)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .shadow(color: .black, radius: 8)
        .padding(Self.shadowRoom)
        .drawingGroup()
        .padding(-Self.shadowRoom)
        .animation(.easeInOut(duration: 1), value: words)
    }

    /// On one line. Where there is too little room for it, what comes before the time gives way.
    private func line(_ place: RestWords.Place) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 0) {
            if let before = place.before {
                other(before)
                // Room instead of spaces: right to left, both of them end up on one side of it.
                other("·").padding(.horizontal, otherSize / 4).layoutPriority(1)
            }
            other(place.left).layoutPriority(1)
        }
    }

    private func other(_ line: String) -> some View {
        Text(line)
            .font(.system(size: otherSize)) // scaled via @ScaledMetric
            .lineLimit(1)
            .foregroundStyle(.white.opacity(0.52))
    }
}
