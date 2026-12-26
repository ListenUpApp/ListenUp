import Foundation
import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// Holds the search index and the pages against each other, both ways, so neither can change without the other: every
/// setting it lists has its row on the page it names, and every row on Settings is a setting it lists.
@Suite("Settings index and its rows", .serialized)
struct SettingsIndexRowsTests {
    /// Tall enough that a lazy list draws every row.
    private static let tall = CGSize(width: 393, height: 6_000)

    private func listed(on page: SettingPage) -> Set<String> {
        let items = SettingsIndex.items(SettingsIndexState(isBedtimeOn: true, hasLogFiles: true))
        return Set(items.filter { $0.page == page }.map(\.id.anchor))
    }

    private func hosted(_ page: some View) async -> HostedView {
        await HostedView(NavigationStack { page }, size: Self.tall)
    }

    private func anchors(_ hosted: HostedView) -> Set<String> {
        Set(hosted.stops.map(\.identifier)).filter { SettingId.Companion.shared.fromAnchor(anchor: $0) != nil }
    }

    private func settingsWithEverything() async -> HostedView {
        let observer = SettingsFixture.settingsObserver()
        let hosted = await hosted(SettingsFixture.settings(observer))
        // The real ViewModel is still loading its own settings, and may answer after the fixture does.
        for _ in 0..<20 {
            observer.apply(SettingsFixture.bedtimeOn)
            await hosted.settle()
            if observer.bedtime.enabled, anchors(hosted).contains(SettingId.bedtimeStarts.anchor) { break }
        }
        return hosted
    }

    @Test func settings() async {
        let hosted = await settingsWithEverything()
        defer { hosted.close() }
        #expect(anchors(hosted) == listed(on: .settings), "\(hosted.tree)")
    }

    /// A row without an anchor is one search can't find. The account card at the top is the only row on Settings that
    /// isn't a setting; headings and footers aren't rows.
    @Test func everyRowOnSettingsIsListed() async {
        let hosted = await settingsWithEverything()
        defer { hosted.close() }
        let stops = hosted.stops
        let rows = hosted.listRowFrames.map { row in
            stops.filter { row.contains(CGPoint(x: $0.frame.midX, y: $0.frame.midY)) }
        }
        let strays = rows.dropFirst().filter { row in row.allSatisfy(\.identifier.isEmpty) }
        #expect(rows.count == listed(on: .settings).count + 1, "\(rows.map { $0.map(\.label) })")
        #expect(strays.isEmpty, "\(strays)")
    }

    @Test func devices() async {
        let hosted = await hosted(SettingsFixture.devices())
        defer { hosted.close() }
        #expect(anchors(hosted) == listed(on: .devices), "\(hosted.tree)")
    }

    @Test func signingOutOthersNeedsOthers() async {
        let hosted = await hosted(SettingsFixture.devices(others: 0))
        defer { hosted.close() }
        #expect(anchors(hosted) == [SettingId.signInDevice.anchor], "\(hosted.tree)")
    }

    @Test func timeZone() async {
        let hosted = await hosted(TimeZoneView())
        defer { hosted.close() }
        #expect(anchors(hosted) == listed(on: .timeZone), "\(hosted.tree)")
    }

    @Test func notifications() async {
        let hosted = await hosted(SettingsFixture.notifications())
        defer { hosted.close() }
        #expect(anchors(hosted) == listed(on: .notifications), "\(hosted.tree)")
    }

    /// The server lists a member only what can reach them.
    @Test func aMembersNotifications() async {
        let hosted = await hosted(SettingsFixture.notifications(types: ["campfire_invite", "registration_decision"]))
        defer { hosted.close() }
        #expect(anchors(hosted) == [
            SettingId.notifyCampfireInvites.anchor, SettingId.notifyRegistrationDecisions.anchor
        ], "\(hosted.tree)")
    }

    /// While sync is stuck, Try Again stands in for Sync Now, and is where looking for it ends.
    @Test func hardcover() async {
        for sync in [HardcoverSyncLine.idle, .syncing, .stalled("Hardcover hasn't answered.")] {
            let hosted = await hosted(SettingsFixture.hardcover(sync: sync))
            defer { hosted.close() }
            #expect(anchors(hosted) == listed(on: .hardcover), "\(sync): \(hosted.tree)")
        }
    }

    @Test func administration() async {
        let hosted = await hosted(SettingsFixture.administration())
        defer { hosted.close() }
        #expect(anchors(hosted) == listed(on: .administration), "\(hosted.tree)")
    }
}
