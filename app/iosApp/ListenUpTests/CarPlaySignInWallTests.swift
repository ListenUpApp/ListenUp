import CarPlay
import Testing
@testable import ListenUp

/// The sign-in wall a signed-out listener sees in the car, the one Android Auto shows (`browseNeedsSignIn`).
@Suite("CarPlay sign-in wall")
struct CarPlaySignInWallTests {
    @Test func onlyADecidedSignInOutsideTheShellWallsTheCar() {
        let walled: [AuthStateKind] = [.needsServerUrl, .needsSetup, .needsLogin, .pendingApproval]
        let open: [AuthStateKind] = [.initializing, .checkingServer, .authenticated, .sessionLapsed]

        #expect(walled.allSatisfy { CarPlaySignInWrapper.wallIsUp(for: $0) })
        #expect(open.allSatisfy { !CarPlaySignInWrapper.wallIsUp(for: $0) })
    }

    @Test func theWallEmptiesTheListAndSaysToSignInOnThePhone() {
        let delegate = CarPlaySceneDelegate()
        delegate.renderLibrary([BookRow(id: "a", title: "A", authorNames: "Author", hasDocuments: false, coverPath: nil)])

        CarPlaySceneDelegate.showSignInWall(on: delegate.libraryTemplate)

        #expect(delegate.libraryTemplate.sections.flatMap(\.items).isEmpty)
        #expect(delegate.libraryTemplate.emptyViewTitleVariants == [String(localized: "car.sign_in_message")])
    }

    @Test func signingInTakesTheWallDownAndShowsTheLibrary() {
        let delegate = CarPlaySceneDelegate()
        CarPlaySceneDelegate.showSignInWall(on: delegate.libraryTemplate)

        delegate.renderLibrary([BookRow(id: "a", title: "A", authorNames: "Author", hasDocuments: false, coverPath: nil)])

        #expect(delegate.libraryTemplate.emptyViewTitleVariants.isEmpty)
        #expect(delegate.libraryTemplate.sections.flatMap(\.items).count == 1)
    }
}
