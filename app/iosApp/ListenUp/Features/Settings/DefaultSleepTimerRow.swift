import SwiftUI

/// Settings › Sleep timer › Default timer.
///
/// Every server keeps the lengths, but not every one keeps "Off". On one that can't, the menu still opens: Off is
/// grayed at its top with the reason right under it. A picker can't gray one of its choices, so there the menu is
/// spelled out. While no server has been reached the whole row waits.
struct DefaultSleepTimerRow: View {
    let observer: SettingsObserver

    private var off: OptionAvailability { observer.sleepTimerOffAvailability }
    private var title: String { String(localized: "settings.default_timer") }
    private var value: String { label(observer.defaultSleepTimerMin) }
    private var choices: [Int?] { SettingsFormat.sleepTimerChoices(including: observer.defaultSleepTimerMin) }

    var body: some View {
        ExplainedOption(.label(explainedName), off) { explain in
            if let explain, off == .serverUnknown {
                UnavailableRow(
                    title: title, control: .menu(value), tile: .settings(systemImage: "moon.zzz.fill", tint: .purple),
                    availability: off, explain: explain
                )
            } else if let explain {
                menuWithoutOff(explain)
            } else {
                Picker(selection: selection) {
                    ForEach(choices, id: \.self) { Text(label($0)).tag($0) }
                } label: {
                    settingsLabel
                }
            }
        }
        .haptic(.selectionTick, trigger: observer.defaultSleepTimerMin)
    }

    private var explainedName: String {
        off == .serverUnknown ? title : String(localized: "server_support.option_timer_off")
    }

    private func menuWithoutOff(_ explain: @escaping () -> Void) -> some View {
        Menu {
            // A toggle, for the checkmark when it is the current choice.
            Toggle(label(nil), isOn: .constant(observer.defaultSleepTimerMin == nil))
                .disabled(true)
            UnavailableReasonMenuItem(availability: off, explain: explain)
            Divider()
            Picker(title, selection: selection) {
                ForEach(choices.compactMap(\.self), id: \.self) { Text(label($0)).tag(Int?.some($0)) }
            }
            .pickerStyle(.inline)
            .labelsHidden()
        } label: {
            LabeledContent {
                MenuValueLabel(value: value)
            } label: {
                settingsLabel
            }
            .contentShape(Rectangle())
        }
        // Off stays at the top, with its reason, whichever way the menu opens.
        .menuOrder(.fixed)
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityValue(value)
    }

    private var settingsLabel: some View {
        SettingsLabel(title: title, systemImage: "moon.zzz.fill", tint: .purple)
    }

    private var selection: Binding<Int?> {
        Binding(get: { observer.defaultSleepTimerMin }, set: { observer.setDefaultSleepTimerMin($0) })
    }

    private func label(_ minutes: Int?) -> String {
        SettingsFormat.sleepTimerLabel(minutes: minutes, offLabel: String(localized: "settings.timer_off"))
    }
}
