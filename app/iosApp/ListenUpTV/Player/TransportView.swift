import SwiftUI

/// The book that plays and everything that is done to it. The controls go when nobody has touched the remote for a
/// while: what stays is what somebody may glance at.
struct TransportView: View {
    let player: TelevisionPlayer
    let wash: Color
    /// Whether a page is open over it.
    let isCovered: Bool
    let open: (PlayerView.Sheet) -> Void

    private enum Spot: Hashable { case line, speed, sleep, more, back, chapters, about, keep, extend }

    @FocusState private var focused: Spot?
    @State private var rest = ScreenRest.shared
    @State private var isAway = false
    /// While the line gives the focus to Keep Listening. SwiftUI can't move the focus off a UIKit view that stays, so
    /// the line's surface goes for that moment.
    @State private var handsOver = false
    /// When Back sent the controls away. The same press counts as a touch, which would bring them back.
    @State private var sentAway: ContinuousClock.Instant?
    /// How often everything has moved a little since the controls went.
    @State private var shift = 0
    @State private var held = HeldSkip()
    /// Where a finger has taken the place while the book is paused, and where it stood when it began to.
    @State private var marker: Int64?
    @State private var markerBegan: Int64 = 0

    @Environment(\.accessibilityVoiceOverEnabled) private var isSpoken
    @Environment(\.dynamicTypeSize) private var textSize

    private static let goesAfter: Duration = .seconds(10)
    private static let shifts: [CGSize] = [
        .zero, .init(width: 18, height: 10), .init(width: 6, height: 24), .init(width: -14, height: 16),
        .init(width: -22, height: 2), .init(width: 12, height: -8), .init(width: 24, height: 18),
        .init(width: -8, height: 22)
    ]

    private var observer: PlayerObserver { player.observer }
    private var isLastMinute: Bool { PlayerWords.isLastMinute(observer) }

    /// With VoiceOver on the controls stay, and while a menu is open, which has the focus then.
    private var mayGo: Bool {
        observer.isPlaying && !isSpoken && !isCovered && focused != nil && !rest.isResting
    }

    private struct Wait: Equatable {
        let touches: Int
        let mayGo: Bool
    }

    var body: some View {
        ZStack {
            WashView(colour: wash).ignoresSafeArea().opacity(isAway ? 0 : 1)
            cover
            VStack(alignment: .leading, spacing: 24) {
                Spacer()
                if isLastMinute { lastMinute }
                upper
                line
                lower
            }
            resting
        }
        .animation(.smooth(duration: isAway ? 1.2 : 0.3), value: isAway)
        .defaultFocus($focused, handsOver ? .keep : .line)
        .task(id: Wait(touches: rest.touches, mayGo: mayGo || isAway)) { await waitAndGo() }
        .onChange(of: observer.isPlaying) { if observer.isPlaying { marker = nil } }
        // Somebody who reaches for the remote as the sound is about to fade wants one thing.
        .task(id: isLastMinute && !isAway) {
            guard isLastMinute, !isAway else { return }
            handsOver = true
            defer { handsOver = false }
            focused = .keep
            try? await Task.sleep(for: .milliseconds(400))
        }
        .onExitCommand { goBack() }
    }

    private func waitAndGo() async {
        let isSamePress = sentAway.map { ContinuousClock.now - $0 < .milliseconds(500) } ?? false
        sentAway = nil
        if isAway, isSamePress { return await keepMoving() }
        isAway = false
        guard mayGo else { return }
        try? await Task.sleep(for: Self.goesAfter)
        guard !Task.isCancelled, mayGo else { return }
        focused = .line
        isAway = true
        await keepMoving()
    }

