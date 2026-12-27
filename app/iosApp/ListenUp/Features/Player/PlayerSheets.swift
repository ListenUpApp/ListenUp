import SwiftUI
@preconcurrency import Shared

// MARK: - Boost Picker Sheet

/// Volume Boost: the coral readout, the five levels as a
/// segmented control, the note, and Reset. HIG, Segmented controls: one choice among a few closely related ones. It
/// stays open after a pick, so the reader can hear each level and settle (PB5); the close button or a swipe ends it.
struct BoostPickerSheet: View {
    let currentBoostDb: Float
    /// The global default, or `nil` while it is still unknown — see `resetRow`.
    let defaultBoostDb: Float?
    /// False when this book would only start without the boost; the note then says so.
    var isAvailable = true
    let onBoostSelected: (Float) -> Void
    let onUseDefault: () -> Void

    static let steps: [Float] = PlaybackPresets.shared.BOOST_DB
    @ScaledMetric(relativeTo: .largeTitle) private var boostReadoutSize: CGFloat = 56

    var body: some View {
        PlayerSheetChrome(title: String(localized: "player.sheet_boost_title_ios")) {
            VStack(spacing: Spacing.l) {
                Text(Self.formatBoost(currentBoostDb))
                    .font(.system(size: boostReadoutSize, weight: .bold)) // scaled via @ScaledMetric
                    .monospacedDigit()
                    .foregroundStyle(Color.luTintInk)
                    // The selected segment says the same; the readout would say it twice.
                    .accessibilityHidden(true)

                Picker(String(localized: "player.sheet_boost_level"), selection: selection) {
                    ForEach(Self.steps, id: \.self) { step in
                        Text(Self.segmentLabel(step)).tag(step)
                    }
                }
                .pickerStyle(.segmented)
                // HIG, Accessibility: 44pt targets; the regular segmented control is 32pt tall.
                .controlSize(.extraLarge)

                Text(note)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                resetRow
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
        }
    }

    private var note: String {
        isAvailable
            ? String(localized: "player.sheet_boost_note")
            : String(localized: "player.sheet_boost_unavailable_ios")
    }

    /// The segment holding the current boost; a level between the steps (from another client) selects the nearest.
    private var selection: Binding<Float> {
        Binding(
            get: { Self.steps.min { abs($0 - currentBoostDb) < abs($1 - currentBoostDb) } ?? 0 },
            set: { onBoostSelected($0) }
        )
    }

    /// Shown away from the default. Hidden while the default is `nil`, because a row that read "Reset to Off" on an
    /// unresolved read would silently apply 0 dB over a real +6 default.
    @ViewBuilder
    private var resetRow: some View {
        if let defaultBoostDb, abs(defaultBoostDb - currentBoostDb) >= 0.01 {
            Button(String(localized: .playerSheetResetBoostIos(Self.formatBoost(defaultBoostDb)))) {
                onUseDefault()
            }
            .buttonStyle(.borderless)
            .frame(minHeight: TapTarget.minimum)
        }
    }

    /// A segment's words: "Off", then "+3" … "+12" (the readout above carries the unit).
    static func segmentLabel(_ db: Float) -> String {
        let rounded = Int(db.rounded())
        if rounded == 0 { return String(localized: "player.boost_off") }
        return String(format: String(localized: "player.boost_pill_db"), rounded)
    }

    /// "Off" for no boost, else "+N dB" — the readout and chip label shared shape.
    static func formatBoost(_ db: Float) -> String {
        let rounded = Int(db.rounded())
        if rounded == 0 { return String(localized: "player.boost_off") }
        return String(format: String(localized: "player.boost_db"), rounded)
    }

    /// The pill variant: "0 dB" at the floor, else "+N" with no unit so the control never
    /// truncates. The floor spells the unit out because the pill carries no label of its own —
    /// "Off" never said WHAT was off — and naming it there is what makes the bare "+N" legible.
    static func formatBoostPill(_ db: Float) -> String {
        let rounded = Int(db.rounded())
        if rounded == 0 { return String(localized: "player.boost_pill_zero_db") }
        return String(format: String(localized: "player.boost_pill_db"), rounded)
    }
}

// MARK: - Chapter Row

/// One chapter line — number · title · duration, with a now-playing equalizer on the current chapter and a play glyph
/// on the rest. The current chapter sits on a coral tint (tinted on iOS) with "Now Playing · 8 min left";
/// others carry a leading-inset hairline. Shared by `ChapterListSheet` (the sheet) and the iPad's `NowPlayingChapterPanel`
/// so both surfaces render chapters identically; only the panel draws the current row's chapter bar (`chapterFraction`),
/// because the panel stays open while the chapter plays.
///
/// Text stays `.primary` or `luQuietInk` (4.5:1, unlike the system's secondary and tertiary labels) on every row: the
/// tint is decoration (the wash and the equalizer), never the colour
/// a title is read in. The current row is also `.isSelected` and says "now playing", so it is marked by more than colour.
/// VoiceOver hears one label per row: "Chapter 6, Bridge Four, now playing, 8 minutes left" (the visible
/// "8 min" in words), or "Play from chapter 7: Anything Reasonable, 33:18". At accessibility text sizes the row stacks
/// (HIG, Typography).
struct ChapterRow: View {
    /// The number the chapter is shown with; nil leaves its place empty.
    let number: Int?
    let title: String
    let durationMs: Int64
    let isCurrent: Bool
    let isPlaying: Bool
    /// Content time left in the current chapter (S10), read only by the row's time-left line and its spoken name, so a
    /// progress tick redraws those alone and never the list around them. nil on every other row.
    var remainingMs: (() -> Int64)?
    /// How far through the chapter the playhead is, read only by the row's bar so a progress tick redraws the bar alone.
    /// nil draws no bar (the sheet, every row but the current one).
    var chapterFraction: (() -> Float)?
    let tint: Color
    let onTap: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    /// The current row's tint: the coral at this opacity (tinted on iOS, never filled).
    static let currentTintOpacity = 0.10

