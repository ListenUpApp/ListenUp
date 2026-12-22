import SwiftUI
import Shared

/// The page a setting's row is on.
enum SettingPage: CaseIterable {
    case settings, devices, timeZone, notifications, hardcover, administration

    /// The name of the page as a path shows it; nil for Settings itself, which needs no path.
    var title: String? {
        switch self {
        case .settings: nil
        case .devices: String(localized: "settings.devices")
        case .timeZone: String(localized: "settings.time_zone")
        case .notifications: String(localized: "notifications.settings_row_title")
        case .hardcover: String(localized: "hardcover.screen_title")
        case .administration: String(localized: "admin.server_settings")
        }
    }
}

/// One setting Search in Settings can find on iPhone and iPad: its words, and the row it leads to.
struct SettingItem: Identifiable, Equatable {
    let id: SettingId
    let title: String
    /// The line under the row's name; nil when the row shows none.
    let detail: String?
    let section: String
    let page: SettingPage
    /// Where the row is, "Account, Devices", when it is on a deeper page.
    let path: [String]
    let look: SettingLook

    /// Other words people use for it, from the string catalogue. The key follows the setting's own name, so a setting
    /// without a line there shows up as its raw key, which `SettingsIndexTests` refuses.
    var keywords: String {
        let key = "settings_search.keywords_" + id.anchor.replacingOccurrences(of: "-", with: "_")
        return String(localized: String.LocalizationValue(key))
    }

    /// The setting as the shared matcher takes it.
    var entry: SettingEntry {
        SettingEntry(
            id: id,
            title: title,
            description: detail,
            section: section,
            pages: Array(path.dropFirst()),
            keywords: keywords
        )
    }
}

/// The tinted tile a result starts with: its row's own, or that of the Settings row its page opens from.
struct SettingLook: Equatable {
    let systemImage: String
    let tint: Color

    static let administration = SettingLook(systemImage: "shield.lefthalf.filled", tint: .gray)
    static let bedtime = SettingLook(systemImage: "moon.fill", tint: .purple)
    static let timeZone = SettingLook(systemImage: "globe.americas.fill", tint: .cyan)
    static let notifications = SettingLook(systemImage: "bell.badge", tint: .red)
    static let devices = SettingLook(systemImage: "iphone.gen3", tint: .blue)
    static let hardcover = SettingLook(systemImage: "books.vertical.fill", tint: .brown)
}

/// What decides which rows this device has, and what their descriptions say, beyond who the listener is: that part is
/// the shared search's to know.
struct SettingsIndexState: Equatable {
    var isBedtimeOn = false
    var hasLogFiles = false
}

/// Every setting on iPhone and iPad, in the order Settings shows them, a page's rows straight after the row that opens
/// it. Sign out is the exception: it stands alone at the bottom of Settings, under no heading, and is found first under
/// Account, where people look for it.
enum SettingsIndex {
    static func items(_ state: SettingsIndexState) -> [SettingItem] {
        administration + appearance + playback + sleepTimer(isBedtimeOn: state.isBedtimeOn) + library + listeningStats
            + downloads + account + about(hasLogFiles: state.hasLogFiles)
    }

    /// The items of one Settings section, as they are written below.
    private struct Section {
        let name: String

        func row(
            _ id: SettingId, _ title: String, detail: String? = nil, _ systemImage: String, _ tint: Color
        ) -> SettingItem {
            item(id, title, detail: detail, on: .settings, path: [], SettingLook(systemImage: systemImage, tint: tint))
        }

        func row(_ id: SettingId, _ title: String, detail: String? = nil, _ look: SettingLook) -> SettingItem {
            item(id, title, detail: detail, on: .settings, path: [], look)
        }

        /// A row on a deeper page. `isNamedLikeItsGroup` leaves the page out of the path, for a setting whose title is
        /// already the heading it sits under there.
        func row(
            _ id: SettingId, _ title: String, detail: String? = nil, _ look: SettingLook, on page: SettingPage,
            isNamedLikeItsGroup: Bool = false
        ) -> SettingItem {
            let pages = isNamedLikeItsGroup ? [] : [page.title].compactMap { $0 }
            return item(id, title, detail: detail, on: page, path: [name] + pages, look)
        }

