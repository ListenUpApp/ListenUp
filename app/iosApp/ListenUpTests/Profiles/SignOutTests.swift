import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Signing out while the server lacks something: it always ends with an answer, and a question that is over is let go.
@Suite("Sign out")
struct SignOutTests {
    @Test func startingAgainWhileItAsksTriesAgain() {
        let signOut = FakeSignOut()
        let observer = SignOutObserver { signOut }
        observer.start()
        signOut.reaches(.asking)
        let first = observer.attempt

        // Nobody saw the question, so they ask to sign out again.
        observer.start()
        #expect(signOut.calls == [.start, .start])
        #expect(observer.isBusy)

        signOut.reaches(.asking)
        #expect(observer.phase == .asking)
        #expect(observer.attempt != first, "the same question would not be shown again")
    }

    @Test func aSecondTapWhileItIsAtWorkDoesNothing() {
        let signOut = FakeSignOut()
        let observer = SignOutObserver { signOut }
        observer.start()
        observer.start()
        observer.goAhead()
        #expect(signOut.calls == [.start])
    }

    @Test func nothingCancelsWhatWentAhead() {
        let signOut = FakeSignOut()
        let observer = SignOutObserver { signOut }
        observer.start()
        signOut.reaches(.asking)
        observer.goAhead()
        #expect(observer.isBusy, "at once, so that the page stays covered")
        #expect(signOut.calls == [.start, .goAhead])
    }

    @Test func aCancelledSignOutIsLetGo() {
        weak var letGo: FakeSignOut?
        let observer: SignOutObserver
        do {
            let signOut = FakeSignOut()
            letGo = signOut
            var found: FakeSignOut? = signOut
            observer = SignOutObserver {
                defer { found = nil }
                return found ?? FakeSignOut()
            }
            observer.start()
            signOut.reaches(.asking)
            observer.cancel()
            #expect(signOut.calls == [.start, .cancel])
            signOut.reaches(.idle)
        }
        #expect(observer.phase == .idle)
        #expect(letGo == nil)
    }

    @Test func theNextSignOutIsWhoeverListensThen() {
        let first = FakeSignOut(), second = FakeSignOut()
        var listening = first
        let observer = SignOutObserver { listening }
        observer.start()
        first.reaches(.asking)
        observer.cancel()
        first.reaches(.idle)

        listening = second
        observer.start()
        second.reaches(.asking)
        observer.goAhead()
        #expect(first.calls == [.start, .cancel])
        #expect(second.calls == [.start, .goAhead])
    }
}

/// In one suite with the errors, which look at every alert on screen too.
extension ErrorAlertHostTests {
    @Test func theQuestionShowsThoughTheDialogBeforeItIsStillClosing() async throws {
        let signOut = FakeSignOut()
        let page = SignOutPage(SignOutObserver { signOut })
        let hosted = await HostedView(page.view)
        defer { hosted.close() }
        page.model.isConfirming = true
        try await wait { hosted.window.rootViewController?.presentedViewController != nil }

        page.model.isConfirming = false
        page.observer.start()
        signOut.reaches(.asking)

        try await wait { !questions(in: hosted).isEmpty }
        // Longer than a dialog takes to leave.
        try await Task.sleep(for: .seconds(1))
        let question = try #require(questions(in: hosted).first)
        #expect(questions(in: hosted).count == 1)
        #expect(question.message == String(localized: "common.sign_out_unsent_text"))
        #expect(question.preferredAction?.style == .cancel)
    }

    @Test func cancelledAndStartedAgainItAsksAgain() async throws {
        let signOut = FakeSignOut()
        let page = SignOutPage(SignOutObserver { signOut })
        let hosted = await HostedView(page.view)
        defer { hosted.close() }
        for _ in 1...2 {
            page.observer.start()
            signOut.reaches(.asking)
            try await wait { !questions(in: hosted).isEmpty }
            #expect(questions(in: hosted).count == 1)

            page.observer.cancel()
            signOut.reaches(.idle)
            try await wait { questions(in: hosted).isEmpty }
            #expect(questions(in: hosted).isEmpty)
        }
    }

    /// Something changed now would be lost without a word.
    @Test func thePageIsCoveredWhileItIsAtWork() async throws {
        let signOut = FakeSignOut()
        let page = SignOutPage(SignOutObserver { signOut })
        let hosted = await HostedView(page.view)
        defer { hosted.close() }
        #expect(covers(in: hosted).isEmpty)

        page.observer.start()
        try await wait { !covers(in: hosted).isEmpty }
        let cover = try #require(covers(in: hosted).first)
        #expect(cover.hitTest(CGPoint(x: 40, y: 200), with: nil) != nil, "a touch must not reach the page")

        signOut.reaches(.idle)
        try await wait { covers(in: hosted).isEmpty }
        #expect(covers(in: hosted).isEmpty)
    }

    /// The sign-out succeeded: its page is gone before anything says that it is over.
    @Test func theCoverLeavesWithThePageThatShowedIt() async throws {
        let signOut = FakeSignOut()
        let page = SignOutPage(SignOutObserver { signOut })
        let hosted = await HostedView(page.view)
        defer { hosted.close() }
        page.observer.start()
        try await wait { !covers(in: hosted).isEmpty }
        try #require(!covers(in: hosted).isEmpty)

        page.model.isSignedIn = false
        try await wait { covers(in: hosted).isEmpty }
        #expect(covers(in: hosted).isEmpty)
    }

    /// What lies over the page without asking anything.
    private func covers(in hosted: HostedView) -> [UIWindow] {
        (hosted.window.windowScene?.windows ?? []).filter { window in
            !window.isHidden && window.windowLevel == .normal + 1 && window.accessibilityViewIsModal
                && window.rootViewController?.presentedViewController == nil
        }
    }

    private func questions(in hosted: HostedView) -> [UIAlertController] {
        alerts(in: hosted).filter { $0.title == String(localized: "common.sign_out_unsent_title").titleStyled }
    }
}

private final class FakeSignOut: SigningOut {
    enum Call { case start, goAhead, cancel }

    private(set) var calls: [Call] = []
    private var show: ((SignOutPhase) -> Void)?

    func start() { calls.append(.start) }
    func goAhead() { calls.append(.goAhead) }
    func cancel() { calls.append(.cancel) }
    func follow(on bridge: FlowBridge, show: @escaping (SignOutPhase) -> Void) { self.show = show }

    func reaches(_ phase: SignOutPhase) { show?(phase) }
}

/// A page with a sign-out dialog of its own, in a window that follows the sign-out.
private struct SignOutPage {
    @Observable
    final class Model {
        var isConfirming = false
        var isSignedIn = true
    }

    let model = Model()
    let observer: SignOutObserver

    init(_ observer: SignOutObserver) { self.observer = observer }

    var view: some View { Page(model: model, observer: observer) }

    private struct Page: View {
        @Bindable var model: Model
        let observer: SignOutObserver

        var body: some View {
            if model.isSignedIn {
                Text(verbatim: "Settings")
                    .confirmationDialog(Text(verbatim: "Sign Out?"), isPresented: $model.isConfirming) {
                        Button(role: .destructive) {} label: { Text(verbatim: "Sign Out") }
                    }
                    .signOutHost(observer, coversPage: true)
            } else {
                Text(verbatim: "Sign In")
            }
        }
    }
}
