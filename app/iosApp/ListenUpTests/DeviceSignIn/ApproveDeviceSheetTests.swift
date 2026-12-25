import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// What the sheet for signing another device in says and offers at each step.
@Suite("Signing another device in")
struct ApproveDeviceSheetTests {
    private static let simon = ProfileFaceValue(id: "u1", name: "Simon Archer", firstName: "Simon", userId: "u1")

    private var question: DeviceQuestionValue {
        DeviceQuestionValue(
            deviceName: "Living Room TV", kind: "Android TV", unnamedAs: "Android TV", glyph: .Tv, person: Self.simon,
            serverName: "Home", code: "K7QF-2M9X"
        )
    }

    private final class Calls {
        var made: [String] = []
        var actions: ApproveDeviceActions {
            ApproveDeviceActions(
                enterCode: { [self] in made.append("code \($0)") }, retry: { [self] in made.append("retry") },
                approve: { [self] in made.append("approve") }, decline: { [self] in made.append("decline") }
            )
        }
    }

    private func host(
        _ state: ApproveDeviceValue, _ calls: Calls = Calls(), size: DynamicTypeSize = .large
    ) async -> HostedView {
        await HostedView(
            ApproveDeviceSheet(state: state, actions: calls.actions) { calls.made.append("close") },
            dynamicTypeSize: size
        )
    }

    private func says(_ view: HostedView, _ words: String) -> Bool { !view.stops(labelContaining: words).isEmpty }

    // MARK: - The question

    @Test func theQuestionNamesTheDeviceThePersonAndTheCode() async {
        let calls = Calls()
        let view = await host(.asking(question), calls)
        defer { view.close() }

        #expect(view.stop(labelled: "Sign in to Living Room TV as Simon?") != nil, "\(view.tree)")
        #expect(says(view, "Android TV"), "\(view.tree)")
        #expect(says(view, "K7QF-2M9X"), "\(view.tree)")
        #expect(says(view, "in front of you"), "\(view.tree)")
        view.activate(labelled: "Sign In")
        view.activate(labelled: "Not Me")
        #expect(calls.made == ["approve", "decline"])
    }

    @Test func aDeviceWithoutANameIsStillAskedAbout() {
        var unnamed = question
        unnamed.deviceName = nil
        #expect(unnamed.title == "Sign in to this Android TV as Simon?")
        #expect(unnamed.cardTitle == "Android TV")
        #expect(unnamed.cardDetail == "It has no name of its own")
        unnamed.unnamedAs = nil
        unnamed.kind = nil
        #expect(unnamed.title == "Sign in to this device as Simon?")
        #expect(unnamed.cardTitle == "Unknown device")
    }

    @Test func whileAnAnswerIsOnItsWayNothingElseCanBeAnswered() async {
        var answering = question
        answering.isAnswering = true
        let calls = Calls()
        let view = await host(.asking(answering), calls)
        defer { view.close() }

        #expect(says(view, "Signing In…"), "\(view.tree)")
        view.activate(labelled: "Not Me")
        #expect(calls.made.isEmpty)
        #expect(ApproveDeviceValue.asking(answering).isAnswering)
    }

    @Test func aProblemWithTheAnswerKeepsTheQuestion() async {
        var failed = question
        failed.problem = .noServer
        let view = await host(.asking(failed))
        defer { view.close() }
        #expect(says(view, "can’t reach your server"), "\(view.tree)")
        #expect(view.stop(labelled: "Sign In") != nil, "\(view.tree)")
    }

    /// The answers stay on screen however large the text is.
    @Test func theAnswersStayAtTheLargestText() async throws {
        let view = await host(.asking(question), size: .accessibility5)
        defer { view.close() }
        #expect(view.scrollsVertically)
        for answer in ["Sign In", "Not Me"] {
            let frame = try #require(view.stop(labelled: answer)?.frame, "\(view.tree)")
            #expect(view.window.bounds.contains(frame), "\(answer) \(frame)")
        }
    }

    // MARK: - The other steps

