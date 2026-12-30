import SwiftUI

/// What the chapter scrubber tells VoiceOver, split out of the view so it is testable.
enum ScrubberAccessibility {
    /// Which skip VoiceOver's swipe up/down performs.
    enum Skip: Equatable { case forward, backward }

    /// "12 minutes, 34 seconds of 45 minutes" — a spoken time, never raw milliseconds.
    static func value(elapsedMs: Int64, durationMs: Int64) -> String {
        String(localized: .playerScrubberValueA11Y(spoken(ms: elapsedMs), spoken(ms: durationMs)))
    }

    /// Swipe up skips forward and swipe down skips back, by the listener's own intervals — the
    /// adjustment seeks straight away rather than nudging a thumb that only commits on release.
    static func skip(for direction: AccessibilityAdjustmentDirection) -> Skip? {
        switch direction {
        case .increment: .forward
        case .decrement: .backward
        @unknown default: nil
        }
    }

    private static func spoken(ms: Int64) -> String {
        Duration.seconds(max(0, ms) / 1000)
            .formatted(.units(allowed: [.hours, .minutes, .seconds], width: .wide))
    }
}

/// The chapter slider over elapsed · −remaining (everything that moves is chapter-scoped). Its own
/// view so the per-frame position reads that drive the moving thumb re-evaluate only this small view, not the whole
/// player.
struct ChapterScrubberSection: View {
    let observer: PlayerObserver

    @State private var sliderPosition: Double = 0
    @State private var isDraggingSlider: Bool = false

    var body: some View {
        VStack(spacing: 8) {
            Slider(
                value: $sliderPosition,
                in: 0...max(Double(observer.chapterDurationMs), 1),
                onEditingChanged: { editing in
                    isDraggingSlider = editing
                    if !editing {
                        observer.seekTo(positionMs: observer.chapterStartMs + Int64(sliderPosition))
                    }
                }
            )
            .tint(Color.luTint)
            .accessibilityLabel(String(localized: "player.scrubber_a11y"))
            .accessibilityValue(ScrubberAccessibility.value(
                elapsedMs: observer.displayChapterPositionMs,
                durationMs: observer.chapterDurationMs
            ))
            .accessibilityAdjustableAction { direction in
                switch ScrubberAccessibility.skip(for: direction) {
                case .forward: observer.skipForward()
                case .backward: observer.skipBackward()
                case nil: break
                }
            }

            times
                .font(.caption)
                .foregroundStyle(Color.luOnWashSecondary)
                .monospacedDigit()
        }
        .onChange(of: observer.chapterPositionMs) { _, newValue in
            if !isDraggingSlider {
                sliderPosition = Double(newValue)
            }
        }
        .onAppear {
            sliderPosition = Double(observer.chapterPositionMs)
        }
    }

    /// Between the chapter's times what is left of the part that plays, or under them where it doesn't fit.
    @ViewBuilder
    private var times: some View {
        if let left = observer.partLeftMs {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Spacing.xs) {
                    elapsed
                    Spacer(minLength: 0)
                    PartTimeLeft(leftMs: left).lineLimit(1)
                    Spacer(minLength: 0)
                    remaining
                }
                VStack(spacing: Spacing.xxs) {
                    chapterTimes
                    PartTimeLeft(leftMs: left)
                }
            }
        } else {
            chapterTimes
        }
    }

    private var chapterTimes: some View {
        HStack {
            elapsed
            Spacer(minLength: Spacing.xs)
            remaining
        }
    }

    private var elapsedMs: Int64 { isDraggingSlider ? Int64(sliderPosition) : observer.chapterPositionMs }

    // Hidden: the slider's value already speaks elapsed-of-duration.
    private var elapsed: some View {
        Text(DurationFormatting.clock(ms: elapsedMs)).accessibilityHidden(true)
    }

    private var remaining: some View {
        Text("-" + DurationFormatting.clock(ms: observer.chapterDurationMs - elapsedMs)).accessibilityHidden(true)
    }
}

/// "3 hr, 50 min left in this part", and "24 seconds left in this part" at its end.
struct PartTimeLeft: View {
    let leftMs: Int64

    static func words(leftMs: Int64) -> String {
        String(localized: .partLeft(DurationFormatting.countingDown(ms: leftMs)))
    }

    var body: some View {
        Text(Self.words(leftMs: leftMs))
            .multilineTextAlignment(.center)
            .accessibilityLabel(String(localized: .partLeft(MiniPlayerAccessoryModel.spokenDuration(ms: leftMs))))
    }
}
