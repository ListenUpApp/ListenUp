import ListenupContract
import SwiftUI
import Shared

/// Render phase for the notification-prefs screen, flattened from `NotificationPrefsUiState`.
enum NotificationPrefsPhase {
    case loading
    case ready([NotificationPrefRowModel])
    case error(String)

    /// Whether the switches are there for a search result to land on.
    var settingContent: SettingPageContent {
        if case .ready = self { .ready } else { .loading }
    }
}

/// One registry type's resolved preference, native — the bridged DTOs never reach a `ForEach`.
/// Display-name selection happens HERE: an unknown type key yields nil and the row is filtered
/// (mirrors Android — a newer server's types wait for the client update; there is nothing to
/// toggle blind).
struct NotificationPrefRowModel: Identifiable, Equatable {
    let type: String
    let displayName: String
    let inApp: Bool
    let push: Bool
    let pushEligible: Bool

    var id: String { type }

    init?(from dto: NotificationPreferenceDto) {
        guard let name = Self.displayName(for: dto.type) else { return nil }
        type = dto.type
        displayName = name
        inApp = dto.preference.inApp
        push = dto.preference.push
        pushEligible = dto.pushEligible
    }

    /// The setting Search in Settings knows this type as. Nil only for a type without a name here, which has no row.
    var setting: SettingId? {
        switch type {
        case "campfire_invite": .notifyCampfireInvites
        case "registration_decision": .notifyRegistrationDecisions
        case "registration_approval": .notifyPendingRegistrations
        case "hardcover_reconnect": .notifyHardcoverConnection
        case "hardcover_api_token_unusable": .notifyHardcoverApiToken
        default: nil
        }
    }

    /// The known registry types, hard-coded: `String(localized:)` cannot signal a missing key at
    /// runtime (it echoes the key), so unknown-type filtering needs an explicit switch.
    private static func displayName(for type: String) -> String? {
        switch type {
        case "campfire_invite": String(localized: "notifications.type_campfire_invite")
        case "registration_decision": String(localized: "notifications.type_registration_decision")
        case "registration_approval": String(localized: "notifications.type_registration_approval")
        case "hardcover_reconnect": String(localized: "notifications.type_hardcover_reconnect")
        case "hardcover_api_token_unusable": String(localized: "notifications.type_hardcover_api_token_unusable")
        default: nil
        }
    }
}

/// Observes `NotificationPrefsViewModel`, flattening its state into a native phase and forwarding
/// toggle writes. The ViewModel applies toggles optimistically and reverts on server refusal, so
/// there is no rollback here.
///
/// There is deliberately NO in-flight guard on the toggles: the preference write is idempotent and
/// last-write-wins, so a rapid double-flip is harmless — the optimistic state already gives
/// immediate feedback, and the server converges on the final value. Mirrors `DevicesObserver`.
@Observable
final class NotificationPrefsObserver {
    private(set) var phase: NotificationPrefsPhase = .loading

    private let viewModel: NotificationPrefsViewModel
    private let bridge = FlowBridge()

    init(viewModel: NotificationPrefsViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    func refresh() { viewModel.refresh() }

    func setInApp(type: String, isOn: Bool) {
        guard let row = row(type) else { return }
        viewModel.setPreference(type: type, preference: NotificationPreference(inApp: isOn, push: row.push))
    }

    func setPush(type: String, isOn: Bool) {
        guard let row = row(type) else { return }
        viewModel.setPreference(type: type, preference: NotificationPreference(inApp: row.inApp, push: isOn))
    }

    // MARK: - State mapping

    private func apply(_ state: NotificationPrefsUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .data(let dataType):
            let data = dataType.value
            phase = .ready(data.prefs.compactMap { NotificationPrefRowModel(from: $0) })
        case .error(let errorType):
            let error = errorType.value
            phase = .error(error.error.message)
        }
    }

    private func row(_ type: String) -> NotificationPrefRowModel? {
        guard case .ready(let rows) = phase else { return nil }
        return rows.first { $0.type == type }
    }
}
