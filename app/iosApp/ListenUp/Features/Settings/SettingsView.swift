import SwiftUI
import Shared

/// Settings screen — the Cupertino counterpart to the Android M3 Expressive settings.
///
/// A grouped `Form` of tinted SF-icon rows backed by the shared `SettingsViewModel`
/// (via `SettingsObserver`): an account header, then Appearance / Playback / Sleep
/// Timer / Library / Listening stats / Downloads / Account / About sections, each row bound to a VM
/// field so changes reflect and persist through the shared store. Sign Out is a
/// destructive action behind a confirmation.
///
/// Only settings the VM actually exposes are shown. The Downloads section links to the
/// `StorageView` (usage + per-book delete + clear-all, backed by `StorageViewModel`); the
/// mockup's Now Playing wallpaper row is intentionally omitted — it has no VM backing yet.
/// About ends with Share logs, which hands the on-device log files to the system share sheet.
/// The Administration row is shown only
/// to admin / root users (`User.isAdmin`) and pushes `AdminView`. The Devices row
/// is now present and pushes `DevicesView`.
struct SettingsView: View {
    @Environment(CurrentUserObserver.self) private var currentUser

    @State private var showingSignOutConfirmation = false
    /// The log files Share logs offers; re-read on every appearance, since logging never stops.
    @State private var logFiles: [URL] = []