    private var isStacked: Bool { dynamicTypeSize.isAccessibilitySize }

    /// "Now Playing · 8 min left": the current row's visible line.
    static func currentLine(remainingMs: Int64) -> String {
        String(localized: .playerSheetPlayingLeftIos(MiniPlayerAccessoryModel.shortDuration(ms: remainingMs)))
    }

    /// The row as VoiceOver reads it: `remainingMs` is the current row's time left, nil on every other row.
    /// A chapter without a number goes by its title.
    static func spokenLabel(number: Int?, title: String, durationMs: Int64, remainingMs: Int64?) -> String {
        guard let number else {
            return remainingMs.map {
                String(
                    format: String(localized: "player.sheet_chapter_current_named"), title,
                    MiniPlayerAccessoryModel.spokenDuration(ms: $0))
            } ?? String(
                format: String(localized: "player.sheet_chapter_play_from_named"), title,
                DurationFormatting.clock(ms: durationMs))
        }
        if let remainingMs {
            return String(
                format: String(localized: "player.sheet_chapter_current"), number, title,
                MiniPlayerAccessoryModel.spokenDuration(ms: remainingMs))
        }
        return String(
            format: String(localized: "player.sheet_chapter_play_from"), number, title,
            DurationFormatting.clock(ms: durationMs))
    }

    /// The time left this row reads, or nil: only the current row's.
    private var currentRemainingMs: (() -> Int64)? { isCurrent ? remainingMs : nil }

