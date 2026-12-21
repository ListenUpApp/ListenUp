import Shared
import Testing
import UIKit
@testable import ListenUp

/// Two screens whose every failure the app-wide alert says, over the real shared ViewModels. They only acknowledge it:
/// an alert of their own would say it a second time.
@Suite("Screens leaving their errors to the shared alert", .serialized)
struct ScreensLeavingErrorsToTheAlertTests {
    @Test func aShelfThatIsGoneIsAcknowledgedByTheForm() async throws {
        let viewModel = Dependencies.shared.createCreateEditShelfViewModel()
        let observer = CreateEditShelfObserver(viewModel: viewModel)
        observer.prepareEdit(shelfId: "no-such-shelf")
        try #require(!(viewModel.state.value is CreateEditShelfUiStateIdle), "the shelf is being looked for")
        try await wait { viewModel.state.value is CreateEditShelfUiStateIdle && observer.phase == .idle }
        #expect(viewModel.state.value is CreateEditShelfUiStateIdle)
        #expect(observer.phase == .idle)
    }

    @Test func aShelfThatIsGoneLeavesCancelAndNoAlertOfItsOwn() async throws {
        let hosted = await HostedView(
            CreateEditShelfView(shelfId: "no-such-shelf"), size: CGSize(width: 393, height: 852)
        )
        defer { hosted.close() }
        try await Task.sleep(for: .seconds(1))
        await hosted.settle()
        let cancel = try #require(hosted.stop(labelled: "Cancel"), "\(hosted.tree)")
        #expect(cancel.isButton && !cancel.traits.contains(.notEnabled))
        #expect(hosted.window.rootViewController?.presentedViewController == nil)
    }

    @Test func aCollectionWithNoLibraryToGoInIsAcknowledgedByTheList() async throws {
        let viewModel = Dependencies.shared.createAdminCollectionsViewModel()
        let observer = AdminCollectionsObserver(viewModel: viewModel)
        try await wait { if case .ready = observer.phase { true } else { false } }
        observer.createCollection(name: "Favourites")
        try await Task.sleep(for: .seconds(1))
        let ready = try #require(viewModel.state.value as? AdminCollectionsUiStateReady)
        #expect(ready.error == nil)
        #expect(!ready.isCreating)
    }

    private func wait(until isDone: () -> Bool) async throws {
        for _ in 0..<60 where !isDone() { try await Task.sleep(for: .milliseconds(50)) }
    }
}
