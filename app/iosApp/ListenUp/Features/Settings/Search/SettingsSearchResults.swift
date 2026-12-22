import SwiftUI

/// What Search in Settings found, in place of Settings while something is typed: Settings' own headings over rows that
/// look like the ones they lead to, or the system's empty search (HIG, Searching).
struct SettingsSearchResults: View {
    let phase: SettingsSearchPhase
    let onChoose: (SettingResultRow) -> Void

    var body: some View {
        switch phase {
        case .idle:
            EmptyView()
        case .waiting:
            inPlaceOfResults(ContentUnavailableView(
                String(localized: "settings_search.waiting_title"),
                systemImage: "hourglass",
                description: Text(String(localized: "settings_search.waiting_body"))
            ))
        case .noMatches(let query):
            inPlaceOfResults(ContentUnavailableView.search(text: query))
        case .results(let groups):
            List {
                ForEach(groups) { group in
                    Section(group.section) {
                        ForEach(group.rows) { row in
                            Button { onChoose(row) } label: { SettingResultLabel(row: row) }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
        }
    }

    private func inPlaceOfResults(_ message: some View) -> some View {
        message
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.luSurface)
    }
}

/// A result: the row's tile and words, where it is when that isn't Settings itself, and why it matched when its own
/// words don't show it.
private struct SettingResultLabel: View {
    let row: SettingResultRow

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        // The tile steps aside at the accessibility sizes, as `ToggleRow`'s does.
        if ToggleRow.showsIconTile(at: dynamicTypeSize) {
            Label {
                words
            } icon: {
                SettingsIconTile(systemImage: row.look.systemImage, tint: row.look.tint)
            }
        } else {
            words
        }
    }

    // Named colours, not the hierarchical styles, which inside a button would come out as shades of the tint.
    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(row.title)
                .foregroundStyle(Color.primary)
            Group {
                if let detail = row.detail {
                    Text(detail)
                }
                if !row.path.isEmpty {
                    Text(row.path.joined(separator: " › "))
                        .fontWeight(.medium)
                        .accessibilityLabel(row.path.joined(separator: ", "))
                }
                if let keyword = row.matchedKeyword {
                    Text(String(format: String(localized: "settings_search.matched_keyword"), keyword))
                }
            }
            .font(.caption)
            .foregroundStyle(Color.secondary)
        }
        .multilineTextAlignment(.leading)
    }
}
