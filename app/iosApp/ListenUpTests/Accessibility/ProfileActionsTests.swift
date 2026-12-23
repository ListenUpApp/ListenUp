import SwiftUI
import Testing
@testable import ListenUp

/// The profile's rows: Listening History leads to every book's history, and Downloads goes where Settings › Manage
/// storage goes, the storage screen.
@Suite("Profile actions", .serialized)
struct ProfileActionsTests {
    private func host() async -> HostedView {
        await HostedView(
            NavigationStack {
                ScrollView { ProfileActions(isAdmin: false) }
                    .navigationDestination(for: StorageDestination.self) { _ in Text("Storage screen") }
                    .navigationDestination(for: ListeningHistoryDestination.self) { destination in
                        Text(destination == ListeningHistoryDestination() ? "All my listening" : "Part of it")
                    }
            },
            size: CGSize(width: 393, height: 400)
        )
    }

    @Test func downloadsIsAButton() async throws {
        let hosted = await host()
        defer { hosted.close() }
        let downloads = try #require(hosted.stop(labelled: "Downloads"), "\(hosted.tree)")
        #expect(downloads.isButton, "\(hosted.tree)")
    }

    @Test func downloadsOpensTheStorageScreen() async throws {
        let hosted = await host()
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Downloads"), "\(hosted.tree)")
        await hosted.settle()
        #expect(hosted.stop(labelled: "Storage screen") != nil, "\(hosted.tree)")
    }

    @Test func listeningHistoryComesFirstAndOpensAllOfIt() async throws {
        let hosted = await host()
        defer { hosted.close() }
        let first = try #require(hosted.stops.first(where: \.isButton), "\(hosted.tree)")
        #expect(first.label == "Listening History", "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Listening History"), "\(hosted.tree)")
        await hosted.settle()
        #expect(hosted.stop(labelled: "All my listening") != nil, "\(hosted.tree)")
    }
}
