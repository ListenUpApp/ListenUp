import SwiftUI
@preconcurrency import Shared

/// What the Sleep sheet does; the observer supplies each.
struct SleepSheetActions {
    var endOfChapter: () -> Void
    var minutes: (Int) -> Void
    var start: (Int) -> Void
    var extend: (Int) -> Void
    var turnOff: () -> Void
    var keepListening: () -> Void
}

/// The Sleep sheet's content.
///
/// Choosing is a list of plain buttons (HIG, Lists: an inset grouped list of actions), End of Chapter first and largest,
/// then the durations, then a custom time with − / + and Start. Running is a gold ring around the countdown, the time it
/// pauses at, the add-time capsules and Turn Off Timer, which keeps the sheet open and returns to the choices (S13).
/// A timer bedtime started carries a Bedtime tag over the ring, and its turn-off reads Not tonight, with when bedtime
/// returns under it: cancelling only stands bedtime down until tomorrow.
/// The fade is the gold card with Keep Listening.
struct SleepSheetContent: View {
    let model: SleepSheetModel
    let actions: SleepSheetActions

    @State private var customMinutes: Int
    /// Starting a timer is a choice that moves you on, so it closes the sheet, as Android and web do. Adding time
    /// and turning the timer off keep it open (S13).
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var ringSide: CGFloat = 200

    /// The custom time opens at the user's default sleep timer, or at the shared 20 with none.
    init(model: SleepSheetModel, actions: SleepSheetActions) {
        self.model = model
        self.actions = actions
        _customMinutes = State(initialValue: model.startingCustomMinutes)
    }