    var body: some View {
        WithObserver { deps in
            SettingsObserver(
                viewModel: deps.createSettingsViewModel(),
                stopPlayback: { await deps.playerCoordinator.stop() }
            )
        } content: { observer in
            Form {
                accountSection(observer)
                if currentUser.user?.isAdmin == true {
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
            .navigationTitle(String(localized: "common.settings"))
            .navigationBarTitleDisplayMode(.large)
            // A grouped `Form` does not cap its own width on iOS 26, so a wide iPad pane stretched every
            // row; the readable column widens the scroll margins instead of framing the Form, which
            // clipped its background into a floating column. Matches Admin's 720.
            .readableListWidth(720)
            .onAppear {
                logFiles = LogFiles.shareable()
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
            // No "Dynamic Colors" toggle on iOS — Material You dynamic color is Android-only and has
            // no effect here. The shared preference stays for Android (see SettingsScreen.showDynamicColors).
        }
    }

    // MARK: - Playback

    @ViewBuilder
    private func playbackSection(_ observer: SettingsObserver) -> some View {
        Section(String(localized: "settings.playback")) {
            Picker(selection: speedBinding(observer)) {
                ForEach(PlaybackPresets.shared.speedChoicesIncluding(current: observer.defaultPlaybackSpeed), id: \.self) { speed in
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

            Toggle(isOn: boolBinding(observer.autoRewindEnabled, observer.setAutoRewindEnabled)) {
                SettingsLabel(
                    title: String(localized: "settings.autorewind_on_resume"),
                    systemImage: "clock.arrow.circlepath",
                    tint: .pink
                )
            }
            .haptic(observer.autoRewindEnabled ? .toggleOn : .toggleOff, trigger: observer.autoRewindEnabled)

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

            Toggle(isOn: boolBinding(observer.hideSingleBookSeries, observer.setHideSingleBookSeries)) {
                SettingsLabel(
                    title: String(localized: "settings.hide_singlebook_series"),
                    subtitle: String(localized: "settings.hide_series_with_only_one"),
                    systemImage: "square.stack.3d.up",
                    tint: .blue
                )
            }
            .haptic(observer.hideSingleBookSeries ? .toggleOn : .toggleOff, trigger: observer.hideSingleBookSeries)

            // Curators merge and delete genres from here; admins also reach it from Administration.
            if observer.canCurateLibrary {
                NavigationLink(value: AdminCategoriesDestination()) {
                    SettingsLabel(
                        title: String(localized: "common.categories"),
                        subtitle: String(localized: "admin.categories_curate_subtitle"),
                        systemImage: "tag.fill",
                        tint: .orange
                    )
                }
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

            Toggle(isOn: boolBinding(observer.wifiOnlyDownloads, observer.setWifiOnlyDownloads)) {
                SettingsLabel(
                    title: String(localized: "settings.wifi_only_downloads"),
                    systemImage: "wifi",
                    tint: .green
                )
            }
            .haptic(observer.wifiOnlyDownloads ? .toggleOn : .toggleOff, trigger: observer.wifiOnlyDownloads)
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

            testNotificationRow(observer)

            NavigationLink(value: DevicesDestination()) {
                SettingsLabel(
                    title: String(localized: "settings.devices"),
                    subtitle: String(localized: "settings.manage_active_sessions"),
                    systemImage: "iphone.gen3",
                    tint: .blue
                )
            }

            if let hardcoverRow = observer.hardcoverRow {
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
            }

            LabeledContent {
                Text(observer.serverUrl ?? "—")
                    .font(.callout.monospaced())
                    .foregroundStyle(.secondary)
            } label: {
                SettingsLabel(title: String(localized: "common.server"), systemImage: "globe", tint: .teal)
            }

            Toggle(isOn: boolBinding(observer.hapticFeedbackEnabled, observer.setHapticFeedbackEnabled)) {
                SettingsLabel(
                    title: String(localized: "settings.haptic_feedback"),
                    systemImage: "hand.tap",
                    tint: .teal
                )
            }
            .haptic(observer.hapticFeedbackEnabled ? .toggleOn : .toggleOff, trigger: observer.hapticFeedbackEnabled)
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

            NavigationLink(value: LicensesDestination()) {
                SettingsLabel(
                    title: String(localized: "settings.open_source_licenses"),
                    systemImage: "doc.text",
                    tint: .green
                )
            }

            // The system share sheet, not a bespoke exporter: it already offers Add to Files, Mail and
            // AirDrop (HIG, Activity views: "Avoid creating duplicate versions of common actions that
            // are already available in the activity view."). Absent rather than disabled until a log
            // exists: a row that can only fail is not an affordance.
            if !logFiles.isEmpty {
                ShareLink(items: logFiles) {
                    SettingsLabel(
                        title: String(localized: "settings.share_logs"),
                        subtitle: String(localized: "settings.share_logs_subtitle"),
                        systemImage: "square.and.arrow.up",
                        tint: .gray
                    )
                }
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
            }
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

// MARK: - Tinted icon row label

/// A settings row label: a tinted rounded SF-icon tile leading a title (and optional
/// subtitle), matching the mockup's `IconTile` + `SRow` vocabulary in native form.
///
/// Tiles take a per-category *system* colour, as the Settings app does, never the brand coral: the
/// coral is for actions, and a white glyph on the dark coral would sit at 2.85:1 (HIG, Color: "use
/// system colors, which already define variants for all these contexts"; HIG, Branding: "Apply your
/// app's accent color judiciously").
struct SettingsLabel: View {
    let title: String
    var subtitle: String?
    let systemImage: String
    let tint: Color

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).foregroundStyle(.primary)
                if let subtitle {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        } icon: {
            RoundedRectangle(cornerRadius: Radius.s, style: .continuous)
                .fill(tint)
                .frame(width: 29, height: 29)
                .overlay {
                    // Scaled to fit a fixed box, so a wide symbol ("textformat.abc") shrinks
                    // into the tile instead of overflowing it.
                    Image(systemName: systemImage)
                        .resizable()
                        .scaledToFit()
                        .fontWeight(.semibold)
                        .foregroundStyle(.white)
                        .frame(width: 20, height: 16)
                }
                .accessibilityHidden(true)
        }
    }
}

// MARK: - Preview

#Preview {
    NavigationStack {
        SettingsView()
            .environment(CurrentUserObserver())
    }
}
