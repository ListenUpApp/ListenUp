import SwiftUI
import Shared

/// Per-type notification delivery toggles, reached from Settings › Account. Follows
/// `DevicesView`'s shape: observer built in `.onAppear`, phase-switched body, a grouped `Form`.
/// Each known type is a section of two switches (In-app, Push); the Push switch is disabled when
/// the registry declares the type push-ineligible. Toggles apply optimistically; the shared
/// ViewModel reverts them if the server refuses.
struct NotificationPrefsView: View {
    /// The search result that opened the page.
    var arrival: SettingArrival?

    var body: some View {
        WithObserver {
            NotificationPrefsObserver(viewModel: $0.createNotificationPrefsViewModel())
        } content: { observer in
            content(observer: observer)
                .landsOnSetting(arrival, content: observer.phase.settingContent)
                .background(Color.luSurface)
                .navigationTitle(String(localized: "notifications.settings_row_title"))
                .navigationBarTitleDisplayMode(.large)
        }
    }

    // MARK: - Phase routing

    @ViewBuilder
    private func content(observer: NotificationPrefsObserver) -> some View {
        switch observer.phase {
        case .loading:
            LoadingStateView()
        case .error(let message):
            ContentUnavailableView {
                Label(String(localized: "common.something_went_wrong"), systemImage: "exclamationmark.triangle")
            } description: {
                Text(message)
            } actions: {
                Button(String(localized: "common.retry")) { observer.refresh() }
            }
        case .ready(let rows):
            // A system grouped form: the section header names the type, and each switch is a real
            // list row with the system's insets, separators and Dynamic Type metrics. HIG, Lists and
            // tables: "the grouped style uses headers, footers, and additional space to separate
            // groups of data".
            form(rows, observer: observer)
        }
    }

    func form(_ rows: [NotificationPrefRowModel], observer: NotificationPrefsObserver) -> some View {
        Form {
            ForEach(rows) { row in
                Section {
                    channelToggles(row, observer: observer)
                } header: {
                    // Two switches make one setting, so a landing reads its name before either of them.
                    if let setting = row.setting {
                        Text(row.displayName).settingFocus(setting)
                    } else {
                        Text(row.displayName)
                    }
                }
            }
        }
        .readableListWidth()
    }

    // MARK: - Per-type section

    @ViewBuilder
    private func channelToggles(_ row: NotificationPrefRowModel, observer: NotificationPrefsObserver) -> some View {
        let inApp = ToggleRow(
            systemImage: "app.badge",
            title: String(localized: "notifications.settings_in_app"),
            isOn: inAppBinding(row, observer: observer)
        )
        .haptic(row.inApp ? .toggleOn : .toggleOff, trigger: row.inApp)
        let push = ToggleRow(
            systemImage: "iphone.radiowaves.left.and.right",
            title: String(localized: "notifications.settings_push"),
            isOn: pushBinding(row, observer: observer)
        )
        .haptic(row.push ? .toggleOn : .toggleOff, trigger: row.push)
        // A disabled system switch dims itself, so ineligibility needs nothing drawn on top.
        .disabled(!row.pushEligible)
        if let setting = row.setting {
            inApp.settingHighlight(setting).settingAnchor(setting)
            push.settingHighlight(setting)
        } else {
            inApp
            push
        }
    }

    // MARK: - Bindings (read the row's flat state, write through the observer's forwarders)

    private func inAppBinding(_ row: NotificationPrefRowModel, observer: NotificationPrefsObserver) -> Binding<Bool> {
        Binding(get: { row.inApp }, set: { observer.setInApp(type: row.type, isOn: $0) })
    }

    private func pushBinding(_ row: NotificationPrefRowModel, observer: NotificationPrefsObserver) -> Binding<Bool> {
        Binding(get: { row.push }, set: { observer.setPush(type: row.type, isOn: $0) })
    }
}

// MARK: - Preview

#Preview {
    NavigationStack {
        NotificationPrefsView()
    }
}
