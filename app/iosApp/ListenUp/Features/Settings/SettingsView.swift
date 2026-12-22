import SwiftUI
import Shared

/// Settings, holding its observers for as long as it is open, the pages under it included.
struct SettingsView: View {
    private struct Observers {
        let settings: SettingsObserver
        let search: SettingsSearchObserver
    }

    var body: some View {
        WithObserver { deps in
            Observers(
                settings: SettingsObserver(
                    viewModel: deps.createSettingsViewModel(),
                    stopPlayback: { await deps.playerCoordinator.stop() }
                ),
                search: SettingsSearchObserver(viewModel: deps.createSettingsSearchViewModel())
            )
        } content: { observers in
            SearchableSettings(observer: observers.settings, search: observers.search)
        }
    }
}

/// Settings with a search field over it.
///
/// While something is typed, the settings that match stand in for `SettingsForm`. Choosing one only goes to its row:
/// on Settings itself the search ends and the page scrolls there; on a deeper page the search waits underneath, so Back
/// returns to the same results. Nothing is switched, signed out of or started.
struct SearchableSettings: View {
    let observer: SettingsObserver
    @Bindable var search: SettingsSearchObserver

    @Environment(CurrentUserObserver.self) private var currentUser
    @Environment(\.openSettingPage) private var openSettingPage
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    /// The log files Share logs offers; re-read on every appearance, since logging never stops.
    @State private var logFiles: [URL] = []
    @State private var isSearchPresented = false
    /// The last result chosen that is on Settings itself.
    @State private var arrival: SettingArrival?
    @State private var announcing: Task<Void, Never>?

    var body: some View {
        Group {
            if let results = search.results {
                SettingsSearchResults(phase: results, onChoose: choose)
            } else {
                SettingsForm(observer: observer, rows: rows)
                    .landsOnSetting(arrival)
            }
        }
        // A grouped `Form` does not cap its own width on iOS 26, so a wide iPad pane stretched every
        // row; the readable column widens the scroll margins instead of framing the Form, which
        // clipped its background into a floating column. Matches Admin's 720.
        .readableListWidth(720)
        .navigationTitle(String(localized: "common.settings"))
        .navigationBarTitleDisplayMode(.large)
        .searchable(
            text: $search.query,
            isPresented: $isSearchPresented,
            placement: searchPlacement,
            prompt: String(localized: "settings_search.placeholder")
        )
        // Settings' own words aren't always the keyboard's: "wifi" should stay as typed.
        .autocorrectionDisabled()
        .onAppear { logFiles = LogFiles.shareable() }
        .onChange(of: indexState, initial: true) { _, state in search.setItems(SettingsIndex.items(state)) }
        .onChange(of: search.results?.announcement) { _, announcement in announce(announcement) }
    }

    private var rows: SettingsRows {
        SettingsRows(
            isAdmin: currentUser.user?.isAdmin == true,
            canCurateLibrary: observer.canCurateLibrary,
            hardcover: observer.hardcoverRow,
            logFiles: logFiles
        )
    }

    private var indexState: SettingsIndexState {
        SettingsIndexState(isBedtimeOn: observer.bedtime.enabled, hasLogFiles: !logFiles.isEmpty)
    }

    /// Under the title where the tab bar is, since search for books already lives down there, and always showing, or it
    /// would open hidden above the page until pulled down; in the toolbar beside the
    /// title where the sidebar is, as the system does for a search field on iPad (HIG, Search fields).
    private var searchPlacement: SearchFieldPlacement {
        let isWide = MainShellModel.usesSidebar(
            horizontalSizeClass: horizontalSizeClass, verticalSizeClass: verticalSizeClass
        )
        return isWide ? .toolbar : .navigationBarDrawer(displayMode: .always)
    }

    private func choose(_ row: SettingResultRow) {
        let arrival = SettingArrival(row.id)
        guard row.page == .settings else {
            openSettingPage(row.page, arrival)
            return
        }
        self.arrival = arrival
        search.query = ""
        isSearchPresented = false
    }

    /// Says how many settings match once typing pauses, so the count doesn't talk over the keys.
    private func announce(_ announcement: String?) {
        announcing?.cancel()
        guard let announcement else { return }
        announcing = Task {
            try? await Task.sleep(for: .milliseconds(700))
            if !Task.isCancelled { VoiceOverAnnouncement.post(announcement) }
        }
    }
}

extension EnvironmentValues {
    /// Push the page a search result is on, to land on its row. Provided by `MainTabView`.
    @Entry var openSettingPage: (SettingPage, SettingArrival) -> Void = { _, _ in }
}

// MARK: - Preview

#Preview {
    NavigationStack {
        SettingsView()
            .environment(CurrentUserObserver())
    }
}
