import SwiftUI
import Testing
@testable import ListenUp

/// What each screen outside a library says and offers, read back as VoiceOver would find it.
@Suite("Profile screens")
struct ProfileScreensTests {
    private let ines = ProfileFaceValue(id: "a", name: "Ines Varga", firstName: "Ines", userId: "u1")
    private let theo = ProfileFaceValue(id: "b", name: "Theo Marsh", firstName: "Theo", userId: "u2", needsSignIn: true)

    private final class Calls {
        var made: [String] = []
        var actions: PeopleActions {
            PeopleActions(
                choose: { [self] in made.append("choose \($0)") }, add: { [self] in made.append("add \($0)") },
                askToRemove: { [self] in made.append("remove \($0)") }, yes: { [self] in made.append("yes") },
                no: { [self] in made.append("no") }, noticeShown: { [self] in made.append("shown") }
            )
        }
    }

    private func host(_ people: PeopleValue, _ calls: Calls = Calls()) async -> HostedView {
        await HostedView(NavigationStack { PeopleView(people: people, actions: calls.actions) })
    }

    // MARK: - Who's listening

    @Test func everyoneIsThereAndSomeoneCanBeAdded() async {
        let calls = Calls()
        let view = await host(PeopleValue(faces: [ines, theo]), calls)

        #expect(view.stop(labelled: "Theo Marsh, Sign in again") != nil, "\(view.tree)")
        #expect(view.stop(labelled: "Create a New Account") == nil)
        view.activate(labelled: "Ines Varga")
        view.activate(labelled: "Add Profile")

        #expect(calls.made == ["choose a", "add false"])
    }

    @Test func aServerThatTakesNewAccountsOffersOne() async {
        let calls = Calls()
        let view = await host(PeopleValue(faces: [ines], offersNewAccount: true), calls)
        view.activate(labelled: "Create a New Account")
        #expect(calls.made == ["add true"], "\(view.tree)")
    }

    @Test func managingRemovesInsteadOfOpening() async {
        let calls = Calls()
        let view = await host(PeopleValue(faces: [ines, theo]), calls)
        view.activate(labelled: "Manage Profiles")
        await view.settle()

        #expect(view.stop(labelled: "Add Profile") == nil, "\(view.tree)")
        view.activate(labelled: "Remove Ines Varga")

        #expect(calls.made == ["remove a"])
    }

    @Test func aNoticeIsOnTheList() async {
        let view = await host(PeopleValue(faces: [ines], notice: .couldNotOpen("Theo")))
        let text = PeopleNoticeValue.couldNotOpen("Theo").text
        #expect(!view.stops(labelContaining: text).isEmpty, "\(view.tree)")
    }

    /// The question comes down with its answer, and stays down while the removal runs.
    @Test func aRemovalUnderWayAsksNothing() {
        #expect(PeopleQuestionValue.remove(ines, losesChanges: false, isRemoving: false).isAsked)
        #expect(!PeopleQuestionValue.remove(ines, losesChanges: false, isRemoving: true).isAsked)
        #expect(PeopleQuestionValue.signInAgain(ines).isAsked)
    }

    @Test func twoPeopleWithOneFirstNameAreAskedAboutByFullName() {
        #expect(ines.questionName == "Ines")
        var other = ines
        other.email = "ines@example.com"
        #expect(other.questionName == "Ines Varga")
        #expect(ProfileFaceValue(id: "c", name: "", firstName: "", userId: "").questionName == "Unnamed profile")
    }

    // MARK: - PIN

    private func enterPin(_ value: EnterPinValue) async -> HostedView {
        await HostedView(NavigationStack {
            EnterPinView(pin: value, onPin: { _ in }, onForgot: {}, onTryAgain: {}, onBack: {})
        })
    }

    @Test func aWrongPinSaysHowManyTriesAreLeft() async {
        let view = await enterPin(EnterPinValue(face: ines, problem: .wrong(triesLeft: 2, isOffline: false)))
        #expect(!view.stops(labelContaining: "2").isEmpty, "\(view.tree)")
        #expect(!view.stops(labelContaining: "Forgot").isEmpty, "\(view.tree)")
        #expect(view.stop(labelled: "Back") != nil, "\(view.tree)")
    }

    /// Nobody has forgotten anything: the device can't read its PINs just now.
    @Test func aPinThatCantBeCheckedOffersAnotherTryInsteadOfAKeypad() async {
        let view = await enterPin(EnterPinValue(face: ines, problem: .cantCheck))
        #expect(view.stop(labelled: "Try Again") != nil, "\(view.tree)")
        #expect(view.stops(labelContaining: "Forgot").isEmpty, "\(view.tree)")
    }

    // MARK: - Password

    @Test func offlineThereIsNoPasswordToType() async {
        for reason in [PasswordReasonValue.forgotPin, .tooManyTries, .noPinYet] {
            let value = EnterPasswordValue(face: ines, reason: reason, isOnline: false)
            let view = await HostedView(NavigationStack {
                EnterPasswordView(password: value, onPassword: { _ in }, onForgotPassword: {}, onBack: {})
            })
            #expect(view.stop(labelled: "Continue") == nil, "\(view.tree)")
            #expect(view.stops(labelContaining: "Forgot").isEmpty, "\(view.tree)")
            #expect(!view.stops(labelContaining: "Back to").isEmpty, "\(view.tree)")
        }
    }

    @Test func aLockedProfileSaysHowElseToGetInAndAForgottenPasswordCanBeReset() async {
        var isForgotten = false
        let value = EnterPasswordValue(face: ines, reason: .tooManyTries)
        let view = await HostedView(NavigationStack {
            EnterPasswordView(
                password: value, onPassword: { _ in }, onForgotPassword: { isForgotten = true }, onBack: {}
            )
        })
        #expect(!view.stops(labelContaining: "on another device").isEmpty, "\(view.tree)")
        #expect(view.activate(labelled: "Forgot password?") || view.activate(labelled: "Forgot Password?"))
        #expect(isForgotten)
    }

    @Test func aPinChangedElsewhereIsAskedForAsSuch() async {
        let view = await enterPin(EnterPinValue(face: ines, isNewPin: true))
        #expect(!view.stops(labelContaining: "was changed on another device").isEmpty, "\(view.tree)")
    }

    // MARK: - Adding someone

    @Test func handingOverNamesBothWaysOn() async {
        var isHandedOver = false
        let actions = PinSetupActions(handOver: { isHandedOver = true })
        let view = await HostedView(NavigationStack {
            PinSetupSteps(state: .handOver, face: ines, isAddingSomeone: true, actions: actions)
        })
        #expect(view.stop(labelled: "Not Now") != nil, "\(view.tree)")
        #expect(view.activate(labelled: "I’m the New Person"), "\(view.tree)")
        #expect(isHandedOver)
    }

    /// Everything stays reachable at the largest text size.
    @Test func theKeypadScreenScrollsAtTheLargestText() async {
        let view = await HostedView(
            NavigationStack {
                EnterPinView(
                    pin: EnterPinValue(face: theo, problem: .wrong(triesLeft: 1, isOffline: true)),
                    onPin: { _ in }, onForgot: {}, onTryAgain: {}, onBack: {}
                )
            },
            size: CGSize(width: 375, height: 667), dynamicTypeSize: .accessibility5
        )
        #expect(view.scrollsVertically)
        #expect(!view.stops(labelContaining: "Forgot").isEmpty, "\(view.tree)")
    }
}
