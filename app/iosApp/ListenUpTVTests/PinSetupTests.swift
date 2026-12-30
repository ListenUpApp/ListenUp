import Testing
@testable import ListenUpTV

@Suite("A PIN made on the television")
struct PinSetupTests {
    @Test(arguments: [
        PinSetupValue.saved(isNew: true),
        // They made one on their phone while they were typing here.
        .enterCurrentPin(isOnline: true, isChecking: false, problem: nil)
    ])
    func isDoneOnceTheyHaveOne(state: PinSetupValue) {
        #expect(state.hasPin == true)
    }

    @Test func leavingGoesBackToThePhone() {
        #expect(PinSetupValue.closed.hasPin == false)
    }

    @Test(arguments: [
        PinSetupValue.starting,
        .enterPassword(.init(firstName: "Ada", reason: .noPinYet)),
        .choosePin(isSecondTime: true, isSaving: true, problem: nil)
    ])
    func aStepIsNotTheEnd(state: PinSetupValue) {
        #expect(state.hasPin == nil)
    }
}
