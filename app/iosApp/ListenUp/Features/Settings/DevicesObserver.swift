import ListenupContract
import SwiftUI
import Shared

/// The render phase for the Devices screen, flattened from `DevicesUiState`.
enum DevicesPhase {
    case loading
    case ready(devices: [DeviceRowModel], signingOut: Set<String>, signingOutOthers: Bool)
    case error(String)

    /// Whether the list is there for a search result to land on.
    var settingContent: SettingPageContent {
        if case .ready = self { .ready } else { .loading }
    }
}

/// A native snapshot of one signed-in device. The Kotlin `DeviceRow` is mapped here, at the observer
/// boundary, so the Devices `List` diffs Swift values instead of re-reading bridged properties on
/// every pass (rule 8).
struct DeviceRowModel: Identifiable, Equatable {
    let sessionId: String
    let displayName: String
    /// "iOS 17.2 · ListenUp 1.0.0", or empty.
    let secondary: String
    let lastUsedAtMs: Int64
    let isCurrent: Bool
    /// What kind of device signed in, decided once in shared code so every platform draws the same one.
    let glyph: DeviceGlyph

    var id: String { sessionId }

    /// The SF Symbol this device is drawn with.
    var symbolName: String { Self.symbolName(for: glyph) }

    init(
        sessionId: String,
        displayName: String,
        secondary: String,
        lastUsedAtMs: Int64,
        isCurrent: Bool,
        glyph: DeviceGlyph
    ) {
        self.sessionId = sessionId
        self.displayName = displayName
        self.secondary = secondary
        self.lastUsedAtMs = lastUsedAtMs
        self.isCurrent = isCurrent
        self.glyph = glyph
    }

    /// The SF Symbol for a kind of device. Exhaustive, so a glyph added in shared code cannot be forgotten.
    static func symbolName(for glyph: DeviceGlyph) -> String {
        switch glyph {
        case .Phone: "iphone.gen3"
        case .Tablet: "ipad"
        case .Computer: "laptopcomputer"
        case .Browser: "globe"
        case .Tv: "tv"
        case .Watch: "applewatch"
        case .Car: "car"
        case .Headset: "visionpro"
        case .Cast: "airplayvideo"
        case .Speaker: "hifispeaker"
        case .Unknown: "ipad.and.iphone"
        }
    }

    /// Reads each bridged property once.
    init(_ row: DeviceRow) {
        self.init(
            sessionId: row.sessionId,
            displayName: row.displayName,
            secondary: row.secondary,
            lastUsedAtMs: row.lastUsedAt,
            isCurrent: row.isCurrent,
            glyph: row.glyph
        )
    }
}

/// Observes `DevicesViewModel`, flattening `DevicesUiState` into flat `@Observable`
/// properties the SwiftUI Devices screen binds to. Mirrors `FacetBooksObserver`.
@Observable
final class DevicesObserver {
    // MARK: - State

    private(set) var phase: DevicesPhase = .loading
    /// Whether another device can be signed in from here with a code.
    private(set) var signIn = OptionAvailability.serverUnknown

    // MARK: - Dependencies

    private let viewModel: DevicesViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: DevicesViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.signInAvailability) { [weak self] in self?.signIn = OptionAvailability($0) }
    }

    // MARK: - Actions

    func retry() { viewModel.retry() }

    /// Looks for a device that was just signed in, which joins the list a moment later.
    func deviceApproved() { viewModel.deviceApproved() }

    func revokeDevice(_ sessionId: String) { viewModel.revokeDevice(sessionId: sessionId) }

    /// Signs out every device except this one, which stays signed in; the list then re-fetches.
    func signOutOtherDevices() { viewModel.signOutOtherDevices() }

    // MARK: - State mapping

    private func apply(_ state: DevicesUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .ready(let readyType):
            let ready = readyType.value
            let devices = ready.devices.map(DeviceRowModel.init)
            // The Kotlin Set<String> arrives as a bridged Kotlin set, not a Swift Set;
            // map through String(describing:) to produce a Swift-native Set<String>.
            let signingOut = Set(ready.signingOut.map { String(describing: $0) })
            phase = .ready(devices: devices, signingOut: signingOut, signingOutOthers: ready.signingOutOthers)
        case .error(let errorStateType):
            let errorState = errorStateType.value
            phase = .error(errorState.error.message)
        }
    }
}
