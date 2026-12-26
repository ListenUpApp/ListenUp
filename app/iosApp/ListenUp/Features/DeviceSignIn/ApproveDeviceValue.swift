import SwiftUI
@preconcurrency import Shared

/// A code read from another device's screen, as its link carries it.
struct DeviceCodeLink: Equatable {
    let code: String
    /// The server the code is for, and what it calls itself; nil when the link doesn't say.
    var serverID: String?
    var serverName: String?
}

/// `ApproveDeviceUiState` as a native value: where someone is in signing another device in from this one.
enum ApproveDeviceValue: Equatable {
    case enterCode(isChecking: Bool, problem: DeviceCodeProblem?)
    case lookingUp(problem: DeviceCodeProblem?)
    case asking(DeviceQuestionValue)
    case pinNeeded(deviceName: String?, person: ProfileFaceValue)
    case otherServer(theirs: String?, ours: String?)
    case approved(deviceName: String?)
    case declined

    /// Which step it is, whatever it says.
    var step: Int {
        switch self {
        case .enterCode: 0
        case .lookingUp: 1
        case .asking: 2
        case .pinNeeded: 3
        case .otherServer: 4
        case .approved: 5
        case .declined: 6
        }
    }

    /// Whether an answer is on its way, which closing the sheet would leave unheard.
    var isAnswering: Bool {
        if case .asking(let question) = self { question.isAnswering } else { false }
    }
}

/// Whether to sign one device in.
struct DeviceQuestionValue: Equatable {
    /// What the device calls itself; nil when it doesn't say.
    var deviceName: String?
    /// What kind of device it is, "Android TV"; nil when it doesn't say.
    var kind: String?
    /// What a sentence can call it while it has no name; nil when only "this device" will do.
    var unnamedAs: String?
    var glyph: DeviceGlyph
    var person: ProfileFaceValue
    var serverName: String?
    /// As the other device shows it, to compare.
    var code: String
    var isAnswering = false
    var problem: DeviceCodeProblem?

    var title: String {
        if let deviceName { return String(localized: .deviceSignInQuestion(deviceName, person.firstName)) }
        if let unnamedAs { return String(localized: .deviceSignInQuestionUnnamed(unnamedAs, person.firstName)) }
        return String(localized: .deviceSignInQuestionUnknown(person.firstName))
    }

    var cardTitle: String { deviceName ?? kind ?? String(localized: "device_sign_in.unknown_device") }

    var cardDetail: String? {
        deviceName == nil ? String(localized: "device_sign_in.no_name") : kind
    }
}

extension ApproveDeviceValue {
    init(_ state: any ApproveDeviceUiState) {
        switch state.sealedType() {
        case .enterCode(let type):
            self = .enterCode(isChecking: type.value.isChecking, problem: type.value.problem)
        case .lookingUp(let type):
            self = .lookingUp(problem: type.value.problem)
        case .asking(let type):
            let asking = type.value
            let device = asking.device
            self = .asking(DeviceQuestionValue(
                deviceName: device.name, kind: device.kind, unnamedAs: device.unnamedAs, glyph: device.glyph,
                person: ProfileFaceValue(
                    id: asking.personId, name: asking.personName, firstName: asking.firstName, userId: asking.personId
                ),
                serverName: asking.serverName, code: asking.code, isAnswering: asking.isAnswering,
                problem: asking.problem
            ))
        case .pinNeeded(let type):
            let needed = type.value
            self = .pinNeeded(
                deviceName: needed.device.name,
                person: ProfileFaceValue(
                    id: needed.personId, name: needed.personName, firstName: needed.personName, userId: needed.personId
                )
            )
        case .otherServer(let type):
            self = .otherServer(theirs: type.value.theirs, ours: type.value.ours)
        case .approved(let type):
            self = .approved(deviceName: type.value.device.name)
        case .declined:
            self = .declined
        }
    }
}

extension DeviceCodeProblem {
    var systemImage: String {
        switch self {
        case .tooManyTries: "clock"
        case .noServer: "wifi.slash"
        case .notValid, .expired, .other: "exclamationmark.triangle"
        }
    }

    /// For a sheet that is about the problem alone.
    var title: String {
        switch self {
        case .tooManyTries: String(localized: "device_sign_in.too_many_title").titleStyled
        case .noServer: String(localized: "device_sign_in.no_server_title").titleStyled
        case .notValid, .expired, .other: String(localized: "device_sign_in.failed_title").titleStyled
        }
    }

    /// Under `title`.
    var detail: String {
        self == .tooManyTries ? String(localized: "device_sign_in.too_many_text") : text
    }

    /// Beside the thing that failed.
    var text: String {
        switch self {
        case .tooManyTries: String(localized: "device_sign_in.too_many")
        case .noServer: String(localized: "device_sign_in.no_server")
        case .notValid: String(localized: "device_sign_in.code_wrong")
        case .expired: String(localized: "device_sign_in.code_expired")
        case .other: String(localized: "device_sign_in.failed")
        }
    }

    /// Whether the code itself is the problem, so that only another one will do.
    var isTheCode: Bool { self == .notValid || self == .expired }
}

/// Follows the shared `ApproveDeviceViewModel`.
@Observable
final class ApproveDeviceObserver {
    private(set) var state = ApproveDeviceValue.enterCode(isChecking: false, problem: nil)

    private let viewModel: ApproveDeviceViewModel
    private let bridge = FlowBridge.endingWithProfile()

    init(viewModel: ApproveDeviceViewModel = KoinHelper.shared.getApproveDeviceViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.state = ApproveDeviceValue($0) }
    }

    /// Looks up a code that was scanned.
    func open(_ link: DeviceCodeLink) {
        viewModel.open(scanned: link.code, serverId: link.serverID, serverName: link.serverName)
        // The flow reports a moment later, and the sheet must not start on another step.
        state = .lookingUp(problem: nil)
    }

    var actions: ApproveDeviceActions {
        ApproveDeviceActions(
            enterCode: { [viewModel] in viewModel.enterCode(typed: $0) }, retry: { [viewModel] in viewModel.retry() },
            approve: { [viewModel] in viewModel.approve() }, decline: { [viewModel] in viewModel.decline() }
        )
    }
}

/// What the sheet asks for. Closing it answers nothing: only `decline` tells the other device no.
struct ApproveDeviceActions {
    var enterCode: (String) -> Void = { _ in }
    var retry: () -> Void = {}
    var approve: () -> Void = {}
    var decline: () -> Void = {}
}
