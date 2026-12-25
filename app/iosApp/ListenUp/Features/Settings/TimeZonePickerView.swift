import SwiftUI
import Shared

/// The zone list behind Settings › Listening stats › Time zone: every zone, searchable by city, region or GMT
/// offset. Picking one counts listening days in it from now on and returns to the Time zone screen.
///
/// Before a search, this device's zone leads under Current location; a search lists only the matches, counted.
/// The chosen zone carries a checkmark wherever it appears, as the system's own lists mark a selection
/// (HIG, Lists and tables).
///
/// Should the server turn out not to keep a zone while the list is open, a pick says so and the list stays.
struct TimeZonePickerView: View {
    let observer: SettingsObserver

    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    /// Every zone, read once when the list appears: the catalog walks the whole tz database.
    @State private var entries: [TimeZoneEntry] = []

    var body: some View {
        ExplainedOption(
            .label(String(localized: "settings.time_zone")), observer.statsTimeZoneAvailability
        ) { explain in
            list { zone in
                if let explain {
                    explain()
                } else {
                    observer.setStatsTimeZone(.manual(zone.id))
                    dismiss()
                }
            }
        }
    }

    private func list(pick: @escaping (ZoneValue) -> Void) -> some View {
        let content = TimeZonePickerContent(
            entries: entries,
            query: query,
            selectedId: observer.statsTimeZone.manualId ?? observer.deviceZone?.id,
            deviceZone: observer.deviceZone)
        return List {
            if let device = content.currentLocation {
                Section(String(localized: "settings.time_zone_current_location")) {
                    row(device, selected: content.isSelected(device), pick: pick)
                }
            }
            if let header = content.header {
                Section(header) {
                    ForEach(content.rows) { zone in
                        row(zone, selected: content.isSelected(zone), pick: pick)
                    }
                }
            }
        }
        .overlay {
            if let message = content.noMatchMessage {
                ContentUnavailableView(message, systemImage: "magnifyingglass")
            }
        }
        .searchable(
            text: $query,
            placement: .navigationBarDrawer(displayMode: .always),
            prompt: String(localized: "settings.time_zone_search_ios"))
        .navigationTitle(String(localized: "settings.time_zone"))
        .navigationBarTitleDisplayMode(.inline)
        .readableListWidth(720)
        .onAppear {
            if entries.isEmpty { entries = TimeZoneCatalog.shared.entries() }
        }
    }

    /// One zone: its city over its region, the offset trailing, and a checkmark when it is the choice. The row is
    /// one button, so VoiceOver reads it whole and announces the selection as a trait.
    private func row(_ zone: ZoneValue, selected: Bool, pick: @escaping (ZoneValue) -> Void) -> some View {
        Button { pick(zone) } label: {
            HStack(spacing: Spacing.s) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(zone.city)
                        .foregroundStyle(.primary)
                    Text(zone.region)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if let offset = zone.offsetLabel {
                    Text(offset)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                Image(systemName: "checkmark")
                    .fontWeight(.semibold)
                    .foregroundStyle(.tint)
                    .opacity(selected ? 1 : 0)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// What the zone list shows for a query: pure, so the sections and their wording are pinned by tests.
struct TimeZonePickerContent: Equatable {
    /// This device's zone under Current location; nil while searching, or when the device's zone is unknown.
    let currentLocation: ZoneValue?
    /// The list's heading: "All time zones" before a search, the match count during one, nil when nothing matches.
    let header: String?
    /// The zones listed under [header], in the catalog's order.
    let rows: [ZoneValue]
    /// What an empty search says, or nil when something matched.
    let noMatchMessage: String?
    /// The chosen zone's id, checked wherever it appears.
    let selectedId: String?

    init(entries: [TimeZoneEntry], query: String, selectedId: String?, deviceZone: ZoneValue?) {
        let typed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let matches = TimeZoneCatalog.shared.search(entries: entries, query: typed).map(ZoneValue.init)
        let searching = !typed.isEmpty
        self.selectedId = selectedId
        self.rows = matches
        self.currentLocation = searching ? nil : deviceZone
        if searching && matches.isEmpty {
            header = nil
            noMatchMessage = String(format: String(localized: "settings.time_zone_no_match"), typed)
        } else {
            noMatchMessage = nil
            header = switch (searching, matches.count) {
            case (false, _): String(localized: "settings.time_zone_all")
            case (true, 1): String(format: String(localized: "settings.time_zone_matches"), 1)
            case (true, let count): String(format: String(localized: "settings.time_zone_matches_plural"), count)
            }
        }
    }

    func isSelected(_ zone: ZoneValue) -> Bool { zone.id == selectedId }
}
