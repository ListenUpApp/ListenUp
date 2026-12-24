import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// An error arrives while something is open over the shell. It has to be read there and then, and whatever was open has
/// to be there still.
@Suite("Error alert host", .serialized)
struct ErrorAlertHostTests {
    enum Opened: CaseIterable { case sheet, cover, nestedSheet, sheetOverCover }

    @Test(arguments: Opened.allCases)
    func anErrorShowsOverWhateverIsOpenAndLeavesItOpen(_ opened: Opened) async throws {
        let center = ErrorAlertCenter()
        let hosted = await HostedView(Shell(center: center, opened: opened))
        defer { hosted.close() }
        let depth = opened == .sheet || opened == .cover ? 1 : 2
        try await wait { presented(in: hosted).count == depth }
        let before = presented(in: hosted)
        try #require(before.count == depth)

        center.post("Couldn't save.")
        try await wait { !alerts(in: hosted).isEmpty }
        #expect(alerts(in: hosted).map(\.message) == ["Couldn't save."])
        // Longer than a sheet takes to leave.
        try await Task.sleep(for: .seconds(1))
        #expect(presented(in: hosted) == before)

        center.dismissCurrent()
        try await wait { alerts(in: hosted).isEmpty }
        #expect(alerts(in: hosted).isEmpty)
        #expect(presented(in: hosted) == before)
    }

    @Test func twoErrorsShowOneAfterTheOther() async throws {
        let center = ErrorAlertCenter()
        let hosted = await HostedView(Shell(center: center, opened: .sheet))
        defer { hosted.close() }
        center.post("first.")
        center.post("second.")
        try await wait { !alerts(in: hosted).isEmpty }
        try await Task.sleep(for: .seconds(1))
        #expect(alerts(in: hosted).map(\.message) == ["first."])
        center.dismissCurrent()
        try await wait { alerts(in: hosted).first?.message == "second." }
        #expect(alerts(in: hosted).map(\.message) == ["second."])
        center.dismissCurrent()
        try await wait { alerts(in: hosted).isEmpty }
    }

    /// A name that can't be saved as its sheet is swiped away.
    @Test func anErrorShowsWhileASheetIsLeaving() async throws {
        let center = ErrorAlertCenter()
        let hosted = await HostedView(Shell(center: center, opened: .sheet))
        defer { hosted.close() }
        try await wait { !presented(in: hosted).isEmpty }
        presented(in: hosted).first?.dismiss(animated: true)
        center.post("Couldn't save.")
        try await wait { presented(in: hosted).isEmpty }
        try await Task.sleep(for: .seconds(1))
        #expect(alerts(in: hosted).map(\.message) == ["Couldn't save."])
        center.dismissCurrent()
        try await wait { alerts(in: hosted).isEmpty }
    }

    /// Signing out, or another profile opening: the error was the last person's, and so was the screen that showed it.
    @Test func anErrorLeavesWithTheScreensThatShowedIt() async throws {
        let center = ErrorAlertCenter()
        let session = Session()
        let hosted = await HostedView(SignedInShell(center: center, session: session))
        defer { hosted.close() }
        center.post("Couldn't save.")
        try await wait { !alerts(in: hosted).isEmpty }
        try #require(!alerts(in: hosted).isEmpty)

        session.isSignedIn = false
        try await wait { alerts(in: hosted).isEmpty }
        #expect(alerts(in: hosted).isEmpty)
    }

    @Test func aWindowThatIsNotInFrontShowsNothing() async throws {
        let center = ErrorAlertCenter()
        let hosted = await HostedView(Shell(center: center, opened: .sheet, isFrontWindow: false))
        defer { hosted.close() }
        center.post("Couldn't save.")
        try await Task.sleep(for: .seconds(1))
        #expect(alerts(in: hosted).isEmpty)
    }

    // MARK: -

    /// What the hosted window has open, outermost first. An alert there would be one in the way.
    private func presented(in hosted: HostedView) -> [UIViewController] {
        Array(sequence(first: hosted.window.rootViewController, next: { $0?.presentedViewController })
            .prefix { $0 != nil }.compactMap(\.self).dropFirst())
    }

    /// Every alert on screen, whichever window it is in.
    private func alerts(in hosted: HostedView) -> [UIAlertController] {
        (hosted.window.windowScene?.windows ?? []).filter { !$0.isHidden }.compactMap { window in
            sequence(first: window.rootViewController, next: { $0?.presentedViewController })
                .prefix { $0 != nil }.compactMap { $0 as? UIAlertController }.first
        }
    }

    private func wait(until isDone: () -> Bool) async throws {
        for _ in 0..<100 where !isDone() { try await Task.sleep(for: .milliseconds(50)) }
    }
}

@Observable
private final class Session {
    var isSignedIn = true
}

private struct SignedInShell: View {
    let center: ErrorAlertCenter
    let session: Session

    var body: some View {
        if session.isSignedIn {
            Text(verbatim: "Shell").errorAlertHost(center, isFrontWindow: true)
        } else {
            Text(verbatim: "Sign in")
        }
    }
}

private struct Shell: View {
    let center: ErrorAlertCenter
    let opened: ErrorAlertHostTests.Opened
    var isFrontWindow = true

    @State private var isOpen = true
    @State private var isInnerOpen = true

    private var isCover: Bool { opened == .cover || opened == .sheetOverCover }
    private var hasInner: Bool { opened == .nestedSheet || opened == .sheetOverCover }

    var body: some View {
        Text(verbatim: "Shell")
            .sheet(isPresented: .init(get: { isOpen && !isCover }, set: { isOpen = $0 })) { outer }
            .fullScreenCover(isPresented: .init(get: { isOpen && isCover }, set: { isOpen = $0 })) { outer }
            .errorAlertHost(center, isFrontWindow: isFrontWindow)
    }

    private var outer: some View {
        Text(verbatim: "Outer")
            .sheet(isPresented: .init(get: { isInnerOpen && hasInner }, set: { isInnerOpen = $0 })) {
                Text(verbatim: "Inner")
            }
    }
}
