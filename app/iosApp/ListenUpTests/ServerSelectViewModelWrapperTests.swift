import ListenupContract
import Shared
import Testing
@testable import ListenUp

@Suite("ServerSelectViewModelWrapper")
struct ServerSelectViewModelWrapperTests {
    @Test func aSearchThatFoundNothingSaysSo() {
        let state = ServerSelectUiStateReady(servers: [], foundNothing: true)
        #expect(ServerSelectViewModelWrapper.foundNothing(in: state))
    }

    // An empty list alone proves nothing: with Local Network access refused, nobody looked.
    @Test func anEmptyListIsNotTheSameAsFindingNothing() {
        let state = ServerSelectUiStateReady(servers: [], foundNothing: false)
        #expect(!ServerSelectViewModelWrapper.foundNothing(in: state))
    }

    @Test func aSearchUnderWayHasNotFoundNothing() {
        let state = ServerSelectUiStateDiscovering(servers: [])
        #expect(!ServerSelectViewModelWrapper.foundNothing(in: state))
    }

    @Test func theSetupGuideIsAWebPageAtTheAddressPeopleRead() {
        #expect(SetupGuide.link == "https://\(SetupGuide.address)")
    }
}

@Suite("SearchCover")
struct SearchCoverTests {
    // The Local Network prompt comes up with the first search, and Allow brings the app back.
    @Test func aSearchThePromptStoodOverIsTakenUpAgainOnce() {
        var cover = SearchCover()
        cover.appWasCovered(whileSearching: true)
        #expect(cover.isOverSearch)
        let first = cover.appWasUncovered()
        let second = cover.appWasUncovered()
        #expect(first)
        #expect(!second)
        #expect(!cover.isOverSearch)
    }

    @Test func switchingAppsAfterTheSearchChangesNothing() {
        var cover = SearchCover()
        cover.appWasCovered(whileSearching: false)
        let isTakenUpAgain = cover.appWasUncovered()
        #expect(!isTakenUpAgain)
    }

    // Inactive first, then the background, by when the search may have ended.
    @Test func theBackgroundDoesNotForgetTheSearch() {
        var cover = SearchCover()
        cover.appWasCovered(whileSearching: true)
        cover.appWasCovered(whileSearching: false)
        let isTakenUpAgain = cover.appWasUncovered()
        #expect(isTakenUpAgain)
    }
}

@Suite("DiscoveredServerItem")
struct DiscoveredServerItemTests {
    @Test func hostPortFormats() {
        let item = DiscoveredServerItem(
            id: "s1", name: "Home", host: "192.168.1.10", port: 8080,
            version: "1.0", isOnline: true
        )
        #expect(item.hostPort == "192.168.1.10:8080")
    }

    @Test func equalityIsByValue() {
        let a = DiscoveredServerItem(id: "s1", name: "Home", host: "h", port: 1, version: "v", isOnline: true)
        let b = DiscoveredServerItem(id: "s1", name: "Home", host: "h", port: 1, version: "v", isOnline: true)
        #expect(a == b)
    }
}
