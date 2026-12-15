import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp

/// Coverage for the settings screen: the value→label formatting, and the shared
/// `SettingsUiState` → flat `SettingsObserver` mapping.
@Suite("SettingsFormat")
struct SettingsObserverTests {
    @Test func skipUnderOneMinuteIsSeconds() {
        #expect(SettingsFormat.skipLabel(seconds: 5) == "5s")
        #expect(SettingsFormat.skipLabel(seconds: 30) == "30s")
    }

    @Test func skipWholeMinutesDropTheSeconds() {
        #expect(SettingsFormat.skipLabel(seconds: 60) == "1m")
        #expect(SettingsFormat.skipLabel(seconds: 120) == "2m")
    }

    @Test func skipMixedMinutesAndSeconds() {
        #expect(SettingsFormat.skipLabel(seconds: 90) == "1m 30s")
    }

    /// 1.25 once read "1.2×" here (`%.1f` rounds it down); every surface now writes it the shared way.
    @Test func aQuarterSpeedReadsAsOnePointTwoFive() {
        #expect(PlaybackPresets.shared.speedLabel(speed: 1.25) == "1.25×")
        #expect(PlaybackPresets.shared.speedLabel(speed: 1.0) == "1.0×")
    }

    @Test func sleepTimerNilUsesOffLabel() {
        #expect(SettingsFormat.sleepTimerLabel(minutes: nil, offLabel: "Off") == "Off")
    }

    @Test func sleepTimerMinutesAreLabeled() {
        #expect(SettingsFormat.sleepTimerLabel(minutes: 30, offLabel: "Off") == "30 min")
    }

    @Test func defaultTimerOffersOffThenTheLadder() {
        #expect(SettingsFormat.sleepTimerChoices(including: nil) == [nil, 15, 30, 45, 60, 120])
    }

    @Test func aStoredDefaultOffTheLadderIsStillARow() {
        #expect(SettingsFormat.sleepTimerChoices(including: 20) == [nil, 15, 20, 30, 45, 60, 120])
        #expect(SettingsFormat.sleepTimerChoices(including: 30) == [nil, 15, 30, 45, 60, 120])
    }

    @Test func themeKeyMapsEachMode() {
        #expect(SettingsFormat.themeKey(.system) == "settings.theme_automatic")
        #expect(SettingsFormat.themeKey(.light) == "settings.theme_light")
        #expect(SettingsFormat.themeKey(.dark) == "settings.theme_dark")
    }

    // MARK: - State mapping

    private func makeObserver() -> SettingsObserver {
        SettingsObserver(viewModel: Dependencies.shared.createSettingsViewModel(), stopPlayback: {})
    }

    /// Every field the observer reads gets a value no other field shares, so a swapped pair shows.
    private var distinctiveState: SettingsUiState {
        SettingsUiState(
            isLoading: false,
            isSyncing: false,
            syncError: nil,
            defaultPlaybackSpeed: 1.75,
            defaultVolumeBoostDb: 4.5,
            defaultSkipForwardSec: 45,
            defaultSkipBackwardSec: 15,
            defaultSleepTimerMin: 20,
            bedtime: BedtimeSettings(
                enabled: true,
                window: BedtimeWindow(startMinute: 1_380, endMinute: 360),
                length: SleepTimerModeDuration(minutes: 25)),
            themeMode: .dark,
            dynamicColorsEnabled: true,
            autoRewindEnabled: false,
            wifiOnlyDownloads: false,
            hapticFeedbackEnabled: false,
            ignoreTitleArticles: false,
            hideSingleBookSeries: false,
            serverUrl: "https://books.example",
            serverVersion: "0.9.8",
            appVersion: "0.9.9"
        )
    }

    /// The five switches, with only the one at `index` on.
    private func stateWithOnlyFlag(_ index: Int) -> SettingsUiState {
        SettingsUiState(
            isLoading: false,
            isSyncing: false,
            syncError: nil,
            defaultPlaybackSpeed: 0.8,
            defaultVolumeBoostDb: 0,
            defaultSkipForwardSec: 60,
            defaultSkipBackwardSec: 5,
            defaultSleepTimerMin: nil,
            bedtime: BedtimeSettings(
                enabled: false,
                window: BedtimeWindow(startMinute: 60, endMinute: 480),
                length: SleepTimerModeEndOfChapter.shared),
            themeMode: .light,
            dynamicColorsEnabled: false,
            autoRewindEnabled: index == 0,
            wifiOnlyDownloads: index == 1,
            hapticFeedbackEnabled: index == 2,
            ignoreTitleArticles: index == 3,
            hideSingleBookSeries: index == 4,
            serverUrl: nil,
            serverVersion: nil,
            appVersion: "1.0.0"
        )
    }

    private func flags(of observer: SettingsObserver) -> [Bool] {
        [
            observer.autoRewindEnabled,
            observer.wifiOnlyDownloads,
            observer.hapticFeedbackEnabled,
            observer.ignoreTitleArticles,
            observer.hideSingleBookSeries
        ]
    }

