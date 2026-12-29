import Foundation
@preconcurrency import Shared

/// How somebody listens, and what this television is connected to.
struct TelevisionSettings: Equatable {
    var skipBack = 10
    var skipForward = 30
    var speed: Float = 1
    /// In minutes, or nil for no timer.
    var sleep: Int?
    /// Whether the server can keep that they want none.
    var canTurnSleepOff = true
    var rewindsOnResume = true
    var server: String?
    var app = ""

    /// Off, then the lengths. An older server can't keep Off, so there it stays only where it is what they have.
    static func sleepChoices(_ choices: [Int?], current: Int?, canTurnOff: Bool) -> [Int?] {
        choices.filter { $0 != nil || canTurnOff || current == nil }
    }

    /// "Home · 0.21.4", or whichever of the two is known.
    static func server(name: String?, version: String?) -> String? {
        let known = [name, version].compactMap(\.self).filter { !$0.isEmpty }
        return known.isEmpty ? nil : known.joined(separator: " · ")
    }

    /// "10 Seconds", "1 Minute", "90 Seconds"
    static func length(ofSkip seconds: Int) -> String {
        guard seconds % 60 != 0 else { return SleepTimerOption.formatDuration(seconds / 60).titleStyled }
        return String(localized: .historySpokenSeconds(Int32(seconds))).titleStyled
    }

    static func length(ofSleep minutes: Int?) -> String {
        minutes.map { SleepTimerOption.formatDuration($0).titleStyled } ?? String(localized: "tv.off")
    }
}

/// The few settings of the shared `SettingsViewModel` that matter to whoever listens in front of a television.
@Observable
final class TelevisionSettingsObserver {
    private(set) var settings = TelevisionSettings()

    private let viewModel: SettingsViewModel
    private let bridge = FlowBridge()

    init(viewModel: SettingsViewModel = KoinHelper.shared.getSettingsViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] state in
            let next = TelevisionSettings(state)
            if next != self?.settings { self?.settings = next }
        }
    }

    // One it already has is not sent again: a menu says what was chosen even where nothing changed.

    func setSkipBack(_ seconds: Int) {
        if seconds != settings.skipBack { viewModel.setDefaultSkipBackwardSec(seconds: Int32(seconds)) }
    }

    func setSkipForward(_ seconds: Int) {
        if seconds != settings.skipForward { viewModel.setDefaultSkipForwardSec(seconds: Int32(seconds)) }
    }

    func setSpeed(_ speed: Float) {
        if speed != settings.speed { viewModel.setDefaultPlaybackSpeed(speed: speed) }
    }

    func setSleep(_ minutes: Int?) {
        if minutes != settings.sleep { viewModel.setDefaultSleepTimerMin(minutes: minutes.map { Int32($0) }) }
    }

    func setRewindsOnResume(_ isOn: Bool) { viewModel.setAutoRewindEnabled(enabled: isOn) }

    var skipBackChoices: [Int] {
        PlaybackPresets.shared.skipBackwardChoicesIncluding(current: Int32(settings.skipBack)).map { Int($0) }
    }

    var skipForwardChoices: [Int] {
        PlaybackPresets.shared.skipForwardChoicesIncluding(current: Int32(settings.skipForward)).map { Int($0) }
    }

    var speedChoices: [Float] { PlaybackRates.options(including: settings.speed) }

    var sleepChoices: [Int?] {
        TelevisionSettings.sleepChoices(
            SleepTimerChoices.shared.defaultChoicesIncluding(current: settings.sleep.map { Int32($0) })
                .map { $0.map { Int($0) } },
            current: settings.sleep, canTurnOff: settings.canTurnSleepOff
        )
    }
}

// MARK: - From the shared types

private extension TelevisionSettings {
    init(_ state: SettingsUiState) {
        let canTurnSleepOff = if case .available = state.sleepTimerOffAvailability.sealedType() { true } else { false }
        self.init(
            skipBack: Int(state.defaultSkipBackwardSec), skipForward: Int(state.defaultSkipForwardSec),
            speed: state.defaultPlaybackSpeed, sleep: state.defaultSleepTimerMin.map { Int($0) },
            canTurnSleepOff: canTurnSleepOff, rewindsOnResume: state.autoRewindEnabled,
            server: Self.server(name: state.serverName, version: state.serverVersion), app: state.appVersion
        )
    }
}
