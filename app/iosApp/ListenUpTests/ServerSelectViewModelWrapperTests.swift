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
