import SwiftUI
import Shared

/// Settings › Listening stats: one row naming how the zone is chosen and which it is, under the rule it sets.
struct ListeningStatsSection: View {
    let observer: SettingsObserver

    var body: some View {
        Section {
            TimeZoneOption(
                title: String(localized: "settings.time_zone"), control: .text(observer.statsZoneRowValue ?? "—"),
                tile: .settings(systemImage: "globe.americas.fill", tint: .cyan),
                availability: observer.statsTimeZoneAvailability
            ) {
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
            }
            .settingRow(.timeZone)
        } header: {
            Text(String(localized: "settings.listening_stats"))
        } footer: {
            Text(String(localized: "settings.time_zone_group_footer"))
        }
    }
}

/// A row of the time zone setting: `working`, or while the server can't keep a zone, the row grayed with the reason.
private struct TimeZoneOption<Working: View>: View {
    let title: String
    let control: UnavailableRow.Control
    var tile: UnavailableRow.Tile?
    let availability: OptionAvailability
    @ViewBuilder let working: () -> Working

    var body: some View {
        ExplainedOption(.label(String(localized: "settings.time_zone")), availability) { explain in
            if let explain {
                UnavailableRow(
                    title: title, control: control, tile: tile, availability: availability, explain: explain
                )
            } else {
                working()
            }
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
            TimeZoneForm(observer: observer, arrival: arrival)
        }
    }
}

/// The Time zone screen's rows.
struct TimeZoneForm: View {
    let observer: SettingsObserver
    var arrival: SettingArrival?

    /// Whether the zone list is open. It stays open should the server turn out not to keep a zone, so the link that
    /// opened it has to stay too: taking that away would close the list.
    @State private var isChoosingZone = false

    var body: some View {
        Form {
            Section {
                TimeZoneOption(
                    title: String(localized: "settings.time_zone_auto_ios"),
                    control: .toggle(isOn: observer.isStatsZoneAutomatic),
                    availability: observer.statsTimeZoneAvailability
                ) {
                    Toggle(
                        String(localized: "settings.time_zone_auto_ios"),
                        isOn: Binding(
                            get: { observer.isStatsZoneAutomatic },
                            set: { observer.setStatsTimeZoneAutomatic($0) })
                    )
                    .haptic(
                        observer.isStatsZoneAutomatic ? .toggleOn : .toggleOff,
                        trigger: observer.isStatsZoneAutomatic)
                }
                .settingRow(.timeZoneAutomatic)

                zoneRow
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

    /// The zone: a link to the zone list while manual; while automatic, the device's zone, shown but dimmed.
    private var zoneRow: some View {
        let city = observer.chosenZone?.city ?? "—"
        let value = LabeledContent(String(localized: "settings.time_zone")) { Text(city) }
        return TimeZoneOption(
            title: String(localized: "settings.time_zone"), control: .text(city),
            availability: isChoosingZone ? .available : observer.statsTimeZoneAvailability
        ) {
            if observer.isStatsZoneAutomatic, !isChoosingZone {
                value.disabled(true)
            } else {
                NavigationLink {
                    TimeZonePickerView(observer: observer)
                        .onAppear { isChoosingZone = true }
                        .onDisappear { isChoosingZone = false }
                } label: {
                    value
                }
            }
        }
    }
}
