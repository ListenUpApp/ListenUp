import Foundation
@preconcurrency import Shared

/// Follows the shared `DeviceScreens`: what the app shows while nobody's library is open.
@Observable
final class DeviceScreensObserver {
    private(set) var screen: DeviceScreenValue

    private let screens: DeviceScreens
    private let bridge = FlowBridge()

    init(screens: DeviceScreens = IosProfiles.shared.screens) {
        self.screens = screens
        screen = DeviceScreenValue(screens.screen.value)
        bridge.bind(screens.screen) { [weak self] screen in self?.screen = DeviceScreenValue(screen) }
    }

    var people: PeopleActions {
        PeopleActions(
            choose: { [screens] in screens.choose(id: $0) },
            add: { [screens] in screens.addSomeone(withNewAccount: $0) },
            askToRemove: { [screens] in screens.askToRemove(id: $0) },
            yes: { [screens] in screens.answerYes() },
            no: { [screens] in screens.answerNo() },
            noticeShown: { [screens] in screens.noticeShown() }
        )
    }

    func enterPin(_ pin: String) { screens.enterPin(pin: pin) }
    func tryPinAgain() { screens.tryPinAgain() }
    func forgotPin() { screens.forgotPin() }
    func forgotPin(of id: String) { screens.forgotPinOf(id: id) }
    func enterPassword(_ password: String) { screens.enterPassword(password: password) }
    func forgotPassword() { screens.forgotPassword() }
    func passwordReset() { screens.passwordReset() }
    func signedIn() { screens.signedIn() }
    func choosePin(_ pin: String) { screens.choosePin(pin: pin) }
    func stopAdding() { screens.stopAdding() }
    func keepAdding() { screens.keepAdding() }
    func back() { _ = screens.back() }
}

/// What the list of people can do.
struct PeopleActions {
    var choose: (_ id: String) -> Void = { _ in }
    var add: (_ withNewAccount: Bool) -> Void = { _ in }
    var askToRemove: (_ id: String) -> Void = { _ in }
    var yes: () -> Void = {}
    var no: () -> Void = {}
    var noticeShown: () -> Void = {}
}