    var body: some View {
        switch model.mode {
        case .choosing(let endOfChapter):
            choosing(endOfChapter: endOfChapter)
        case let .running(countdown, pausesAt, meter, canExtend, chapterLine):
            ScrollView {
                running(countdown: countdown, pausesAt: pausesAt, meter: meter, canExtend: canExtend,
                        chapterLine: chapterLine)
            }
            .scrollBounceBehavior(.basedOnSize)
        case .fading:
            ScrollView {
                SleepFadeCard(onKeepListening: actions.keepListening)
                    .padding(Spacing.l)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    // MARK: - Choosing

    private func choosing(endOfChapter: String?) -> some View {
        List {
            Section {
                if let endOfChapter {
                    Button { start(actions.endOfChapter) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(String(localized: "player.sheet_end_of_chapter_ios"))
                                .font(.headline)
                            // Full-strength coral ink: the button's faded tint was 2.2:1 (HIG, Accessibility: 4.5:1).
                            Text(endOfChapter)
                                .font(.subheadline)
                                .foregroundStyle(Color.luTintInk)
                        }
                        .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                }
                ForEach(SleepTimerOption.durationMinutes, id: \.self) { minutes in
                    Button { start { actions.minutes(minutes) } } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(SleepTimerOption.formatDuration(minutes))
                            if model.isDefault(minutes) {
                                Text(String(localized: "player.sheet_your_default_ios"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                }
            }
            Section {
                SleepCustomStepper(minutes: $customMinutes)
                Button(String(localized: "player.sheet_start")) { start { actions.start(customMinutes) } }
                    .frame(minHeight: TapTarget.minimum)
            } header: {
                Text(String(localized: "player.sheet_custom"))
            } footer: {
                Text(String(localized: "player.sheet_fades_out"))
            }
        }
        .listStyle(.insetGrouped)
    }

    /// Starts a timer, then closes the sheet.
    private func start(_ action: () -> Void) {
        action()
        dismiss()
    }

    // MARK: - Running

    private func running(
        countdown: String, pausesAt: String, meter: Double, canExtend: Bool, chapterLine: String?
    ) -> some View {
        VStack(spacing: Spacing.l) {
            if model.isBedtime { BedtimeTag() }
            ZStack {
                Circle()
                    .stroke(Color.luSleepGold, lineWidth: 8)
                Circle()
                    .trim(from: 0, to: meter)
                    .stroke(Color.luSleepGoldMeter, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .animation(reduceMotion ? nil : .linear(duration: 1), value: meter)
                // A timer, read when asked; never announced as it ticks (not a live region).
                Text(countdown)
                    .font(.largeTitle.weight(.bold))
                    .monospacedDigit()
                    .padding(Spacing.m)
            }
            // The ring grows with the countdown, but never past what a phone's width can hold.
            .frame(width: min(ringSide, 280), height: min(ringSide, 280))

            VStack(spacing: Spacing.xxs) {
                Text(pausesAt)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                if let chapterLine {
                    Text(chapterLine)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            .multilineTextAlignment(.center)

            if canExtend { extendRow }

            VStack(spacing: Spacing.xs) {
                Button(role: .destructive) { actions.turnOff() } label: {
                    Text(model.isBedtime
                        ? String(localized: "player.sheet_not_tonight")
                        : String(localized: "player.sheet_turn_off_timer_ios"))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(SheetCapsuleButtonStyle(ink: .luDangerInk))
                if let returnsAt = model.bedtimeReturnsAt {
                    Text(String(localized: .playerSheetBedtimeReturns(returnsAt)))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(Spacing.l)
    }

    /// +5 / +10 / +15 as capsules, side by side, or stacked when they don't fit.
    private var extendRow: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.s) { extendButtons }
            VStack(spacing: Spacing.s) { extendButtons }
        }
    }

    private var extendButtons: some View {
        ForEach(SleepTimerOption.extensionMinutes, id: \.self) { minutes in
            Button(String(format: String(localized: "player.extend_minutes"), minutes)) { actions.extend(minutes) }
                .buttonStyle(SheetCapsuleButtonStyle(ink: .luTintInk))
        }
    }
}

/// The Bedtime tag over a timer bedtime started: a capsule in the `HeldBadge` family by shape, in the sleep timer's own
/// gold, with the moon and the word, never colour alone.
private struct BedtimeTag: View {
    var body: some View {
        HStack(spacing: Spacing.xxs) {
            Image(systemName: "moon.fill")
                .font(.caption2.weight(.semibold))
                .accessibilityHidden(true)
            Text(String(localized: "player.sheet_bedtime"))
                .lineLimit(1)
        }
        .fixedSize(horizontal: true, vertical: false)
        .font(.caption.weight(.semibold))
        .foregroundStyle(Color.luOnSleepGold)
        .padding(.horizontal, Spacing.xs)
        .padding(.vertical, Spacing.xxs)
        .background(Capsule().fill(Color.luSleepGold))
        .accessibilityElement(children: .combine)
    }
}

/// A bordered capsule whose words hold 4.5:1 on its neutral fill in light and dark: the system's bordered style draws them
/// in the tint, which on the grey fill is 3.1:1 for red and 4.0:1 for coral (HIG, Accessibility). The fill is the
/// tertiary system fill a bordered button uses, so it still reads as one (HIG, Buttons).
struct SheetCapsuleButtonStyle: ButtonStyle {
    let ink: Color

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.semibold))
            .foregroundStyle(ink)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.s)
            .frame(minHeight: TapTarget.minimum)
            .background(Color.luFill, in: Capsule())
            .contentShape(Capsule())
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// The sleep fade ("Sleep timer, fading out"): the gold card, a moon, "Fading Out…", why, and
/// one button, Keep Listening, which cancels the timer and brings the volume back. Shared by Now Playing's state card
/// and the Sleep sheet, so the two can't drift.
struct SleepFadeCard: View {
    let onKeepListening: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
                Image(systemName: "moon.zzz.fill")
                    .accessibilityHidden(true)
                Text(String(localized: "player.sheet_fading_title_ios"))
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
            }
            Text(String(localized: "player.sheet_fading_body"))
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
            Button(action: onKeepListening) {
                Text(String(localized: "player.mini_keep_listening_ios"))
                    .foregroundStyle(Color.luSleepGold)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .tint(Color.luOnSleepGold)
            .controlSize(.large)
            .buttonBorderShape(.capsule)
            .padding(.top, Spacing.xxs)
        }
        .foregroundStyle(Color.luOnSleepGold)
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.luSleepGold, in: RoundedRectangle(cornerRadius: Radius.xl, style: .continuous))
        .accessibilityElement(children: .contain)
    }
}

/// The Sleep sheet over the shared player.
struct SleepSheet: View {
    let observer: PlayerObserver

    var body: some View {
        PlayerSheetChrome(title: String(localized: "player.sheet_sleep_title_ios"), scrolls: false) {
            SleepSheetContent(
                model: .make(
                    snapshot: observer.snapshot, sleepRemainingMs: observer.sleepRemainingMs,
                    progress: observer.progress, now: .now),
                actions: SleepSheetActions(
                    endOfChapter: { observer.setSleepTimerEndOfChapter() },
                    minutes: { observer.setSleepTimer(minutes: $0) },
                    start: { observer.setSleepTimer(minutes: $0) },
                    extend: { observer.extendSleepTimer(minutes: $0) },
                    turnOff: { observer.cancelSleepTimer() },
                    keepListening: { observer.keepListening() }
                )
            )
        }
        // The choices never fit the medium detent, so the large one is always there to pull up to.
        .playerSheetDetents(alwaysLarge: true)
    }
}