    var body: some View {
        let layout = isStacked
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
            : AnyLayout(HStackLayout(spacing: 14))
        Button(action: onTap) {
            layout {
                HStack(alignment: .firstTextBaseline, spacing: 14) {
                    Text(verbatim: number.map(String.init) ?? "")
                        .font(.body.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(isCurrent ? Color.luTintInk : Color.luQuietInk)
                        .frame(minWidth: 24)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.body)
                            .fontWeight(isCurrent ? .semibold : .regular)
                            .foregroundStyle(.primary)
                            .lineLimit(isStacked ? 3 : 1)
                        if let currentRemainingMs {
                            ChapterRowTimeLeft(remainingMs: currentRemainingMs)
                        }
                        if isCurrent {
                            if let chapterFraction {
                                ChapterRowBar(fraction: chapterFraction)
                                    .padding(.top, Spacing.xxs)
                            }
                        }
                    }
                }

                if !isStacked {
                    Spacer(minLength: 8)
                }

                HStack(spacing: 14) {
                    Text(DurationFormatting.clock(ms: durationMs))
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(Color.luQuietInk)

                    if isCurrent {
                        EqualizerGlyph(color: tint, isAnimating: isPlaying)
                    } else {
                        Image(systemName: "play.fill")
                            .font(.caption)
                            .foregroundStyle(Color.luQuietInk)
                    }
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.s)
            .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
            // Make the whole row tappable — without this the transparent gaps
            // (Spacer, the clear background of non-current rows) aren't hit-tested,
            // so only the text/glyphs register taps.
            .contentShape(Rectangle())
            .background(
                RoundedRectangle(cornerRadius: Radius.m)
                    .fill(isCurrent ? tint.opacity(Self.currentTintOpacity) : .clear)
            )
            .overlay(alignment: .bottom) {
                if !isCurrent {
                    Rectangle()
                        .fill(Color.luSeparator)
                        .frame(height: 0.5)
                        .padding(.leading, 48)
                }
            }
        }
        .buttonStyle(.plain)
        .modifier(ChapterRowSpokenLabel(
            number: number, title: title, durationMs: durationMs, remainingMs: currentRemainingMs))
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
    }
}

/// The current row's "Now Playing · 8 min left". Its own view, so the time left is read here and a progress tick
/// redraws this line alone.
struct ChapterRowTimeLeft: View {
    let remainingMs: () -> Int64

    var body: some View {
        Text(ChapterRow.currentLine(remainingMs: remainingMs()))
            .font(.footnote)
            .foregroundStyle(Color.luQuietInk)
    }
}

/// A chapter row's one VoiceOver name (`ChapterRow.spokenLabel`). A modifier, so the current row's time left is read
/// in its own body and a progress tick renames the row without rebuilding it.
struct ChapterRowSpokenLabel: ViewModifier {
    let number: Int?
    let title: String
    let durationMs: Int64
    let remainingMs: (() -> Int64)?

    func body(content: Content) -> some View {
        content.accessibilityLabel(ChapterRow.spokenLabel(
            number: number, title: title, durationMs: durationMs, remainingMs: remainingMs?()))
    }
}

/// The current row's chapter progress in the iPad panel: an 80pt capsule, its fill in the deeper
/// coral ink on a coral track, so the moving part reads at 3:1 or more against its own track on every wash (WCAG 1.4.11;
/// a pale track under a light fill would all but vanish). Decorative to VoiceOver: the row already
/// says the time left. Its own view, so the fraction is read here and a progress tick redraws only the bar.
struct ChapterRowBar: View {
    let fraction: () -> Float

    /// The fill: `CoralInk` (#A8261F light, #FF9270 dark, deeper still under Increase Contrast).
    static let fill = Color.luTintInk
    /// The track: the coral at this opacity, over the row's tint.
    static let trackOpacity = 0.22
    static let width: CGFloat = 80
    static let height: CGFloat = 4