        private func item(
            _ id: SettingId, _ title: String, detail: String?, on page: SettingPage, path: [String], _ look: SettingLook
        ) -> SettingItem {
            SettingItem(id: id, title: title, detail: detail, section: name, page: page, path: path, look: look)
        }
    }

    private static var administration: [SettingItem] {
        let section = Section(name: String(localized: "common.administration"))
        func server(
            _ id: SettingId, _ title: String, detail: String? = nil, isNamedLikeItsGroup: Bool = false
        ) -> SettingItem {
            section.row(
                id, title, detail: detail, .administration, on: .administration,
                isNamedLikeItsGroup: isNamedLikeItsGroup
            )
        }
        return [
            section.row(
                .administration, String(localized: "common.administration"),
                detail: String(localized: "admin.server_settings"), .administration
            ),
            server(.serverName, String(localized: "admin.server_name")),
            server(.remoteUrl, String(localized: "admin.remote_url")),
            server(.registration, String(localized: "admin.registration_policy")),
            server(
                .holdNewBooks, String(localized: "admin.inbox_setting_title"),
                detail: String(localized: "admin.inbox_setting_subtitle")
            ),
            server(
                .serverPushNotifications, String(localized: "admin.push_setting_title"),
                detail: String(localized: "admin.push_setting_subtitle")
            ),
            server(.ratingSources, String(localized: "admin.rating_sources_title"), isNamedLikeItsGroup: true),
            server(.storeRegion, String(localized: "admin.store_region_title"), isNamedLikeItsGroup: true),
            server(.hardcoverApiToken, String(localized: "admin.hardcover_token_label")),
            server(
                .hardcoverMetadata, String(localized: "admin.hardcover_metadata_title"),
                detail: String(localized: "admin.hardcover_metadata_subtitle")
            ),
            server(
                .librarySettings, String(localized: "admin.library_settings"),
                detail: String(localized: "admin.library_settings_subtitle")
            ),
            server(
                .fileOrganization, String(localized: "admin.organize"),
                detail: String(localized: "admin.organize_subtitle")
            )
        ]
    }

    private static var appearance: [SettingItem] {
        let section = Section(name: String(localized: "settings.appearance"))
        return [section.row(.theme, String(localized: "settings.appearance"), "moon.fill", .indigo)]
    }

    private static var playback: [SettingItem] {
        let section = Section(name: String(localized: "settings.playback"))
        return [
            section.row(.defaultSpeed, String(localized: "settings.default_speed"), "slider.horizontal.3", .pink),
            section.row(
                .defaultVolumeBoost, String(localized: "settings.default_boost"), "speaker.wave.2.fill", .pink
            ),
            section.row(.skipForward, String(localized: "settings.skip_forward"), "goforward.30", .pink),
            section.row(.skipBackward, String(localized: "settings.skip_backward"), "gobackward.10", .pink),
            section.row(.autoRewind, String(localized: "settings.autorewind_on_resume"), "clock.arrow.circlepath", .pink)
        ]
    }

    private static func sleepTimer(isBedtimeOn: Bool) -> [SettingItem] {
        let section = Section(name: String(localized: "settings.sleep_timer"))
        return [
            section.row(
                .defaultSleepTimer, String(localized: "settings.default_timer"),
                detail: String(localized: "settings.default_timer_hint"), "moon.zzz.fill", .purple
            ),
            section.row(
                .bedtime, String(localized: "settings.bedtime"),
                detail: isBedtimeOn
                    ? String(localized: "settings.bedtime_on_hint")
                    : String(localized: "settings.bedtime_off_hint"),
                .bedtime
            ),
            // Handed over even while Bedtime is off: their words then lead to its switch.
            section.row(.bedtimeStarts, String(localized: "settings.bedtime_starts"), .bedtime),
            section.row(.bedtimeEnds, String(localized: "settings.bedtime_ends"), .bedtime),
            section.row(.bedtimeSleepAfter, String(localized: "settings.bedtime_sleep_after"), .bedtime)
        ]
    }