    private func keepMoving() async {
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(10))
            shift += 1
        }
    }

    private func goBack() {
        if marker != nil {
            marker = nil
        } else if mayGo, !isAway {
            focused = .line
            sentAway = .now
            isAway = true
        } else {
            player.isOpen = false
        }
    }

    // MARK: - What it is

    private var cover: some View {
        VStack {
            CoverSquare(book: observer.loadedBook)
                .frame(width: isAway ? 460 : textSize.isAccessibilitySize || isLastMinute ? 420 : 520)
                .opacity(isAway ? 0.45 : 1)
                .padding(.top, isAway ? 90 : 0)
            Spacer()
        }
        .offset(isAway ? Self.shifts[shift % Self.shifts.count] : .zero)
        .accessibilityHidden(true)
    }

    /// What is left on the screen while the controls are away: no line and nothing white.
    private var resting: some View {
        VStack(spacing: Spacing.xs) {
            Spacer()
            Text(player.part.part?.name ?? observer.bookTitle).font(.title3.bold()).lineLimit(2)
                .foregroundStyle(Color(white: 0.62))
            Text(PlayerWords.underName(player)).lineLimit(1)
            if observer.isWholeBook {
                Text(PlayerWords.left(player))
            } else {
                Text(String(localized: .tvLeftInChapter(
                    DurationFormatting.countingDown(ms: observer.progress.chapterRemainingMs)
                )))
            }
        }
        .foregroundStyle(Color(white: 0.54))
        .multilineTextAlignment(.center)
        .frame(maxWidth: 1100)
        .padding(.bottom, 140)
        .offset(Self.shifts[shift % Self.shifts.count])
        .opacity(isAway ? 1 : 0)
        .accessibilityHidden(true)
    }

    private var upper: some View {
        HStack(alignment: .bottom, spacing: 24) {
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                Text(player.part.part?.name ?? observer.bookTitle)
                    .font(.title3.bold())
                    .lineLimit(2)
                    .accessibilityAddTraits(.isHeader)
                Text(PlayerWords.underName(player)).font(.callout).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 60)
            SpeedMenu(player: observer).focused($focused, equals: .speed)
            SleepMenu(player: observer, isFocused: focused == .sleep).focused($focused, equals: .sleep)
            MoreMenu(player: player) { open(.shelves) }.focused($focused, equals: .more)
        }
        .focusSection()
        .opacity(isAway ? 0 : 1)
        .disabled(isAway)
    }

    // MARK: - The line

    private var placeMs: Int64 { held.targetMs ?? marker ?? observer.displayBookPositionMs }

    private var line: some View {
        VStack(spacing: Spacing.s) {
            ChapterLine(
                span: observer.chapterSpan, placeMs: placeMs, isFocused: focused == .line,
                postMs: marker == nil ? (player.part.left == nil ? observer.placeLeftMs : nil)
                    : observer.displayBookPositionMs
            )
            .opacity(isAway ? 0 : 1)
            .overlay {
                if !handsOver { surface.focused($focused, equals: .line) }
            }
            times.opacity(isAway ? 0 : 1)
        }
    }

    private var surface: some View {
        RemoteSurface(
            isScrubbing: !observer.isPlaybackActive && !isAway, spoken: spoken,
            actions: .init(
                click: click, press: press, letGo: { held.released().map(observer.seekTo) },
                swipe: { marker = HeldSkip.scrubbed(fromMs: markerBegan, by: $0, in: observer.chapterSpan) },
                swipeBegan: { markerBegan = placeMs }
            )
        )
    }

    private var times: some View {
        let span = observer.chapterSpan
        return HStack(spacing: Spacing.s) {
            if !observer.isPlaybackActive { Image(systemName: "pause.fill") }
            if observer.isBuffering { ProgressView().scaleEffect(0.6) }
            Text(DurationFormatting.clock(ms: placeMs - span.startMs))
            Spacer()
            Text("−" + DurationFormatting.clock(ms: span.endMs - placeMs))
        }
        .overlay {
            // The line of a book without chapters says it already.
            if !observer.isWholeBook, !textSize.isAccessibilitySize {
                Text(PlayerWords.left(player)).foregroundStyle(.secondary)
            }
        }
        .font(.callout.monospacedDigit())
        .accessibilityHidden(true)
    }

    private var spoken: RemoteSurface.Spoken {
        RemoteSurface.Spoken(
            label: observer.isPlaybackActive ? String(localized: "player.pause") : String(localized: "player.play"),
            value: [PlayerWords.chapter(observer), PlayerWords.left(player)].compactMap(\.self).joined(separator: ", ")
        )
    }

    /// In the sleep timer's last minute, any press with the controls away only brings them back.
    private var onlyWakes: Bool { isAway && isLastMinute }

    private func click() {
        guard !onlyWakes else { return }
        if let marker {
            self.marker = nil
            observer.seekTo(positionMs: marker)
        }
        observer.primaryAction()
    }

    private func press(_ direction: Int) {
        guard !onlyWakes else { return }
        marker = nil
        let seconds = direction < 0 ? observer.skipBackwardSec : observer.skipForwardSec
        if direction < 0 { observer.skipBackward() } else { observer.skipForward() }
        held.pressed(stepMs: Int64(direction * seconds) * 1_000, in: observer.chapterSpan) { [observer] in
            observer.bookPositionMs
        }
    }

    // MARK: - Under the line

    @ViewBuilder
    private var lower: some View {
        HStack(spacing: 24) {
            wayBack
            if !observer.isWholeBook {
                Button(String(localized: "player.chapters")) { open(.chapters) }.focused($focused, equals: .chapters)
            }
            Button(String(localized: "book.detail_about_this_book").titleStyled) { open(.about) }
                .focused($focused, equals: .about)
        }
        .focusSection()
        .defaultFocus($focused, observer.isWholeBook ? .about : .chapters, priority: .userInitiated)
        .opacity(isAway ? 0 : 1)
        .disabled(isAway)
    }

    /// Back to the part that was left for another chapter, or else to where a long skip began: never more than one.
    @ViewBuilder
    private var wayBack: some View {
        if let left = player.part.left {
            Button(left.name.count <= 40 ? String(localized: .partBackTo(left.name)) : String(localized: "part.back")) {
                focused = .line
                player.returnToPart()
            }
            .accessibilityLabel(
                left.chapterNumber.map { String(localized: .partBackToChapterA11Y(left.name, Int32($0))) }
                    ?? String(localized: .partBackToA11Y(left.name))
            )
            .focused($focused, equals: .back)
        } else if observer.placeLeftMs != nil {
            Button(String(localized: "tv.back_to_place").titleStyled) {
                focused = .line
                observer.returnToPlaceLeft()
            }
            .focused($focused, equals: .back)
        }
    }

    private var lastMinute: some View {
        HStack(spacing: 24) {
            Spacer()
            Button(String(localized: "player.mini_keep_listening_ios"), systemImage: "moon.fill") {
                focused = .line
                observer.keepListening()
            }
            .focused($focused, equals: .keep)
            if observer.snapshot.sleepTimerCanExtend {
                Button(String(localized: .tvAddMinutes(15)).titleStyled) {
                    focused = .line
                    observer.extendSleepTimer(minutes: 15)
                }
                .focused($focused, equals: .extend)
            }
        }
        .focusSection()
        .opacity(isAway ? 0 : 1)
        .disabled(isAway)
    }
}

