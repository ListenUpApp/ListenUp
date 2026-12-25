import SwiftUI
@preconcurrency import Shared

/// The Sleep timer section's bedtime rows: the Bedtime switch and, while it is on, Starts, Ends and Sleep after —
/// plain rows under the switch, since they are its details rather than settings of their own.
///
/// The times are the system's compact time pickers in the row (HIG, Pickers), so they follow the reader's 12- or
/// 24-hour clock. A pick that would end bedtime at the minute it starts is not saved; the Ends row says why, in place,
/// until a valid pick. Sleep after is a menu of the sleep sheet's lengths; Custom opens the sheet's stepper.
///
/// On a server that can't keep Bedtime every row shows what is saved, grayed, and says why.
struct BedtimeSettingRows: View {
    let observer: SettingsObserver

    @State private var sameAsStart = false
    @State private var choosingCustom = false
    @State private var customMinutes = 0

    var body: some View {
        optionRow(
            String(localized: "settings.bedtime"), .toggle(isOn: observer.bedtime.enabled),
            tile: .settings(systemImage: "moon.fill", tint: .purple)
        ) {
            bedtimeSwitch
        }
        .settingRow(.bedtime)

        if observer.bedtime.enabled {
            timeRow(.bedtimeStarts, String(localized: "settings.bedtime_starts"), at: observer.bedtime.startMinute) {
                startPicker
            }
            timeRow(.bedtimeEnds, String(localized: "settings.bedtime_ends"), at: observer.bedtime.endMinute) {
                endPicker
            }
            optionRow(
                String(localized: "settings.bedtime_sleep_after"), .menu(observer.bedtime.length.title)
            ) {
                sleepAfterPicker
            }
            .settingRow(.bedtimeSleepAfter)
        }
    }

    // MARK: - Rows

    /// One of the rows. All of them need the same of the server, so one it can't keep explains Bedtime as a whole.
    private func optionRow(
        _ title: String, _ control: UnavailableRow.Control, tile: UnavailableRow.Tile? = nil,
        @ViewBuilder working: @escaping () -> some View
    ) -> some View {
        ExplainedOption(
            .label(String(localized: "settings.bedtime")), observer.bedtimeAvailability
        ) { explain in
            if let explain {
                UnavailableRow(
                    title: title, control: control, tile: tile,
                    availability: observer.bedtimeAvailability, explain: explain
                )
            } else {
                working()
            }
        }
    }

    /// A row with a time picker, which names itself to VoiceOver by its label alone: `picker` marks its own.
    private func timeRow(
        _ setting: SettingId, _ title: String, at minute: Int, @ViewBuilder picker: @escaping () -> some View
    ) -> some View {
        ExplainedOption(
            .label(String(localized: "settings.bedtime")), observer.bedtimeAvailability
        ) { explain in
            if let explain {
                UnavailableRow(
                    title: title,
                    control: .date(MinuteOfDay.date(minute).formatted(date: .omitted, time: .shortened)),
                    availability: observer.bedtimeAvailability, explain: explain
                )
                .settingFocus(setting)
            } else {
                picker()
            }
        }
        .settingHighlight(setting)
        .settingAnchor(setting)
    }

    private var bedtimeSwitch: some View {
        let isOn = observer.bedtime.enabled
        return Toggle(isOn: Binding(get: { observer.bedtime.enabled }, set: { observer.setBedtimeEnabled($0) })) {
            SettingsLabel(
                title: String(localized: "settings.bedtime"),
                subtitle: isOn
                    ? String(localized: "settings.bedtime_on_hint")
                    : String(localized: "settings.bedtime_off_hint"),
                systemImage: "moon.fill",
                tint: .purple
            )
        }
        .haptic(isOn ? .toggleOn : .toggleOff, trigger: isOn)
    }

    private var startPicker: some View {
        DatePicker(selection: startBinding, displayedComponents: .hourAndMinute) {
            Text(String(localized: "settings.bedtime_starts")).settingFocus(.bedtimeStarts)
        }
    }

    private var endPicker: some View {
        DatePicker(selection: endBinding, displayedComponents: .hourAndMinute) {
            VStack(alignment: .leading, spacing: 1) {
                Text(String(localized: "settings.bedtime_ends")).settingFocus(.bedtimeEnds)
                if sameAsStart {
                    Text(String(localized: "settings.bedtime_same_time"))
                        .font(.caption)
                        .foregroundStyle(Color.luDangerInk)
                } else if observer.bedtime.endsNextDay {
                    Text(String(localized: "settings.bedtime_next_day_ios"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private var sleepAfterPicker: some View {
        Picker(selection: sleepAfterBinding) {
            ForEach(SettingsFormat.sleepAfterChoices(including: observer.bedtime.length), id: \.self) { length in
                Text(length.title).tag(SleepAfterChoice.length(length))
            }
            Text(String(localized: "player.sheet_custom")).tag(SleepAfterChoice.custom)
        } label: {
            Text(String(localized: "settings.bedtime_sleep_after"))
        }
        .haptic(.selectionTick, trigger: observer.bedtime.length)
        .sheet(isPresented: $choosingCustom) {
            CustomSleepAfterSheet(minutes: customMinutes) { observer.setBedtimeLength(.minutes($0)) }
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