    private static var library: [SettingItem] {
        let section = Section(name: String(localized: "settings.library"))
        return [
            section.row(
                .ignoreArticles, String(localized: "settings.ignore_articles_when_sorting"),
                detail: String(localized: "settings.sort_ignoring_leading_articles_a"), "textformat.abc", .blue
            ),
            section.row(
                .hideSingleBookSeries, String(localized: "settings.hide_singlebook_series"),
                detail: String(localized: "settings.hide_series_with_only_one"), "square.stack.3d.up", .blue
            ),
            section.row(
                .categories, String(localized: "common.categories"),
                detail: String(localized: "admin.categories_curate_subtitle"), "tag.fill", .orange
            )
        ]
    }

    private static var listeningStats: [SettingItem] {
        let section = Section(name: String(localized: "settings.listening_stats"))
        return [
            section.row(.timeZone, String(localized: "settings.time_zone"), .timeZone),
            section.row(.timeZoneAutomatic, String(localized: "settings.time_zone_auto_ios"), .timeZone, on: .timeZone)
        ]
    }

    private static var downloads: [SettingItem] {
        let section = Section(name: String(localized: "settings.downloads"))
        return [
            section.row(
                .manageStorage, String(localized: "settings.manage_storage"),
                detail: String(localized: "settings.view_and_manage_downloaded_audiobooks"), "internaldrive", .green
            ),
            section.row(.wifiOnlyDownloads, String(localized: "settings.wifi_only_downloads"), "wifi", .green)
        ]
    }

    private static var account: [SettingItem] {
        let section = Section(name: String(localized: "common.account"))
        return [
            section.row(
                .signOut, String(localized: "common.sign_out"), "rectangle.portrait.and.arrow.right", .red
            ),
            section.row(
                .notifications, String(localized: "notifications.settings_row_title"),
                detail: String(localized: "notifications.settings_row_subtitle"), .notifications
            )
        ] + notifications(section) + [
            section.row(
                .testNotification, String(localized: "settings.test_notification"),
                detail: TestNotificationStatus.idle.detail, "bell.and.waves.left.and.right", .red
            ),
            section.row(
                .devices, String(localized: "settings.devices"),
                detail: String(localized: "settings.manage_active_sessions"), .devices
            ),
            section.row(
                .signOutOtherDevices, String(localized: "devices.sign_out_all_others"), .devices, on: .devices
            ),
            section.row(.hardcover, String(localized: "hardcover.row_title"), .hardcover)
        ] + hardcover(section) + [
            section.row(.serverAddress, String(localized: "common.server"), "globe", .teal),
            section.row(.hapticFeedback, String(localized: "settings.haptic_feedback"), "hand.tap", .teal)
        ]
    }

    private static func notifications(_ section: Section) -> [SettingItem] {
        [
            (SettingId.notifyCampfireInvites, String(localized: "notifications.type_campfire_invite")),
            (.notifyRegistrationDecisions, String(localized: "notifications.type_registration_decision")),
            (.notifyPendingRegistrations, String(localized: "notifications.type_registration_approval")),
            (.notifyHardcoverConnection, String(localized: "notifications.type_hardcover_reconnect")),
            (.notifyHardcoverApiToken, String(localized: "notifications.type_hardcover_api_token_unusable"))
        ].map { id, title in section.row(id, title, .notifications, on: .notifications) }
    }

    private static func hardcover(_ section: Section) -> [SettingItem] {
        // In title style, as the page writes them.
        [
            (SettingId.hardcoverSyncNow, String(localized: "hardcover.sync_now").titleStyled),
            (.hardcoverKeptOff, String(localized: "hardcover.kept_off_title").titleStyled),
            (.hardcoverShareMode, String(localized: "hardcover.share_mode_label").titleStyled),
            (.hardcoverDisconnect, String(localized: "hardcover.disconnect"))
        ].map { id, title in section.row(id, title, .hardcover, on: .hardcover) }
    }

    private static func about(hasLogFiles: Bool) -> [SettingItem] {
        let section = Section(name: String(localized: "common.about"))
        let logs = section.row(
            .logs, String(localized: "settings.share_logs"),
            detail: String(localized: "settings.share_logs_subtitle"), "square.and.arrow.up", .gray
        )
        return [
            section.row(.appVersion, String(localized: "settings.app_version"), "checkmark.seal.fill", .gray),
            section.row(.serverVersion, String(localized: "settings.server_version"), "server.rack", .gray),
            section.row(.licenses, String(localized: "settings.open_source_licenses"), "doc.text", .green)
        ] + (hasLogFiles ? [logs] : [])
    }
}