    @Test func anotherServersCodeSaysNothingWasSent() async {
        let calls = Calls()
        let view = await host(.otherServer(theirs: "Kit", ours: "Home"), calls)
        defer { view.close() }
        #expect(view.stop(labelled: "This code is for Kit") != nil, "\(view.tree)")
        #expect(says(view, "nothing was sent"), "\(view.tree)")
        view.activate(labelled: "Close")
        #expect(calls.made == ["close"])
    }

    @Test func aLookupThatFailedCanBeTriedAgain() async {
        let calls = Calls()
        let view = await host(.lookingUp(problem: .tooManyTries), calls)
        defer { view.close() }
        #expect(view.stop(labelled: "Too Many Tries") != nil, "\(view.tree)")
        view.activate(labelled: "Try Again")
        #expect(calls.made == ["retry"])
    }

    @Test func aPinIsExplainedBeforeItIsMade() async {
        let calls = Calls()
        let view = await host(.pinNeeded(deviceName: "Living Room TV", person: Self.simon), calls)
        defer { view.close() }
        #expect(view.stop(labelled: "First, a PIN for You") != nil, "\(view.tree)")
        #expect(view.stop(labelled: "Make a PIN") != nil, "\(view.tree)")
        view.activate(labelled: "Not Now")
        #expect(calls.made == ["close"])
    }

    @Test func theSheetSaysHowItEndedAndLeaves() async {
        let calls = Calls()
        let view = await host(.approved(deviceName: "Living Room TV"), calls)
        defer { view.close() }
        #expect(view.stop(labelled: "Living Room TV is signed in") != nil, "\(view.tree)")
        try? await Task.sleep(for: .seconds(2.5))
        #expect(calls.made == ["close"])
    }

    // MARK: - Typing

    @Test func aWrongCodeIsSaidWhereItIsTyped() async {
        let calls = Calls()
        let view = await host(.enterCode(isChecking: false, problem: .notValid), calls)
        defer { view.close() }
        #expect(view.stop(labelled: "Code, 8 characters") != nil, "\(view.tree)")
        #expect(says(view, "Check the one on your TV"), "\(view.tree)")
        #expect(view.stop(labelled: "Try Again") == nil, "\(view.tree)")
        view.activate(labelled: "Cancel")
        #expect(calls.made == ["close"])
    }

    @Test func anExpiredScanAsksForTheNewCode() async {
        let view = await host(.enterCode(isChecking: false, problem: .expired))
        defer { view.close() }
        #expect(says(view, "Type the new code here, or scan it."), "\(view.tree)")
    }

    @Test func aProblemThatIsntTheCodesCanBeTriedAgain() async {
        let view = await host(.enterCode(isChecking: false, problem: .noServer))
        defer { view.close() }
        #expect(view.stop(labelled: "Try Again") != nil, "\(view.tree)")
    }

    @Test func whateverIsTypedBecomesEightCapitals() {
        #expect(ReadableCodeField.folded("k7qf-2m9x") == "K7QF2M9X")
        #expect(ReadableCodeField.folded(" K7QF 2M9XYZ") == "K7QF2M9X")
        #expect(ReadableCodeField.folded("é").isEmpty)
    }

    // MARK: - From the shared types

    @Test func theSharedQuestionCrossesWhole() {
        let device = DeviceToApprove(name: "Living Room TV", platform: "Android", deviceType: "tv")
        let asking = ApproveDeviceUiStateAsking(
            device: device, personId: "u1", personName: "Simon Archer", serverName: "Home", code: "K7QF-2M9X",
            isAnswering: false, problem: .noServer
        )
        var expected = question
        expected.problem = .noServer
        #expect(ApproveDeviceValue(asking) == .asking(expected))
        #expect(
            ApproveDeviceValue(ApproveDeviceUiStateEnterCode(isChecking: true, problem: nil))
                == .enterCode(isChecking: true, problem: nil)
        )
        #expect(
            ApproveDeviceValue(ApproveDeviceUiStateApproved(device: device)) == .approved(deviceName: "Living Room TV")
        )
        #expect(ApproveDeviceValue(ApproveDeviceUiStateDeclined.shared) == .declined)
    }
}
