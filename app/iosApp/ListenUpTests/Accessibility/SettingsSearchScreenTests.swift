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
