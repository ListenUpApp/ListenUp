import SwiftUI
@preconcurrency import Shared

/// The Sleep timer section's bedtime rows: the Bedtime switch and, while it is on, Starts, Ends and Sleep after —
/// plain rows under the switch, since they are its details rather than settings of their own.
///
/// The times are the system's compact time pickers in the row (HIG, Pickers), so they follow the reader's 12- or
/// 24-hour clock. A pick that would end bedtime at the minute it starts is not saved; the Ends row says why, in place,
/// until a valid pick. Sleep after is a menu of the sleep sheet's lengths; Custom opens the sheet's stepper.
struct BedtimeSettingRows: View {
    let observer: SettingsObserver

    @State private var sameAsStart = false
    @State private var choosingCustom = false
    @State private var customMinutes = 0

    var body: some View {
        let bedtime = observer.bedtime
        Toggle(isOn: Binding(get: { observer.bedtime.enabled }, set: { observer.setBedtimeEnabled($0) })) {
            SettingsLabel(
                title: String(localized: "settings.bedtime"),
                subtitle: bedtime.enabled
                    ? String(localized: "settings.bedtime_on_hint")
                    : String(localized: "settings.bedtime_off_hint"),
                systemImage: "moon.fill",
                tint: .purple
            )
        }
        .haptic(bedtime.enabled ? .toggleOn : .toggleOff, trigger: bedtime.enabled)
        .settingRow(.bedtime)

        if bedtime.enabled {
            DatePicker(selection: startBinding, displayedComponents: .hourAndMinute) {
                Text(String(localized: "settings.bedtime_starts")).settingFocus(.bedtimeStarts)
            }
            .settingHighlight(.bedtimeStarts)
            .settingAnchor(.bedtimeStarts)

            DatePicker(selection: endBinding, displayedComponents: .hourAndMinute) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(String(localized: "settings.bedtime_ends")).settingFocus(.bedtimeEnds)
                    if sameAsStart {
                        Text(String(localized: "settings.bedtime_same_time"))
                            .font(.caption)
                            .foregroundStyle(Color.luDangerInk)
                    } else if bedtime.endsNextDay {
                        Text(String(localized: "settings.bedtime_next_day_ios"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .settingHighlight(.bedtimeEnds)
            .settingAnchor(.bedtimeEnds)

            Picker(selection: sleepAfterBinding) {
                ForEach(SettingsFormat.sleepAfterChoices(including: bedtime.length), id: \.self) { length in
                    Text(length.title).tag(SleepAfterChoice.length(length))
                }
                Text(String(localized: "player.sheet_custom")).tag(SleepAfterChoice.custom)
            } label: {
                Text(String(localized: "settings.bedtime_sleep_after"))
            }
            .haptic(.selectionTick, trigger: bedtime.length)
            .sheet(isPresented: $choosingCustom) {
                CustomSleepAfterSheet(minutes: customMinutes) { observer.setBedtimeLength(.minutes($0)) }
            }
            .settingRow(.bedtimeSleepAfter)
        }
    }

    // MARK: - Bindings

    private var startBinding: Binding<Date> {
        Binding(
            get: { MinuteOfDay.date(observer.bedtime.startMinute) },
            set: { pickWindow(startMinute: MinuteOfDay.minute(of: $0), endMinute: observer.bedtime.endMinute) }
        )
    }

    private var endBinding: Binding<Date> {
        Binding(
            get: { MinuteOfDay.date(observer.bedtime.endMinute) },
            set: { pickWindow(startMinute: observer.bedtime.startMinute, endMinute: MinuteOfDay.minute(of: $0)) }
        )
    }

    private func pickWindow(startMinute: Int, endMinute: Int) {
        sameAsStart = !observer.setBedtimeWindow(startMinute: startMinute, endMinute: endMinute)
    }

    private var sleepAfterBinding: Binding<SleepAfterChoice> {
        Binding(
            get: { .length(observer.bedtime.length) },
            set: { choice in
                switch choice {
                case .length(let length): observer.setBedtimeLength(length)
                case .custom: chooseCustom()
                }
            }
        )
    }

    /// Custom opens at the saved length when it is a duration, otherwise where the sleep sheet's custom time starts.
    private func chooseCustom() {
        if case .minutes(let saved) = observer.bedtime.length {
            customMinutes = saved
        } else {
            customMinutes = Int(SleepTimerChoices.shared.startingCustomMinutes(
                defaultMinutes: observer.defaultSleepTimerMin.map { Int32($0) }))
        }
        choosingCustom = true
    }
}

/// One entry of the Sleep after menu: a length to save, or Custom, which opens the stepper.
private enum SleepAfterChoice: Hashable {
    case length(BedtimeLength)
    case custom
}

/// The sleep sheet's custom stepper in its own small sheet: Done saves the minutes, Cancel leaves the length as it was.
private struct CustomSleepAfterSheet: View {
    let onSave: (Int) -> Void

    @State private var minutes: Int
    @Environment(\.dismiss) private var dismiss

    init(minutes: Int, onSave: @escaping (Int) -> Void) {
        self.onSave = onSave
        _minutes = State(initialValue: minutes)
    }

    var body: some View {
        NavigationStack {
            Form {
                SleepCustomStepper(minutes: $minutes)
            }
            .navigationTitle(String(localized: "settings.bedtime_sleep_after"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "common.cancel")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "common.done")) {
                        onSave(minutes)
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }
}
