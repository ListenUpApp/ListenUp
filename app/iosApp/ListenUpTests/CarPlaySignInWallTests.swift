import CarPlay
import Testing
@testable import ListenUp

/// The sign-in wall a signed-out listener sees in the car, the one Android Auto shows (`browseNeedsSignIn`).
@Suite("CarPlay sign-in wall")
struct CarPlaySignInWallTests {
    private static let book = BookRow(
        id: "a", title: "A", authorNames: "Author", hasDocuments: false, coverPath: nil)

    private static let prompt = [String(localized: "car.sign_in_message")]

    private static func itemCount(_ template: CPListTemplate) -> Int {
        template.sections.flatMap(\.items).count
    }

    /// Spins the main actor until `condition` holds; false if it never does.
    private static func eventually(_ condition: () -> Bool) async -> Bool {
        for _ in 0..<200 where !condition() {
            try? await Task.sleep(for: .milliseconds(10))
        }
        return condition()
    }

    @Test func onlyADecidedSignInOutsideTheShellWallsTheCar() {
        let walled: [AuthStateKind] = [.needsServerUrl, .needsSetup, .needsLogin, .pendingApproval]
        let open: [AuthStateKind] = [.initializing, .checkingServer, .authenticated, .sessionLapsed]

        #expect(walled.allSatisfy { CarPlaySignInWrapper.wallIsUp(for: $0) })
        #expect(open.allSatisfy { !CarPlaySignInWrapper.wallIsUp(for: $0) })
    }

    @Test func theLibraryTabFollowsTheSignInBothWays() async {
        let (kinds, signIn) = AsyncStream.makeStream(of: AuthStateKind.self)
        let delegate = CarPlaySceneDelegate()
        delegate.observeLibrary(signIn: CarPlaySignInWrapper(kinds: kinds)) { [Self.book] }
        let template = delegate.libraryTemplate

        signIn.yield(.needsLogin)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants == Self.prompt && Self.itemCount(template) == 0
        })

        signIn.yield(.authenticated)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants.isEmpty && Self.itemCount(template) == 1
        })

        signIn.yield(.needsLogin)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants == Self.prompt && Self.itemCount(template) == 0
        })
    }

    @Test func theHomeTabFollowsTheSignInBothWays() async {
        let (kinds, signIn) = AsyncStream.makeStream(of: AuthStateKind.self)
        let delegate = CarPlaySceneDelegate()
        delegate.observeHome(signIn: CarPlaySignInWrapper(kinds: kinds)) { .failure("Couldn't load") }
        let template = delegate.homeTemplate

        signIn.yield(.needsLogin)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants == Self.prompt && Self.itemCount(template) == 0
        })

        signIn.yield(.authenticated)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants.isEmpty && Self.itemCount(template) == 1
        })

        signIn.yield(.needsLogin)
        #expect(await Self.eventually {
            template.emptyViewTitleVariants == Self.prompt && Self.itemCount(template) == 0
        })
    }
}
