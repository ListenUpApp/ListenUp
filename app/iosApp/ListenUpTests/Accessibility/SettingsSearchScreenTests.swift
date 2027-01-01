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
        let signOut = String(localized: "common.sign_out").titleStyled
        let result = try #require(screen.hosted.stops.first { $0.label == signOut })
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

    /// The test host has no server, so the answer about Hardcover never comes: neither "no results" nor Settings.
    @Test func anUnansweredHardcoverSearchSaysItIsWaiting() async {
        let screen = await screen()
        defer { screen.hosted.close() }
        screen.search.query = "disconnect"
        #expect(await eventually { screen.search.results == .waiting }, "\(screen.search.phase)")
        let title = String(localized: "settings_search.waiting_title")
        #expect(await eventually { !screen.hosted.stops(labelContaining: title).isEmpty }, "\(screen.hosted.tree)")
        #expect(!screen.hosted.stops.contains { $0.identifier == SettingId.theme.anchor })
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

    nonisolated enum Landing: CaseIterable {
        case bedtime, ignoreArticles, signOut, bedtimeLargest, ignoreArticlesLargest, signOutLargest

        @MainActor var setting: SettingId {
            switch self {
            case .bedtime, .bedtimeLargest: .bedtime
            case .ignoreArticles, .ignoreArticlesLargest: .ignoreArticles
            case .signOut, .signOutLargest: .signOut
            }
        }

        @MainActor var text: DynamicTypeSize {
            switch self {
            case .bedtime, .ignoreArticles, .signOut: .large
            case .bedtimeLargest, .ignoreArticlesLargest, .signOutLargest: .accessibility5
            }
        }

        /// The last row has no page below it to bring it up, and at the largest text one row fills half the page.
        @MainActor var reachesTheUpperThird: Bool { self == .bedtime || self == .ignoreArticles }
    }

    /// The lit row is whole, clear of the navigation bar, and in the upper third where the page can scroll that far:
    /// while it is lit, and still once it has gone dark. On an iPad simulator the window is an iPad's.
    @Test(arguments: Landing.allCases)
    func aLandingShowsTheWholeRow(_ landing: Landing) async throws {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let hosted = await settings(
            landingOn: landing, size: isPad ? CGSize(width: 1_194, height: 834) : CGSize(width: 393, height: 852)
        )
        defer { hosted.close() }
        #expect(await eventually { isLit(landing, in: hosted) }, "\(hosted.tree)")
        try await waitForRest(landing, in: hosted)
        try expectInView(landing, in: hosted, when: "lit")
        #expect(await eventually { !isLit(landing, in: hosted) })
        try await Task.sleep(for: .milliseconds(600))
        try expectInView(landing, in: hosted, when: "dark")
    }

    private func holdTheMainThread(for seconds: TimeInterval) { Thread.sleep(forTimeInterval: seconds) }

    /// On a busy phone the list is late to take in what it is told, and the row still ends up as high. A main thread
    /// held for 90 ms at a time is what left it in the middle of the page.
    @Test(arguments: [0.06, 0.09, 0.12])
    func aBusyPhoneLandsTheRowAsHigh(_ stall: TimeInterval) async throws {
        let landing = Landing.bedtime
        let busy = Task {
            while !Task.isCancelled {
                holdTheMainThread(for: stall)
                await Task.yield()
            }
        }
        defer { busy.cancel() }
        let hosted = await settings(landingOn: landing, size: CGSize(width: 393, height: 852))
        defer { hosted.close() }
        #expect(await eventually { isLit(landing, in: hosted) }, "\(hosted.tree)")
        #expect(await eventually { !isLit(landing, in: hosted) })
        busy.cancel()
        try await waitForRest(landing, in: hosted)
        try expectInView(landing, in: hosted, when: "busy")
    }

    /// A phone turned on its side while the row is lit: the page is wider and less than half as tall, and the row ends
    /// up whole on it.
    @Test(arguments: [Landing.bedtime, .ignoreArticles, .signOut])
    func turningThePhoneKeepsTheLitRowInView(_ landing: Landing) async throws {
        let hosted = await settings(landingOn: landing, size: CGSize(width: 393, height: 852))
        defer { hosted.close() }
        #expect(await eventually { isLit(landing, in: hosted) }, "\(hosted.tree)")
        hosted.window.frame = CGRect(x: 0, y: 0, width: 852, height: 393)
        // Past the end of the glow and of any scroll the turn set off.
        try await Task.sleep(for: .milliseconds(2_500))
        try expectInView(landing, in: hosted, when: "turned", isTurned: true)
        #expect(!isLit(landing, in: hosted))
    }

    @Test func aTurnLeavesAListenerWhoScrolledAlone() async throws {
        let landing = Landing.signOut
        let hosted = await settings(landingOn: landing, size: CGSize(width: 393, height: 852))
        defer { hosted.close() }
        #expect(await eventually { isLit(landing, in: hosted) }, "\(hosted.tree)")
        let list = try #require(hosted.scrollViews.first { $0 is UICollectionView })
        // Past the landing's own scroll, with the row still lit.
        try await Task.sleep(for: .milliseconds(600))
        list.delegate?.scrollViewWillBeginDragging?(list)
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        list.delegate?.scrollViewDidEndDragging?(list, willDecelerate: false)
        #expect(isAtTop(list))
        hosted.window.frame = CGRect(x: 0, y: 0, width: 852, height: 393)
        try await Task.sleep(for: .milliseconds(1_500))
        #expect(isAtTop(list), "\(list.contentOffset)")
    }

    /// Within a row of the top: the title above it grows and shrinks as the phone turns.
    private func isAtTop(_ list: UIScrollView) -> Bool {
        list.contentOffset.y + list.adjustedContentInset.top < 100
    }

    private func settings(landingOn landing: Landing, size: CGSize) async -> HostedView {
        await HostedView(
            NavigationStack {
                SettingsFixture.settings(SettingsFixture.settingsObserver())
                    .landsOnSetting(SettingArrival(landing.setting))
                    .readableListWidth(720)
                    .navigationTitle("Settings")
            },
            size: size,
            dynamicTypeSize: landing.text
        )
    }

    private func row(_ landing: Landing, in hosted: HostedView) -> CGRect? {
        let label = hosted.stops.first { $0.identifier == landing.setting.anchor }?.frame
        return label.flatMap { label in
            hosted.listRowFrames.first { $0.contains(CGPoint(x: label.midX, y: label.midY)) }
        }
    }

    /// Waits until the row has stopped scrolling: half a second at least, longer on a busy machine, where it can still
    /// be on its way then. Gives up after five seconds and leaves the verdict to the caller's own check.
    private func waitForRest(_ landing: Landing, in hosted: HostedView) async throws {
        var last: CGRect?
        var still = 0
        for _ in 0..<50 where still < 5 {
            try await Task.sleep(for: .milliseconds(100))
            let now = row(landing, in: hosted)
            still = now != nil && now == last ? still + 1 : 0
            last = now
        }
    }

    private func isLit(_ landing: Landing, in hosted: HostedView) -> Bool {
        let lit = UIColor(Color.luRowHighlight).resolvedColor(with: hosted.window.traitCollection)
        return row(landing, in: hosted).map { isPainted(lit, at: $0, in: hosted) } ?? false
    }

    private func expectInView(
        _ landing: Landing, in hosted: HostedView, when: String, isTurned: Bool = false
    ) throws {
        let row = try #require(self.row(landing, in: hosted), "\(when): \(hosted.tree)")
        let list = try #require(hosted.scrollViews.first { $0 is UICollectionView })
        let page = list.convert(list.bounds, to: nil).inset(by: list.adjustedContentInset)
        print("LANDING \(landing) \(when): row \(row.integral), page \(page.integral)")
        #expect(row.minY >= page.minY - 0.5, "\(when): \(row) under the bar, page \(page)")
        #expect(row.maxY <= page.maxY + 0.5, "\(when): \(row) past the end, page \(page)")
        if landing.reachesTheUpperThird, !isTurned {
            #expect(row.midY < page.minY + page.height / 3, "\(when): \(row) too low, page \(page)")
        }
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

    /// The server's settings as Administration gets them: the first answer, then rating sources and Hardcover.
    @Observable
    final class ServerSettings {
        var model = SettingsFixture.server(ratingSources: [], hardcover: nil, areSourcesSettled: false)
    }

    private struct Administration: View {
        let server: ServerSettings
        let arrival: SettingArrival

        var body: some View {
            NavigationStack {
                SettingsFixture.administration(server.model)
                    .landsOnSetting(arrival, content: AdminView.settingContent(.ready(server.model)))
            }
        }
    }

    /// A setting the late answers bring in or move: the bridged `SettingId` isn't `Sendable`, so no test argument.
    nonisolated enum LateRow: CaseIterable {
        case hardcoverApiToken, hardcoverMetadata, ratingSources, storeRegion

        @MainActor var setting: SettingId {
            switch self {
            case .hardcoverApiToken: .hardcoverApiToken
            case .hardcoverMetadata: .hardcoverMetadata
            case .ratingSources: .ratingSources
            case .storeRegion: .storeRegion
            }
        }
    }

    /// The token, the metadata switch and the ratings come in late, well after three seconds here, and store region is
    /// pushed down by the ratings: each is in view once the page has landed.
    @Test(arguments: LateRow.allCases)
    func administrationLandsOnceItsLateRowsAreIn(_ row: LateRow) async throws {
        let setting = row.setting
        let server = ServerSettings()
        let arrival = SettingArrival(setting)
        let hosted = await HostedView(Administration(server: server, arrival: arrival))
        defer { hosted.close() }
        try await Task.sleep(for: .seconds(4))
        #expect(arrival.isPending)
        server.model = SettingsFixture.server(hardcover: nil, areSourcesSettled: false)
        try await Task.sleep(for: .milliseconds(600))
        #expect(arrival.isPending)
        server.model = SettingsFixture.server()
        #expect(await eventually { !arrival.isPending })
        let list = try #require(hosted.scrollViews.first { $0 is UICollectionView })
        let page = list.convert(list.bounds, to: nil).inset(by: list.adjustedContentInset)
        #expect(await eventually {
            hosted.stops.contains { $0.identifier == setting.anchor && page.contains($0.frame) }
        }, "\(hosted.tree)")
    }

    /// Hardcover never answered, so its row isn't coming: the page stays as it opened.
    @Test func administrationSettlesWhenItsLateRowsFail() async throws {
        let server = ServerSettings()
        let arrival = SettingArrival(.hardcoverMetadata)
        let hosted = await HostedView(Administration(server: server, arrival: arrival))
        defer { hosted.close() }
        let list = try #require(hosted.scrollViews.first { $0 is UICollectionView })
        let start = list.contentOffset
        server.model = SettingsFixture.server(ratingSources: [], hardcover: nil)
        #expect(await eventually { !arrival.isPending })
        await hosted.settle()
        #expect(list.contentOffset == start)
        #expect(hosted.stops.contains { $0.identifier == SettingId.serverName.anchor }, "\(hosted.tree)")
    }

    /// A listener who is already scrolling the page is not pulled away from where they went.
    @Test func scrollingFirstCallsTheLandingOff() async throws {
        let arrival = SettingArrival(.signOut)
        let settings = SettingsFixture.settings(SettingsFixture.settingsObserver())
        let hosted = await HostedView(NavigationStack { settings.landsOnSetting(arrival, content: .loading) })
        defer { hosted.close() }
        let list = try #require(hosted.scrollViews.first { $0 is UICollectionView })
        list.delegate?.scrollViewWillBeginDragging?(list)
        #expect(await eventually { !arrival.isPending })
    }

    /// The rows are there from the start; only their values wait for the server.
    @Test func settingsLandsWhileItsValuesAreStillLoading() async {
        let observer = SettingsFixture.settingsObserver()
        observer.apply(SettingsFixture.saved(isLoading: true))
        let arrival = SettingArrival(.signOut)
        let hosted = await HostedView(NavigationStack { SettingsFixture.settings(observer).landsOnSetting(arrival) })
        defer { hosted.close() }
        #expect(await eventually {
            !arrival.isPending && hosted.stops.contains { $0.identifier == SettingId.signOut.anchor }
        }, "\(hosted.tree)")
    }

    @Test func aLoadingPageKeepsTheArrivalForLater() async {
        let arrival = SettingArrival(.signOutOtherDevices)
        let hosted = await HostedView(devices(arrival, others: 1, content: .loading))
        defer { hosted.close() }
        try? await Task.sleep(for: .milliseconds(800))
        #expect(arrival.isPending)
    }
}