    @Test func applyMapsEveryField() {
        let observer = makeObserver()
        observer.apply(distinctiveState)

        #expect(observer.defaultPlaybackSpeed == 1.75)
        #expect(observer.defaultVolumeBoostDb == 4.5)
        #expect(observer.defaultSkipForwardSec == 45)
        #expect(observer.defaultSkipBackwardSec == 15)
        #expect(observer.defaultSleepTimerMin == 20)
        #expect(observer.bedtime
            == BedtimeValue(enabled: true, startMinute: 1_380, endMinute: 360, length: .minutes(25)))
        #expect(SettingsFormat.themeKey(observer.themeMode) == "settings.theme_dark")
        #expect(flags(of: observer) == [false, false, false, false, false])
        #expect(observer.serverUrl == "https://books.example")
        #expect(observer.serverVersion == "0.9.8")
        #expect(observer.appVersion == "0.9.9")
    }

    /// One switch on at a time: the five are told apart, not just copied as a block.
    @Test func applyKeepsEachSwitchInItsOwnField() {
        let observer = makeObserver()
        for index in 0..<5 {
            observer.apply(stateWithOnlyFlag(index))
            #expect(flags(of: observer) == (0..<5).map { $0 == index })
        }
    }

    @Test func aSecondStateReplacesEveryField() {
        let observer = makeObserver()
        observer.apply(distinctiveState)
        observer.apply(stateWithOnlyFlag(1))

        #expect(observer.defaultPlaybackSpeed == 0.8)
        #expect(observer.defaultVolumeBoostDb == 0)
        #expect(observer.defaultSkipForwardSec == 60)
        #expect(observer.defaultSkipBackwardSec == 5)
        #expect(observer.defaultSleepTimerMin == nil)
        #expect(observer.bedtime
            == BedtimeValue(enabled: false, startMinute: 60, endMinute: 480, length: .endOfChapter))
        #expect(SettingsFormat.themeKey(observer.themeMode) == "settings.theme_light")
        #expect(flags(of: observer) == [false, true, false, false, false])
        #expect(observer.serverUrl == nil)
        #expect(observer.serverVersion == nil)
        #expect(observer.appVersion == "1.0.0")
    }

    // MARK: - Bedtime

    @Test func bedtimeStartsAsTheSharedDefault() {
        #expect(makeObserver().bedtime
            == BedtimeValue(enabled: false, startMinute: 1_320, endMinute: 420, length: .minutes(30)))
    }

    @Test func hoursThatCrossMidnightEndTheNextDay() {
        #expect(BedtimeValue(enabled: true, startMinute: 1_320, endMinute: 420, length: .endOfChapter).endsNextDay)
        #expect(!BedtimeValue(enabled: true, startMinute: 60, endMinute: 480, length: .endOfChapter).endsNextDay)
    }

    /// The shared view model would ignore it anyway; the observer refuses it so the Ends row can say why.
    @Test func aWindowThatEndsWhereItStartsIsRefused() {
        #expect(!makeObserver().setBedtimeWindow(startMinute: 1_320, endMinute: 1_320))
    }

    @Test func anUnchangedWindowIsAccepted() {
        #expect(makeObserver().setBedtimeWindow(startMinute: 1_320, endMinute: 420))
    }

    @Test func aLengthCrossesTheBoundaryBothWays() {
        #expect(BedtimeLength(BedtimeLength.minutes(45).mode) == .minutes(45))
        #expect(BedtimeLength(BedtimeLength.endOfChapter.mode) == .endOfChapter)
    }

    @Test func sleepAfterOffersEndOfChapterThenTheLadder() {
        #expect(SettingsFormat.sleepAfterChoices(including: .minutes(30))
            == [.endOfChapter, .minutes(15), .minutes(30), .minutes(45), .minutes(60), .minutes(120)])
        #expect(SettingsFormat.sleepAfterChoices(including: .endOfChapter)
            == [.endOfChapter, .minutes(15), .minutes(30), .minutes(45), .minutes(60), .minutes(120)])
    }

    @Test func aSavedCustomLengthIsARowInOrder() {
        #expect(SettingsFormat.sleepAfterChoices(including: .minutes(25))
            == [.endOfChapter, .minutes(15), .minutes(25), .minutes(30), .minutes(45), .minutes(60), .minutes(120)])
    }

    // MARK: - Send a test notification

    @Test func aTestNotificationTheServerAcceptedSaysSent() {
        let observer = makeObserver()
        #expect(observer.testNotification == .idle)

        observer.apply(SettingsEventTestNotificationSent.shared)
        #expect(observer.testNotification == .sent)
        #expect(observer.testNotification.detail == String(localized: "settings.test_notification_sent"))
    }

    @Test func aTestNotificationTheServerRefusedSaysWhy() {
        let observer = makeObserver()
        let error = TransportErrorTimeout(correlationId: nil, debugInfo: nil)

        observer.apply(SettingsEventTestNotificationFailed(error: error))
        #expect(observer.testNotification == .failed(message: error.message))
        #expect(observer.testNotification.detail == error.message)
    }

    @Test func onlyASendInFlightHoldsTheRow() {
        #expect(TestNotificationStatus.sending.isSending)
        #expect(!TestNotificationStatus.idle.isSending)
        #expect(!TestNotificationStatus.sent.isSending)
        #expect(!TestNotificationStatus.failed(message: "No.").isSending)
        #expect(TestNotificationStatus.idle.detail == String(localized: "settings.test_notification_subtitle"))
    }
}