/// How far through the chapter the book is. A thin post marks a place that was left.
private struct ChapterLine: View {
    let span: ChapterSpan
    let placeMs: Int64
    let isFocused: Bool
    let postMs: Int64?

    private var thickness: CGFloat { isFocused ? 14 : 10 }

    var body: some View {
        GeometryReader { track in
            let place = track.size.width * fraction(placeMs)
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.25)).frame(height: thickness)
                Capsule().fill(Color(.brandCoral)).frame(width: max(thickness, place), height: thickness)
                if let postMs, (span.startMs...span.endMs).contains(postMs) {
                    post(width: 4, height: 26, at: track.size.width * fraction(postMs)).opacity(0.7)
                }
                if isFocused { post(width: 8, height: 38, at: place) }
            }
            .frame(height: track.size.height)
        }
        .frame(height: 38)
        .animation(.smooth(duration: 0.2), value: isFocused)
    }

    private func post(width: CGFloat, height: CGFloat, at place: CGFloat) -> some View {
        Capsule().fill(.white).frame(width: width, height: height).offset(x: place - width / 2)
    }

    private func fraction(_ ms: Int64) -> CGFloat {
        guard span.endMs > span.startMs else { return 0 }
        return min(max(CGFloat(ms - span.startMs) / CGFloat(span.endMs - span.startMs), 0), 1)
    }
}
