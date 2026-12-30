import Foundation
import ListenupContract
import Shared

/// A discovered server, flattened for SwiftUI display.
struct DiscoveredServerItem: Identifiable, Equatable {
    let id: String
    let name: String
    let host: String
    let port: Int
    let version: String
    let isOnline: Bool

    var hostPort: String { "\(host):\(port)" }
}

/// Remembers that something covered the app while it was looking for servers: Apple's Local Network prompt,
/// or another app. Nothing can answer until the prompt is, so what such a search finds out doesn't count.
struct SearchCover: Equatable {
    private(set) var isOverSearch = false

    mutating func appWasCovered(whileSearching isSearching: Bool) {
        // Going to the background reports twice, and the second time changes nothing.
        if isSearching { isOverSearch = true }
    }

    /// Whether the search has to be taken up again. True once for each cover.
    mutating func appWasUncovered() -> Bool {
        defer { isOverSearch = false }
        return isOverSearch
    }
}

/// Observes `ServerSelectViewModel` — the sealed `ServerSelectUiState` plus a
/// navigation-events flow — flattening both into SwiftUI-native state. Thin over `FlowBridge`.
@Observable
final class ServerSelectViewModelWrapper {
    private(set) var servers: [DiscoveredServerItem] = []
    private(set) var isDiscovering: Bool = true
    /// True once a search has ended with no server at all. Never while Local Network access is refused:
    /// nobody looked.
    private(set) var foundNothing = false
    private(set) var selectedServerId: String?
    private(set) var isConnecting: Bool = false
    private(set) var error: String?
    /// The action that can fix the current failure, when there is one.
    private(set) var recovery: ConnectRecovery?

    /// True while Local Network access is known to be off (Bonjour refused the browse, or a
    /// selected server was blocked by it).
    var isLocalNetworkDenied: Bool { recovery == .openSettings }

    /// Navigation callbacks — set by the view.
    var onServerActivated: (() -> Void)?
    var onManualEntryRequested: (() -> Void)?

    /// Whether something stood over the app while it searched.
    private var cover = SearchCover()

    private let viewModel: ServerSelectViewModel
    private let bridge = FlowBridge()
    /// Kept so `selectServer` can hand the matching KMP value back to `onEvent`.
    private var kotlinServers: [ServerWithStatus] = []

    /// Whether there is a server to go back to with `turnBack`.
    let canTurnBack: Bool

    init(viewModel: ServerSelectViewModel) {
        self.viewModel = viewModel
        canTurnBack = viewModel.canTurnBack
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.navigationEvents) { [weak self] in self?.applyNavigation($0) }
    }

    // MARK: - Actions

    func selectServer(_ server: DiscoveredServerItem) {
        guard let match = kotlinServers.first(where: { $0.server.id == server.id }) else { return }
        viewModel.onEvent(event: ServerSelectUiEventServerSelected(server: match))
    }

    /// Stays on the server this device has.
    func turnBack() {
        viewModel.onEvent(event: ServerSelectUiEventBackClicked.shared)
    }

    func refresh() {
        // A rescan is a fresh attempt: drop the last failure so it can't outlive the new browse.
        if error != nil { dismissError() }
        viewModel.onEvent(event: ServerSelectUiEventRefreshClicked.shared)
    }

    /// Called whenever the app stops or starts being what the person is working with. Apple's Local Network
    /// prompt stops it, and starts it again once answered.
    func appChanged(isActive: Bool) {
        if !isActive {
            cover.appWasCovered(whileSearching: isDiscovering && servers.isEmpty)
        } else if cover.appWasUncovered(), servers.isEmpty, !isLocalNetworkDenied {
            startDiscovery()
        } else {
            retryAfterLocalNetworkGrant()
        }
    }

    /// If Local Network access blocked the last
    /// browse or activation, tell the shared ViewModel access may be back; it restarts discovery
    /// and re-runs whatever was blocked. A still-denied retry fails the same way again.
    private func retryAfterLocalNetworkGrant() {
        guard isLocalNetworkDenied else { return }
        viewModel.onEvent(event: ServerSelectUiEventLocalNetworkPermissionGranted.shared)
    }

    func dismissError() {
        viewModel.onEvent(event: ServerSelectUiEventErrorDismissed.shared)
    }

    func requestManualEntry() {
        viewModel.onEvent(event: ServerSelectUiEventManualEntryClicked.shared)
    }

    /// Kick off mDNS discovery. The shared `ServerSelectViewModel` does not auto-start
    /// discovery — it waits for the UI to signal local-network access (mirroring the
    /// Android `RequestLocalNetworkPermission` flow). iOS has no pre-flight permission
    /// API, so starting the Bonjour browse is what surfaces the system's "find devices on
    /// your local network" prompt; we therefore fire the granted event on appear.
    func startDiscovery() {
        viewModel.onEvent(event: ServerSelectUiEventLocalNetworkPermissionGranted.shared)
    }

    // MARK: - State mapping

    private func apply(_ state: ServerSelectUiState) {
        kotlinServers = Array(state.servers)
        servers = kotlinServers.map { item in
            let (host, port) = Self.parseHostPort(item.server.localUrl)
            return DiscoveredServerItem(
                id: item.server.id,
                name: item.server.name,
                host: host,
                port: port,
                version: item.server.serverVersion,
                isOnline: item.isOnline
            )
        }
        let isEmptyHanded = Self.foundNothing(in: state)
        foundNothing = isEmptyHanded && !cover.isOverSearch
        switch state.sealedType() {
        case .discovering:
            isDiscovering = true; isConnecting = false; selectedServerId = nil; error = nil; recovery = nil
        case .ready:
            // A search that ended under a prompt is taken up again after it, so it counts as still going on.
            isDiscovering = isEmptyHanded && cover.isOverSearch
            isConnecting = false; selectedServerId = nil; error = nil; recovery = nil
        case .connecting(let sType):
            let s = sType.value
            isDiscovering = false; isConnecting = true; selectedServerId = s.selectedServerId
            error = nil; recovery = nil
        case .error(let sType):
            let s = sType.value
            isDiscovering = false; isConnecting = false
            selectedServerId = s.selectedServerId; error = s.error.message
            recovery = ServerConnectViewModelWrapper.recovery(for: s.error)
        }
    }

    static func foundNothing(in state: ServerSelectUiState) -> Bool {
        if case .ready(let ready) = state.sealedType() { ready.value.foundNothing } else { false }
    }

    private func applyNavigation(_ event: ServerSelectViewModel.NavigationEvent) {
        switch event.sealedType() {
        case .serverActivated:
            onServerActivated?()
        case .goToManualEntry:
            onManualEntryRequested?()
        }
    }

    /// Parse `host` and `port` from a URL like `http://192.168.1.100:8080`.
    private static func parseHostPort(_ urlString: String?) -> (String, Int) {
        guard let urlString, let url = URL(string: urlString) else { return ("unknown", 0) }
        return (url.host ?? "unknown", url.port ?? 8080)
    }
}
