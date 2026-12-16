import SwiftUI
@preconcurrency import Shared

/// A custom sleep length: its value, then − and + in 44pt targets, stepping the shared five-minute grid within 5...720
/// (HIG, Steppers; HIG, Accessibility for the target: the system stepper's segments are 32pt tall). VoiceOver hears
/// one adjustable stop, "Custom, 20 min", that swipes up and down a step, as it would hear the system `Stepper`.
/// The Sleep sheet's custom time and bedtime's custom Sleep after share it, so the two step alike.
struct SleepCustomStepper: View {
    @Binding var minutes: Int

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .body) private var stepSide: CGFloat = 44

    var body: some View {
        let minutesText = String(format: String(localized: "player.sheet_custom_minutes"), minutes)
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.xs))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        return layout {
            Text(minutesText)
                .font(.body.weight(.semibold))
                .monospacedDigit()
            if !dynamicTypeSize.isAccessibilitySize { Spacer(minLength: 0) }
            HStack(spacing: Spacing.s) {
                step(up: false)
                step(up: true)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "player.sheet_custom"))
        .accessibilityValue(minutesText)
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: minutes = stepped(up: true)
            case .decrement: minutes = stepped(up: false)
            @unknown default: break
            }
        }
    }

    private func stepped(up: Bool) -> Int {
        Int(SleepTimerChoices.shared.stepCustom(minutes: Int32(minutes), up: up))
    }

    private func step(up: Bool) -> some View {
        let next = stepped(up: up)
        return Button { minutes = next } label: {
            Image(systemName: up ? "plus" : "minus")
                .font(.body.weight(.semibold))
                .frame(width: max(stepSide, TapTarget.minimum), height: max(stepSide, TapTarget.minimum))
                .background(Color.luFill, in: Circle())
                .contentShape(Circle())
        }
        // Borderless, so the row's two buttons stay two targets instead of the list making the row one.
        .buttonStyle(.borderless)
        .disabled(next == minutes)
        .accessibilityLabel(
            up ? String(localized: "player.sheet_custom_more") : String(localized: "player.sheet_custom_less"))
    }
}
