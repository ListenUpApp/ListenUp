import SwiftUI
import Shared

/// Settings › Listening stats: one row naming how the zone is chosen and which it is, under the rule it sets.
struct ListeningStatsSection: View {
    let observer: SettingsObserver

    var body: some View {
        Section {
            NavigationLink(value: TimeZoneDestination()) {
                LabeledContent {
                    if let value = observer.statsZoneRowValue {
                        Text(value)
                            .foregroundStyle(.secondary)
                    }
                } label: {
                    SettingsLabel(
                        title: String(localized: "settings.time_zone"),
                        systemImage: "globe.americas.fill",
                        tint: .cyan
                    )
                }
            }
            .settingRow(.timeZone)
        } header: {
            Text(String(localized: "settings.listening_stats"))
        } footer: {
            Text(String(localized: "settings.time_zone_group_footer"))
        }
    }
}

/// Settings › Listening stats › Time zone: the Set automatically switch and the zone listening days are counted in,
/// laid out as the system's own Date & Time screen is.
///
/// While the switch is on, the zone row shows this device's zone and can't be changed; off, it opens the zone list.
/// The footer says what the setting governs and, when the chosen zone isn't this device's, where each one is.
struct TimeZoneView: View {
    var arrival: SettingArrival?

    var body: some View {
        WithObserver { deps in
            SettingsObserver(
                viewModel: deps.createSettingsViewModel(),
                stopPlayback: { await deps.playerCoordinator.stop() }
            )
        } content: { observer in
            Form {
                Section {
                    Toggle(
                        String(localized: "settings.time_zone_auto_ios"),
                        isOn: Binding(
                            get: { observer.isStatsZoneAutomatic },
                            set: { observer.setStatsTimeZoneAutomatic($0) })
                    )
                    .haptic(
                        observer.isStatsZoneAutomatic ? .toggleOn : .toggleOff,
                        trigger: observer.isStatsZoneAutomatic)
                    .settingRow(.timeZoneAutomatic)

                    zoneRow(observer)
                } footer: {
                    VStack(alignment: .leading, spacing: Spacing.xs) {
                        Text(String(localized: "settings.time_zone_footer"))
                        if let away = observer.statsZoneAwayLine {
                            Text(away)
                        }
                    }
                }
            }
            .landsOnSetting(arrival)
            .navigationTitle(String(localized: "settings.time_zone"))
            .navigationBarTitleDisplayMode(.large)
            .readableListWidth(720)
        }
    }

    /// The zone: a link to the zone list while manual; while automatic, the device's zone, shown but dimmed.
    @ViewBuilder
    private func zoneRow(_ observer: SettingsObserver) -> some View {
        let value = LabeledContent(String(localized: "settings.time_zone")) {
            Text(observer.chosenZone?.city ?? "—")
        }
        if observer.isStatsZoneAutomatic {
            value.disabled(true)
        } else {
            NavigationLink {
                TimeZonePickerView(observer: observer)
            } label: {
                value
            }
        }
    }
}
