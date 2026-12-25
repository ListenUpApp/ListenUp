import SwiftUI

/// "Hold new books for review", or the row grayed with the reason on a server that can't hold them.
struct HoldNewBooksRow: View {
    @Binding var isOn: Bool
    let availability: OptionAvailability

    private var title: String { String(localized: "admin.inbox_setting_title") }

    var body: some View {
        ExplainedOption(.label(title), availability) { explain in
            if let explain {
                UnavailableRow(
                    title: title, control: .toggle(isOn: isOn), tile: .icon(systemImage: "tray.and.arrow.down"),
                    availability: availability, explain: explain
                )
            } else {
                ToggleRow(
                    systemImage: "tray.and.arrow.down",
                    title: title,
                    subtitle: String(localized: "admin.inbox_setting_subtitle"),
                    isOn: $isOn
                )
            }
        }
    }
}

/// The store match searches start in, or the row grayed with the reason on a server that can't keep one.
struct StoreRegionRow: View {
    @Binding var region: String
    let availability: OptionAvailability

    private var title: String { String(localized: "admin.store_region_title") }

    private var regionName: String {
        MetadataRegionOption.all.first { $0.region == region }?.displayName ?? region.uppercased()
    }

    var body: some View {
        ExplainedOption(.label(title), availability) { explain in
            if let explain {
                UnavailableRow(
                    title: title, control: .menu(regionName), availability: availability, explain: explain
                )
            } else {
                Picker(title, selection: $region) {
                    ForEach(MetadataRegionOption.all) { option in
                        Text(option.displayName).tag(option.region)
                    }
                }
                .pickerStyle(.menu)
            }
        }
    }
}
