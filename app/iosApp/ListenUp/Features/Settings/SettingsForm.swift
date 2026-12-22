import SwiftUI
import Shared

/// Which of Settings' rows this listener and this device have, beyond the ones everyone has.
struct SettingsRows: Equatable {
    var isAdmin = false
    var canCurateLibrary = false
    /// Nil hides the Hardcover row.
    var hardcover: HardcoverRowValue?
    /// The log files Share logs hands over; the row is left out while there are none.
    var logFiles: [URL] = []
}

/// Settings itself: a grouped `Form` of tinted SF-icon rows, each bound to a field of the shared `SettingsViewModel`
/// through `SettingsObserver`, so changes reflect and persist through the shared store. Sign Out is a destructive
/// action behind a confirmation.
///
/// Every row a listener can look for carries `settingRow(_:)`, which is where Search in Settings lands. A new row needs
/// that and an entry in `SettingsIndex`; `SettingsIndexRowsTests` fails without either.
struct SettingsForm: View {
    let observer: SettingsObserver
    let rows: SettingsRows

    @Environment(CurrentUserObserver.self) private var currentUser
    @State private var showingSignOutConfirmation = false

    var body: some View {
        Form {
            accountSection(observer)
            if rows.isAdmin {
                administrationSection()
            }
            appearanceSection(observer)
            playbackSection(observer)
            sleepTimerSection(observer)
            librarySection(observer)
            ListeningStatsSection(observer: observer)
            downloadsSection(observer)
            accountInfoSection(observer)
            aboutSection(observer)
            signOutSection(observer)
        }
        .confirmationDialog(
            String(localized: "settings.sign_out_confirm_title"),
            isPresented: $showingSignOutConfirmation,
            titleVisibility: .visible
        ) {
            Button(String(localized: "common.sign_out"), role: .destructive) {
                Task { await observer.signOut() }
            }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(String(localized: "settings.are_you_sure_you_want"))
        }
    }

    // MARK: - Account header