    var body: some View {
        let progress = CGFloat(min(1, max(0, fraction())))
        Capsule()
            .fill(Color.luTint.opacity(Self.trackOpacity))
            .overlay(alignment: .leading) {
                Capsule()
                    .fill(Self.fill)
                    .frame(width: Self.width * progress)
            }
            .frame(width: Self.width, height: Self.height)
            .accessibilityHidden(true)
    }
}

// MARK: - Chapter List Sheet

/// The Chapters sheet: "75 chapters · 45 hr 30 min", then every chapter, opening centred
/// on the one you're in — after the sheet has laid out, and without animating, since the jump isn't motion the reader
/// asked for. Tapping a row plays from it and closes the sheet.
struct ChapterListSheet: View {
    let observer: PlayerObserver
    let onDismiss: () -> Void

    /// The row the list rests on, centred: the current chapter's from the first layout.
    @State private var centredRowId: String?

    init(observer: PlayerObserver, onDismiss: @escaping () -> Void) {
        self.observer = observer
        self.onDismiss = onDismiss
        _centredRowId = State(initialValue: Self.currentRowId(in: observer))
    }

    private static func currentRowId(in observer: PlayerObserver) -> String? {
        observer.chapterRows.first { $0.index == observer.chapterIndex }?.id
    }

    var body: some View {
        PlayerSheetChrome(title: String(localized: "player.chapters"), scrolls: false) {
            VStack(alignment: .leading, spacing: 0) {
                // Pinned above the list, so the book's size stays in view while the list opens mid-book.
                Text(observer.chaptersSummary)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, Spacing.l)
                    .padding(.bottom, Spacing.xs)
                chapterList
            }
        }
    }

    private var chapterList: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(observer.chapterRows) { chapter in
                        ChapterRow(
                            number: chapter.number,
                            title: chapter.title,
                            durationMs: chapter.durationMs,
                            isCurrent: chapter.index == observer.chapterIndex,
                            isPlaying: observer.isPlaying,
                            remainingMs: { observer.progress.chapterRemainingMs },
                            tint: .listenUpOrange,
                            onTap: {
                                observer.selectChapter(index: chapter.index)
                                onDismiss()
                            }
                        )
                        .id(chapter.id)
                    }
                }
                .padding(.horizontal, Spacing.xs)
                .padding(.vertical, Spacing.xs)
                .scrollTargetLayout()
            }
            // The scroll position starts on the current row, so the first layout is already centred (centring
            // before the container has laid out is what left the web's list at chapter 1).
            .scrollPosition(id: $centredRowId, anchor: .center)
            .task {
                // And once more after that layout, without animating: the jump isn't motion the reader asked for.
                await Task.yield()
                guard let current = Self.currentRowId(in: observer) else { return }
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) { proxy.scrollTo(current, anchor: .center) }
            }
        }
    }
}

// MARK: - Shared pieces

/// Three-bar now-playing equalizer. Bars pulse while playing and hold static when
/// paused, honouring Reduce Motion.
struct EqualizerGlyph: View {
    /// The bars move only while the book plays, and never under Reduce Motion (HIG, Motion).
    static func shouldPulse(isAnimating: Bool, reduceMotion: Bool) -> Bool { isAnimating && !reduceMotion }

    let color: Color
    let isAnimating: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var phase = false

    private let baseHeights: [CGFloat] = [6, 14, 9]
    private let peakHeights: [CGFloat] = [14, 7, 13]

    var body: some View {
        HStack(alignment: .center, spacing: 2.5) {
            ForEach(0..<3, id: \.self) { i in
                Capsule()
                    .fill(color)
                    .frame(width: 3, height: animate ? peakHeights[i] : baseHeights[i])
            }
        }
        .frame(width: 16, height: 16)
        .onAppear { phase = true }
        .animation(
            shouldPulse
                ? .easeInOut(duration: 0.45).repeatForever(autoreverses: true)
                : .default,
            value: animate
        )
    }

    private var shouldPulse: Bool { Self.shouldPulse(isAnimating: isAnimating, reduceMotion: reduceMotion) }
    private var animate: Bool { shouldPulse && phase }
}
