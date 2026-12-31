import Foundation
@preconcurrency import Shared

/// What someone is offered about their own PIN.
enum PinOfferValue: Equatable {
    /// Their server knows no PINs, so nothing about profiles shows.
    case nothing
    case add, change
}

/// Where someone is in setting their PIN, from inside their own library.
enum PinSetupValue: Equatable {
    case closed, starting
    case enterPassword(PasswordStep)
    case resetPassword(email: String)
    case enterCurrentPin(isOnline: Bool, isChecking: Bool, problem: PinProblemValue?)
    case choosePin(isSecondTime: Bool, isSaving: Bool, problem: NewPinProblemValue?)
    case handOver, readyToAdd
    case saved(isNew: Bool)

    struct PasswordStep: Equatable {
        var firstName: String
        var reason: PasswordReasonValue
        var isOnline = true
        var isSaving = false
        var problem: PasswordProblemValue?
    }
}

/// Follows the shared `PinSetupViewModel`.
@Observable
final class PinSetupObserver {
    private(set) var offer = PinOfferValue.nothing
    private(set) var state = PinSetupValue.closed

    private let viewModel: PinSetupViewModel
    private let bridge = FlowBridge.endingWithProfile()

    init(viewModel: PinSetupViewModel = KoinHelper.shared.getPinSetupViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.offer) { [weak self] in self?.offer = PinOfferValue($0) }
        bridge.bind(viewModel.state) { [weak self] in self?.state = PinSetupValue($0) }
    }

    func start(addingSomeone: Bool) { viewModel.start(goal: addingSomeone ? .addSomeone : .ownPin) }
    func handOver() { viewModel.handOver() }
    func close() { viewModel.close() }
    func back() { viewModel.back() }
    func enterPassword(_ password: String) { viewModel.enterPassword(typed: password) }
    func enterCurrentPin(_ pin: String) { viewModel.enterCurrentPin(pin: pin) }
    func forgotPin() { viewModel.forgotPin() }
    func forgotPassword() { viewModel.forgotPassword() }
    func passwordReset() { viewModel.passwordReset() }
    func choosePin(_ pin: String) { viewModel.choosePin(pin: pin) }
}

extension PinOfferValue {
    init(_ offer: any PinOffer) {
        self = switch offer.sealedType() {
        case .none: .nothing
        case .add: .add
        case .change: .change
        }
    }
}

extension PinSetupValue {
    init(_ state: any PinSetupUiState) {
        self = switch state.sealedType() {
        case .closed: .closed
        case .starting: .starting
        case .enterPassword(let type):
            .enterPassword(PasswordStep(
                firstName: type.value.firstName, reason: PasswordReasonValue(type.value.reason),
                isOnline: type.value.isOnline, isSaving: type.value.isSaving,
                problem: type.value.problem.map { PasswordProblemValue($0) }
            ))
        case .resetPassword(let type): .resetPassword(email: type.value.email)
        case .enterCurrentPin(let type):
            .enterCurrentPin(
                isOnline: type.value.isOnline, isChecking: type.value.isChecking,
                problem: type.value.problem.map { PinProblemValue($0) }
            )
        case .choosePin(let type):
            .choosePin(
                isSecondTime: type.value.isSecondTime, isSaving: type.value.isSaving,
                problem: type.value.problem.map { NewPinProblemValue($0) }
            )
        case .handOver: .handOver
        case .readyToAdd: .readyToAdd
        case .saved(let type): .saved(isNew: type.value.isNew)
        }
    }
}
