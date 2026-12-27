import Foundation
import ListenupContract
import Shared
import SwiftUI
@testable import ListenUp

/// The settings pages with every row they can have, for the tests that hold them against the search index.
enum SettingsFixture {
    static let allRows = SettingsRows(
        isAdmin: true, canCurateLibrary: true, hardcover: .connected(username: "maya"),
        logFiles: [URL(fileURLWithPath: "/tmp/listenup.log")]
    )

    static let ratingSource = RatingSourceRowModel(
        source: .hardcover, enabled: true, lastFetchedAtMs: nil, lastError: nil, pausedUntilMs: nil, unavailable: nil,
        connectionUsername: nil
    )

    static let hardcoverSource = HardcoverSourceModel(
        token: .saved(username: "maya"), metadataEnabled: true, metadataUnavailable: false, isBusy: false, refusal: nil
    )

    static func server(
        ratingSources: [RatingSourceRowModel] = [ratingSource],
        hardcover: HardcoverSourceModel? = hardcoverSource,
        areSourcesSettled: Bool = true,
        holdNewBooks: OptionAvailability = .available,
        metadataRegion: OptionAvailability = .available
    ) -> AdminSettingsReadyModel {
        AdminSettingsReadyModel(
            serverName: "Home", remoteUrl: "https://books.example", holdNewBooksForReview: false,
            holdNewBooksAvailability: holdNewBooks, metadataRegionAvailability: metadataRegion,
            pushNotificationsEnabled: true, metadataRegion: "us", ratingSources: ratingSources, hardcover: hardcover,
            areSourcesSettled: areSourcesSettled, isDirty: false, isSaving: false, error: nil
        )
    }

    static func settingsObserver() -> SettingsObserver {
        SettingsObserver(viewModel: Dependencies.shared.createSettingsViewModel(), stopPlayback: {})
    }

    /// Settings as saved, with Bedtime on.
    static let bedtimeOn = saved(isLoading: false)

    /// Settings as saved. The server supports everything unless told otherwise.
    static func saved(
        isLoading: Bool,
        isBedtimeOn: Bool = true,
        deviceZone: TimeZoneEntry? = nil,
        bedtime: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        timeZone: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        timerOff: any FeatureAvailability = FeatureAvailabilityAvailable.shared
    ) -> SettingsUiState {
        SettingsUiState(
            isLoading: isLoading, isSyncing: false, syncError: nil, defaultPlaybackSpeed: 1, defaultVolumeBoostDb: 0,
            defaultSkipForwardSec: 30, defaultSkipBackwardSec: 10, defaultSleepTimerMin: 30,
            bedtime: BedtimeSettings(
                enabled: isBedtimeOn, window: BedtimeWindow(startMinute: 1_320, endMinute: 420),
                length: SleepTimerModeDuration(minutes: 30)
            ),
            statsTimeZone: StatsTimeZoneAutomatic.shared, deviceZone: deviceZone,
            bedtimeAvailability: bedtime, statsTimeZoneAvailability: timeZone, sleepTimerOffAvailability: timerOff,
            themeMode: .system,
            dynamicColorsEnabled: false, autoRewindEnabled: true, wifiOnlyDownloads: true, hapticFeedbackEnabled: true,
            ignoreTitleArticles: true, hideSingleBookSeries: false, serverUrl: "https://books.example",
            serverName: nil, serverVersion: "0.9.21", appVersion: "0.9.21"
        )
    }

    // MARK: Pages

    static func settings(_ observer: SettingsObserver, rows: SettingsRows = allRows) -> some View {
        SettingsForm(observer: observer, rows: rows)
            .environment(CurrentUserObserver())
    }

    static func devices(others: Int = 1) -> some View {
        let devices = (0...others).map { index in
            DeviceRowModel(
                sessionId: "s\(index)", displayName: index == 0 ? "iPhone 17" : "Living room phone",
                secondary: "ListenUp 0.9.21", lastUsedAtMs: 1_790_000_000_000, isCurrent: index == 0, glyph: .Phone
            )
        }
        return DevicesView().readyBody(
            observer: DevicesObserver(viewModel: Dependencies.shared.createDevicesViewModel()),
            devices: devices, signingOut: [], signingOutOthers: false
        )
    }

    static func notifications(
        types: [String] = [
            "campfire_invite", "registration_decision", "registration_approval", "hardcover_reconnect",
            "hardcover_api_token_unusable"
        ]
    ) -> some View {
        let rows = types.compactMap { type in
            NotificationPrefRowModel(from: NotificationPreferenceDto(
                type: type, preference: NotificationPreference(inApp: true, push: true), pushEligible: true
            ))
        }
        return NotificationPrefsView().form(
            rows, observer: NotificationPrefsObserver(viewModel: Dependencies.shared.createNotificationPrefsViewModel())
        )
    }

    static func hardcover(sync: HardcoverSyncLine = .idle, keptOff: Int = 2) -> some View {
        HardcoverConnectedPhase(
            model: HardcoverConnectedModel(
                username: "maya", since: Date(timeIntervalSince1970: 1_790_000_000), isDisconnecting: false,
                sync: sync, keptOffBookCount: keptOff
            ),
            onSyncNow: {}, onSetShareMode: { _ in }, onSendHistory: {}, onDismissHistory: {}, onFindMatch: { _ in },
            onDisconnect: {}
        )
    }

    static func administration(_ server: AdminSettingsReadyModel = server()) -> some View {
        AdminView().form(
            admin: AdminObserver(viewModel: Dependencies.shared.createAdminViewModel()),
            settings: AdminSettingsObserver(viewModel: Dependencies.shared.createAdminSettingsViewModel()),
            ready: AdminReadyModel(from: AdminUiStateReady(
                registrationPolicy: .approvalQueue, users: [], pendingUsers: [], pendingInvites: [],
                pendingPasswordResets: [], deletingUserId: nil, revokingInviteId: nil, approvingUserId: nil,
                denyingUserId: nil, decidingPasswordResetId: nil, isTogglingRegistrationPolicy: false,
                resetCodeToConvey: nil, resetCodeRecipientName: nil, error: nil
            )),
            server: server
        )
    }

    // MARK: Results

    static func item(_ id: SettingId) -> SettingItem {
        let items = SettingsIndex.items(SettingsIndexState(isBedtimeOn: true, hasLogFiles: true))
        guard let item = items.first(where: { $0.id == id }) else { preconditionFailure("\(id) isn't on iOS") }
        return item
    }

    /// A result as the shared search gives it, with the letters it matched.
    static func result(
        _ id: SettingId, title: Range<Int>? = nil, detail: Range<Int>? = nil, keyword: String? = nil
    ) -> SettingResultRow {
        let item = item(id)
        func emphasis(_ range: Range<Int>?) -> [EmphasisRange] {
            range.map { [EmphasisRange(start: Int32($0.lowerBound), end: Int32($0.upperBound))] } ?? []
        }
        return SettingResultRow(
            SettingMatch(
                id: id, title: item.title, description: item.detail, path: item.path, titleEmphasis: emphasis(title),
                descriptionEmphasis: emphasis(detail), matchedKeyword: keyword
            ),
            item: item
        )
    }
}
