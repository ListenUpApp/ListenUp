import Foundation
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Search in Settings as it is used: type, choose, land. The shared matcher is the real one.
@Suite("Search in Settings", .serialized)
struct SettingsSearchScreenTests {
    /// What the screen asked the shell to open.
    private final class Opened {
        var pages: [(page: SettingPage, arrival: SettingArrival)] = []
    }

    private struct Screen {
        let hosted: HostedView
        let search: SettingsSearchObserver
        let settings: SettingsObserver
        let opened: Opened
    }

    private func screen(text: DynamicTypeSize = .large) async -> Screen {
        let settings = SettingsFixture.settingsObserver()
        let search = SettingsSearchObserver(viewModel: Dependencies.shared.createSettingsSearchViewModel())
        let opened = Opened()
        let hosted = await HostedView(
            NavigationStack { SearchableSettings(observer: settings, search: search) }
                .environment(CurrentUserObserver())
                .environment(\.openSettingPage, { opened.pages.append(($0, $1)) }),
            dynamicTypeSize: text
        )
        return Screen(hosted: hosted, search: search, settings: settings, opened: opened)
    }

    /// Waits for `condition`, for as long as a busy machine may need.
    private func eventually(_ condition: () -> Bool) async -> Bool {
        for _ in 0..<100 {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(50))
        }
        return condition()
    }

    private func type(_ query: String, into screen: Screen, finds id: SettingId) async -> Bool {
        screen.search.query = query
        let found = await eventually {
            guard case .results(let groups)? = screen.search.results else { return false }
            return groups.contains { $0.rows.contains { $0.id == id } }
        }
        await screen.hosted.settle()
        return found
    }

    @Test func aResultReadsItsWordsPlaceAndReason() async {
        let screen = await screen()
        defer { screen.hosted.close() }
        #expect(await type("dark mode", into: screen, finds: .theme))
        #expect(await eventually { screen.hosted.stops(labelContaining: "Matches “dark mode”").count == 1 })
        #expect(await type("sign out all", into: screen, finds: .signOutOtherDevices))
        let stops = screen.hosted.stops(labelContaining: "Account, Devices")
        #expect(stops.count == 1, "\(screen.hosted.tree)")
        #expect(stops.first?.isButton == true)
    }

    @Test func choosingARowOnSettingsEndsTheSearchAndShowsIt() async throws {
        let screen = await screen()
        defer { screen.hosted.close() }
        #expect(await type("sign out", into: screen, finds: .signOut))
        let result = try #require(screen.hosted.stops.first { $0.label == String(localized: "common.sign_out") })
        #expect(screen.hosted.activate(labelled: result.label))
        #expect(await eventually {
            screen.hosted.stops.contains { $0.identifier == SettingId.signOut.anchor }
        }, "\(screen.hosted.tree)")
        #expect(screen.search.query.isEmpty)
        #expect(screen.opened.pages.isEmpty)
        // It only goes there: nobody is asked whether to sign out.
        #expect(screen.hosted.window.rootViewController?.presentedViewController == nil)
    }

    @Test func aRowLandsInTheUpperPartOfThePage() async throws {
        let screen = await screen()
        defer { screen.hosted.close() }
        #expect(await type("bedtime", into: screen, finds: .bedtime))
        let result = try #require(screen.hosted.stops.first { $0.isButton && $0.label.hasPrefix("Bedtime") })
        #expect(screen.hosted.activate(labelled: result.label))
        let middle = screen.hosted.window.bounds.midY
        #expect(await eventually {
            screen.hosted.stops.contains { $0.identifier == SettingId.bedtime.anchor && $0.frame.midY < middle }
        }, "\(screen.hosted.tree)")
        #expect(!screen.settings.bedtime.enabled)
    }

    @Test func choosingADeeperRowOpensItsPageAndKeepsTheSearch() async throws {
        let screen = await screen()
        defer { screen.hosted.close() }
        #expect(await type("sign out all", into: screen, finds: .signOutOtherDevices))
        let result = try #require(screen.hosted.stops(labelContaining: "Account, Devices").first)
        #expect(screen.hosted.activate(labelled: result.label))
        #expect(await eventually { screen.opened.pages.count == 1 })
        #expect(screen.opened.pages.first?.page == .devices)
        #expect(screen.opened.pages.first?.arrival.setting == .signOutOtherDevices)
        #expect(screen.search.query == "sign out all")
        #expect(screen.hosted.stops(labelContaining: "Account, Devices").count == 1)
    }

    @Test func clearingTheFieldBringsSettingsBack() async {
        let screen = await screen()
        defer { screen.hosted.close() }
        #expect(await type("bedtime", into: screen, finds: .bedtime))
        screen.search.query = ""
        #expect(screen.search.results == nil)
        #expect(await eventually {
            screen.hosted.stops.contains { $0.identifier == SettingId.theme.anchor }
        }, "\(screen.hosted.tree)")
    }

    @Test func spacesAreNoSearch() async {
        let screen = await screen()
        defer { screen.hosted.close() }
        screen.search.query = "   "
        await screen.hosted.settle()
        #expect(screen.search.results == nil)
    }

    @Test func nothingFoundSaysSo() async {
        let screen = await screen()
        defer { screen.hosted.close() }
        screen.search.query = "podcast"
        #expect(await eventually { screen.search.results == .noMatches(query: "podcast") })
        #expect(await eventually { !screen.hosted.stops(labelContaining: "podcast").isEmpty })
    }

    // MARK: Landing on a deeper page

    private func devices(_ arrival: SettingArrival, others: Int, content: SettingPageContent = .ready) -> some View {
        NavigationStack { SettingsFixture.devices(others: others).landsOnSetting(arrival, content: content) }
    }

    @Test func aPageLandsOnce() async {
        let arrival = SettingArrival(.signOutOtherDevices)
        let hosted = await HostedView(devices(arrival, others: 12))
        defer { hosted.close() }
        #expect(await eventually { !arrival.isPending })
        #expect(await eventually {
            hosted.stops.contains { $0.identifier == SettingId.signOutOtherDevices.anchor }
        }, "\(hosted.tree)")
        #expect(!arrival.take())
    }

    /// The row lands in the upper part of the page, lights up, and goes dark again where it is.
    @Test func aLandingLightsTheRowThenLetsGo() async throws {
        let hosted = await HostedView(NavigationStack {
            SettingsFixture.settings(SettingsFixture.settingsObserver())
                .landsOnSetting(SettingArrival(.ignoreArticles))
                .navigationTitle("Settings")
                .navigationBarTitleDisplayMode(.inline)
        })
        defer { hosted.close() }
        func row() -> CGRect? { hosted.stops.first { $0.identifier == SettingId.ignoreArticles.anchor }?.frame }
        let lit = UIColor(Color.luRowHighlight).resolvedColor(with: hosted.window.traitCollection)
        #expect(await eventually { row().map { isPainted(lit, at: $0, in: hosted) } ?? false }, "\(hosted.tree)")
        #expect(await eventually { row().map { !isPainted(lit, at: $0, in: hosted) } ?? false })
        try await Task.sleep(for: .milliseconds(600))
        let landed = try #require(row())
        #expect(landed.minY > hosted.window.safeAreaInsets.top)
        #expect(landed.midY < hosted.window.bounds.height * 0.4, "\(landed)")
    }

    /// Whether the row's leading margin, clear of its icon and words, is drawn in `colour`.
    private func isPainted(_ colour: UIColor, at row: CGRect, in hosted: HostedView) -> Bool {
        let pixel = CGRect(x: row.minX + 4, y: row.midY, width: 1, height: 1)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: pixel, format: format).image { _ in
            hosted.window.drawHierarchy(in: hosted.window.bounds, afterScreenUpdates: false)
        }
        guard let data = image.cgImage?.dataProvider?.data, let bytes = CFDataGetBytePtr(data) else { return false }
        let parts = colour.cgColor.converted(
            to: CGColorSpaceCreateDeviceRGB(), intent: .defaultIntent, options: nil
        )?.components ?? []
        // The channel order is the renderer's own, so the three are compared as a set.
        let drawn = [bytes[0], bytes[1], bytes[2], bytes[3]].map { Int($0) }.sorted().prefix(3)
        let wanted = parts.prefix(3).map { Int(($0 * 255).rounded()) }.sorted()
        return zip(drawn, wanted).allSatisfy { abs($0 - $1) <= 3 }
    }

    /// A page that fits the screen has nowhere to scroll: it stays put, and its row lights up all the same.
    @Test func aRowAlreadyInViewLightsWhereItIs() async throws {
        let hosted = await HostedView(devices(SettingArrival(.signOutOtherDevices), others: 1))
        defer { hosted.close() }
        func row() -> CGRect? { hosted.stops.first { $0.identifier == SettingId.signOutOtherDevices.anchor }?.frame }
        let start = try #require(row())
        let lit = UIColor(Color.luRowHighlight).resolvedColor(with: hosted.window.traitCollection)
        #expect(await eventually { isPainted(lit, at: start, in: hosted) }, "\(hosted.tree)")
        #expect(row() == start)
        #expect(await eventually { !isPainted(lit, at: start, in: hosted) })
        #expect(row() == start)
    }

    /// Nobody else is signed in, so the row isn't there: the page stays as it opened.
    @Test func aMissingRowSettlesForThePage() async {
        let arrival = SettingArrival(.signOutOtherDevices)
        let hosted = await HostedView(devices(arrival, others: 0))
        defer { hosted.close() }
        #expect(await eventually { !arrival.isPending })
        await hosted.settle()
        #expect(!hosted.stops(labelContaining: "iPhone 17").isEmpty, "\(hosted.tree)")
    }

    @Test func aLoadingPageKeepsTheArrivalForLater() async {
        let arrival = SettingArrival(.signOutOtherDevices)
        let hosted = await HostedView(devices(arrival, others: 1, content: .loading))
        defer { hosted.close() }
        try? await Task.sleep(for: .milliseconds(800))
        #expect(arrival.isPending)
    }
}
