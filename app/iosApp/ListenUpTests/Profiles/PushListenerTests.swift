import Foundation
import Testing
@testable import ListenUp

/// What the app leaves for the notification extension, which runs without it.
@Suite("Push listener")
struct PushListenerTests {
    @Test func theExtensionCanTellNobodyFromNoOneSignedIn() throws {
        let name = "push-listener-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let listener = PushListener(defaults: defaults)

        listener.listens("ines")
        #expect(defaults.string(forKey: PushListener.key) == "ines")
        listener.stop()
        #expect(defaults.string(forKey: PushListener.key)?.isEmpty == true)
        listener.listens(nil)
        #expect(defaults.string(forKey: PushListener.key) == nil)
    }
}
