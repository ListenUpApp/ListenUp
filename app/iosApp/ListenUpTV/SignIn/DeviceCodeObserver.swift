import Foundation
import ListenupContract
@preconcurrency import Shared

/// What a television shows while it waits to be signed in from a phone.
enum DeviceCodePage: Equatable {
    case gettingCode
    /// `code` as it is typed: `K7QF-2M9X`. `link` is what the picture holds.
    case code(String, link: String)
    /// The server can't be reached. The television goes on trying.
    case unreachable
    /// The server has asked it to wait.
    case toldToWait
    /// Somebody said no.
    case declined
    /// The server is too old for this: the password is the only way.
    case notSupported
    case signedIn(firstName: String)

    init(_ state: DeviceCodeUiState) {
        self = switch state.sealedType() {
        case .gettingCode: .gettingCode
        case .showing(let showing):
            showing.value.isOffline ? .unreachable : .code(showing.value.code, link: showing.value.link)
        case .declined: .declined
        case .cantGetCode(let failed): failed.value.error is AuthErrorRateLimited ? .toldToWait : .unreachable
        case .notSupported: .notSupported
        case .signedIn(let person): .signedIn(firstName: person.value.firstName)
        }
    }
}

/// Watches the shared `DeviceCodeViewModel`, which keeps a code ready and collects the sign-in once it is approved.
@Observable
final class DeviceCodeObserver {
    private(set) var page: DeviceCodePage = .gettingCode
    private(set) var serverName: String?

    private let viewModel: DeviceCodeViewModel
    private let bridge = FlowBridge()

    init(viewModel: DeviceCodeViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.page = DeviceCodePage($0) }
    }

    func newCode() { viewModel.newCode() }

    func readServerName() async {
        serverName = try? await KoinHelper.shared.getInstanceRepository().getServerInfoOrNull(forceRefresh: false)?.name
    }
}