    @ViewBuilder
    private func accountSection(_ observer: SettingsObserver) -> some View {
        Section {
            HStack(spacing: 14) {
                UserAvatarView(user: currentUser.user, size: 56)
                VStack(alignment: .leading, spacing: 2) {
                    Text(currentUser.user?.displayName ?? String(localized: "common.account"))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.primary)
                    if let email = currentUser.user?.email {
                        Text(email)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, Spacing.xxs)
        }
    }

    // MARK: - Administration (admin / root only)

    @ViewBuilder
    private func administrationSection() -> some View {
        Section {
            NavigationLink(value: AdminDestination()) {
                SettingsLabel(
                    title: String(localized: "common.administration"),
                    subtitle: String(localized: "admin.server_settings"),
                    systemImage: "shield.lefthalf.filled",
                    tint: .gray
                )
            }
            .settingRow(.administration)
        }
    }

    // MARK: - Appearance

    @ViewBuilder
    private func appearanceSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "settings.appearance")) {
            Picker(selection: themeBinding(observer)) {
                Text(String(localized: "settings.theme_automatic")).tag(ThemeMode.system)
                Text(String(localized: "settings.theme_light")).tag(ThemeMode.light)
                Text(String(localized: "settings.theme_dark")).tag(ThemeMode.dark)
            } label: {
                SettingsLabel(title: String(localized: "settings.appearance"), systemImage: "moon.fill", tint: .indigo)
            }
            .haptic(.selectionTick, trigger: observer.themeMode)
            .settingRow(.theme)
            // No "Dynamic Colors" toggle on iOS — Material You dynamic color is Android-only and has
            // no effect here. The shared preference stays for Android (see SettingsScreen.showDynamicColors).
        }
    }

    // MARK: - Playback

    @ViewBuilder
    private func playbackSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "settings.playback")) {
            Picker(selection: speedBinding(observer)) {
                let speeds = PlaybackPresets.shared.speedChoicesIncluding(current: observer.defaultPlaybackSpeed)
                ForEach(speeds, id: \.self) { speed in
                    Text(PlaybackPresets.shared.speedLabel(speed: speed)).tag(speed)
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.default_speed"),
                    systemImage: "slider.horizontal.3",
                    tint: .pink
                )
            }
            .haptic(.selectionTick, trigger: observer.defaultPlaybackSpeed)
            .settingRow(.defaultSpeed)

            Picker(selection: boostBinding(observer)) {
                ForEach(PlaybackPresets.shared.BOOST_DB, id: \.self) { boost in
                    Text(BoostPickerSheet.formatBoost(boost)).tag(boost)
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.default_boost"),
                    systemImage: "speaker.wave.2.fill",
                    tint: .pink
                )
            }
            .haptic(.selectionTick, trigger: observer.defaultVolumeBoostDb)
            .settingRow(.defaultVolumeBoost)

            Picker(selection: skipForwardBinding(observer)) {
                ForEach(Self.skipForwardOptions(including: observer.defaultSkipForwardSec), id: \.self) { sec in
                    Text(SettingsFormat.skipLabel(seconds: sec)).tag(sec)
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.skip_forward"),
                    systemImage: "goforward.30",
                    tint: .pink
                )
            }
            .haptic(.selectionTick, trigger: observer.defaultSkipForwardSec)
            .settingRow(.skipForward)

            Picker(selection: skipBackwardBinding(observer)) {
                ForEach(Self.skipBackwardOptions(including: observer.defaultSkipBackwardSec), id: \.self) { sec in
                    Text(SettingsFormat.skipLabel(seconds: sec)).tag(sec)
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.skip_backward"),
                    systemImage: "gobackward.10",
                    tint: .pink
                )
            }
            .haptic(.selectionTick, trigger: observer.defaultSkipBackwardSec)
            .settingRow(.skipBackward)

            Toggle(isOn: boolBinding(observer.autoRewindEnabled, observer.setAutoRewindEnabled)) {
                SettingsLabel(
                    title: String(localized: "settings.autorewind_on_resume"),
                    systemImage: "clock.arrow.circlepath",
                    tint: .pink
                )
            }
            .haptic(observer.autoRewindEnabled ? .toggleOn : .toggleOff, trigger: observer.autoRewindEnabled)
            .settingRow(.autoRewind)

        }
    }

    // MARK: - Sleep Timer

    @ViewBuilder
    private func sleepTimerSection(_ observer: SettingsObserver) -> some View {
        Section {
            Picker(selection: sleepTimerBinding(observer)) {
                let choices = SettingsFormat.sleepTimerChoices(including: observer.defaultSleepTimerMin)
                ForEach(choices, id: \.self) { minutes in
                    Text(SettingsFormat.sleepTimerLabel(
                        minutes: minutes, offLabel: String(localized: "settings.timer_off")))
                        .tag(minutes)
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.default_timer"),
                    systemImage: "moon.zzz.fill",
                    tint: .purple
                )
            }
            .haptic(.selectionTick, trigger: observer.defaultSleepTimerMin)
            .settingRow(.defaultSleepTimer)

            BedtimeSettingRows(observer: observer)
        } header: {
            Text(String(localized: "settings.sleep_timer"))
        } footer: {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                Text(String(localized: "settings.default_timer_hint"))
                if observer.bedtime.enabled {
                    Text(String(localized: "settings.bedtime_footer"))
                }
            }
        }
    }

    // MARK: - Library

    @ViewBuilder
    private func librarySection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "settings.library")) {
            Toggle(isOn: boolBinding(observer.ignoreTitleArticles, observer.setIgnoreTitleArticles)) {
                SettingsLabel(
                    title: String(localized: "settings.ignore_articles_when_sorting"),
                    subtitle: String(localized: "settings.sort_ignoring_leading_articles_a"),
                    systemImage: "textformat.abc",
                    tint: .blue
                )
            }
            .haptic(observer.ignoreTitleArticles ? .toggleOn : .toggleOff, trigger: observer.ignoreTitleArticles)
            .settingRow(.ignoreArticles)

            Toggle(isOn: boolBinding(observer.hideSingleBookSeries, observer.setHideSingleBookSeries)) {
                SettingsLabel(
                    title: String(localized: "settings.hide_singlebook_series"),
                    subtitle: String(localized: "settings.hide_series_with_only_one"),
                    systemImage: "square.stack.3d.up",
                    tint: .blue
                )
            }
            .haptic(observer.hideSingleBookSeries ? .toggleOn : .toggleOff, trigger: observer.hideSingleBookSeries)
            .settingRow(.hideSingleBookSeries)

            // Curators merge and delete genres from here; admins also reach it from Administration.
            if rows.canCurateLibrary {
                NavigationLink(value: AdminCategoriesDestination()) {
                    SettingsLabel(
                        title: String(localized: "common.categories"),
                        subtitle: String(localized: "admin.categories_curate_subtitle"),
                        systemImage: "tag.fill",
                        tint: .orange
                    )
                }
                .settingRow(.categories)
            }
        }
    }

    // MARK: - Downloads

    @ViewBuilder
    private func downloadsSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "settings.downloads")) {
            NavigationLink(value: StorageDestination()) {
                SettingsLabel(
                    title: String(localized: "settings.manage_storage"),
                    subtitle: String(localized: "settings.view_and_manage_downloaded_audiobooks"),
                    systemImage: "internaldrive",
                    tint: .green
                )
            }
            .settingRow(.manageStorage)

            Toggle(isOn: boolBinding(observer.wifiOnlyDownloads, observer.setWifiOnlyDownloads)) {
                SettingsLabel(
                    title: String(localized: "settings.wifi_only_downloads"),
                    systemImage: "wifi",
                    tint: .green
                )
            }
            .haptic(observer.wifiOnlyDownloads ? .toggleOn : .toggleOff, trigger: observer.wifiOnlyDownloads)
            .settingRow(.wifiOnlyDownloads)
        }
    }

    // MARK: - Account (server info)

    @ViewBuilder
    private func accountInfoSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "common.account")) {
            NavigationLink(value: NotificationPrefsDestination()) {
                SettingsLabel(
                    title: String(localized: "notifications.settings_row_title"),
                    subtitle: String(localized: "notifications.settings_row_subtitle"),
                    systemImage: "bell.badge",
                    tint: .red
                )
            }
            .settingRow(.notifications)

            testNotificationRow(observer)

            NavigationLink(value: DevicesDestination()) {
                SettingsLabel(
                    title: String(localized: "settings.devices"),
                    subtitle: String(localized: "settings.manage_active_sessions"),
                    systemImage: "iphone.gen3",
                    tint: .blue
                )
            }
            .settingRow(.devices)

            if let hardcoverRow = rows.hardcover {
                NavigationLink(value: HardcoverDestination()) {
                    LabeledContent {
                        if let value = hardcoverRow.trailingText {
                            Text(value)
                                .foregroundStyle(.secondary)
                        }
                    } label: {
                        SettingsLabel(
                            title: String(localized: "hardcover.row_title"),
                            systemImage: "books.vertical.fill",
                            tint: .brown
                        )
                    }
                }
                .settingRow(.hardcover)
            }

            LabeledContent {
                Text(observer.serverUrl ?? "—")
                    .font(.callout.monospaced())
                    .foregroundStyle(.secondary)
            } label: {
                SettingsLabel(title: String(localized: "common.server"), systemImage: "globe", tint: .teal)
            }
            .settingRow(.serverAddress)

            Toggle(isOn: boolBinding(observer.hapticFeedbackEnabled, observer.setHapticFeedbackEnabled)) {
                SettingsLabel(
                    title: String(localized: "settings.haptic_feedback"),
                    systemImage: "hand.tap",
                    tint: .teal
                )
            }
            .haptic(observer.hapticFeedbackEnabled ? .toggleOn : .toggleOff, trigger: observer.hapticFeedbackEnabled)
            .settingRow(.hapticFeedback)
        }
    }

    // MARK: - Send a test notification

    @ViewBuilder
    private func testNotificationRow(_ observer: SettingsObserver) -> some View {
        // Beside Notifications deliberately: when a notification never arrives, this is how to tell a broken
        // relay, a stale token, a disabled server setting and a revoked permission apart.
        Button {
            observer.sendTestNotification()
        } label: {
            LabeledContent {
                if observer.testNotification.isSending {
                    ProgressView()
                }
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.test_notification"),
                    subtitle: observer.testNotification.detail,
                    systemImage: "bell.and.waves.left.and.right",
                    tint: .red
                )
            }
        }
        .foregroundStyle(.primary)
        .disabled(observer.testNotification.isSending)
        .settingRow(.testNotification)
    }

    // MARK: - About

    @ViewBuilder
    private func aboutSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "common.about")) {
            LabeledContent {
                Text(observer.appVersion)
                    .foregroundStyle(.secondary)
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.app_version"),
                    systemImage: "checkmark.seal.fill",
                    tint: .gray
                )
            }
            .settingRow(.appVersion)

            LabeledContent {
                Text(observer.serverVersion ?? "—")
                    .foregroundStyle(.secondary)
            } label: {
                SettingsLabel(
                    title: String(localized: "settings.server_version"),
                    systemImage: "server.rack",
                    tint: .gray
                )
            }
            .settingRow(.serverVersion)

            NavigationLink(value: LicensesDestination()) {
                SettingsLabel(
                    title: String(localized: "settings.open_source_licenses"),
                    systemImage: "doc.text",
                    tint: .green
                )
            }
            .settingRow(.licenses)

            // The system share sheet, not a bespoke exporter: it already offers Add to Files, Mail and
            // AirDrop (HIG, Activity views: "Avoid creating duplicate versions of common actions that
            // are already available in the activity view."). Absent rather than disabled until a log
            // exists: a row that can only fail is not an affordance.
            if !rows.logFiles.isEmpty {
                ShareLink(items: rows.logFiles) {
                    SettingsLabel(
                        title: String(localized: "settings.share_logs"),
                        subtitle: String(localized: "settings.share_logs_subtitle"),
                        systemImage: "square.and.arrow.up",
                        tint: .gray
                    )
                }
                .settingRow(.logs)
            }
        }
    }

    // MARK: - Sign Out

    @ViewBuilder
    private func signOutSection(_ observer: SettingsObserver) -> some View {
        Section {
            Button(role: .destructive) {
                showingSignOutConfirmation = true
            } label: {
                Text(String(localized: "common.sign_out"))
                    .frame(maxWidth: .infinity)
                    .destructiveInkWhileHighlighted()
            }
            .settingRow(.signOut)
        }
    }

    // MARK: - Picker / toggle option sets

    private static func skipForwardOptions(including current: Int) -> [Int] {
        PlaybackPresets.shared.skipForwardChoicesIncluding(current: Int32(current)).map { Int($0) }
    }

    private static func skipBackwardOptions(including current: Int) -> [Int] {
        PlaybackPresets.shared.skipBackwardChoicesIncluding(current: Int32(current)).map { Int($0) }
    }

    // MARK: - Bindings (read flat state, write through the observer's forwarders)

    private func themeBinding(_ observer: SettingsObserver) -> Binding<ThemeMode> {
        Binding(get: { observer.themeMode }, set: { observer.setThemeMode($0) })
    }

    private func speedBinding(_ observer: SettingsObserver) -> Binding<Float> {
        Binding(get: { observer.defaultPlaybackSpeed }, set: { observer.setDefaultPlaybackSpeed($0) })
    }

    private func boostBinding(_ observer: SettingsObserver) -> Binding<Float> {
        Binding(get: { observer.defaultVolumeBoostDb }, set: { observer.setDefaultVolumeBoostDb($0) })
    }

    private func skipForwardBinding(_ observer: SettingsObserver) -> Binding<Int> {
        Binding(get: { observer.defaultSkipForwardSec }, set: { observer.setDefaultSkipForwardSec($0) })
    }

    private func skipBackwardBinding(_ observer: SettingsObserver) -> Binding<Int> {
        Binding(get: { observer.defaultSkipBackwardSec }, set: { observer.setDefaultSkipBackwardSec($0) })
    }

    private func sleepTimerBinding(_ observer: SettingsObserver) -> Binding<Int?> {
        Binding(get: { observer.defaultSleepTimerMin }, set: { observer.setDefaultSleepTimerMin($0) })
    }

    private func boolBinding(_ value: Bool, _ set: @escaping (Bool) -> Void) -> Binding<Bool> {
        Binding(get: { value }, set: { set($0) })
    }
}
