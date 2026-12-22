import Foundation
import ListenupContract
import SwiftUI
import Testing
import Shared
@testable import ListenUp

/// The settings iPhone and iPad hand to the shared search: which, in what order, in what words.
@Suite("Settings index")
struct SettingsIndexTests {
    private let everything = SettingsIndex.items(SettingsIndexState(isBedtimeOn: true, hasLogFiles: true))

    private func item(_ id: SettingId) throws -> SettingItem {
        try #require(everything.first { $0.id == id })
    }

    /// Dynamic colours and assistant access are Android's. A setting added to the shared list has to be placed here
    /// or named there.
    @Test func everySettingButAndroidsTwoIsListedOnce() {
        #expect(Set(everything.map(\.id)).count == everything.count)
        #expect(Set(SettingId.allCases).subtracting(everything.map(\.id)) == [.dynamicColors, .assistantAccess])
    }

    /// The keywords' key is put together from the setting's name, out of the string gate's sight; a missing line would
    /// come back as the key itself.
    @Test func everySettingHasItsKeywords() {
        for item in everything {
            #expect(!item.keywords.hasPrefix("settings_search."), "no keywords for \(item.id)")
            #expect(!item.keywords.isEmpty)
        }
    }

    @Test func groupsFollowSettingsOwnOrder() {
        var sections: [String] = []
        for item in everything where sections.last != item.section { sections.append(item.section) }
        #expect(sections == [
            "Administration", "Appearance", "Playback", "Sleep timer", "Library", "Listening stats", "Downloads",
            "Account", "About"
        ])
    }

    @Test func signOutLeadsAccount() {
        #expect(everything.first { $0.section == "Account" }?.id == .signOut)
    }

    @Test func onlyADeeperRowHasAPath() throws {
        for item in everything {
            let isNamedLikeItsGroup = item.id == .ratingSources || item.id == .storeRegion
            #expect(item.path.isEmpty == (item.page == .settings || isNamedLikeItsGroup), "\(item.id)")
        }
        #expect(try item(.signOutOtherDevices).path == ["Account", "Devices"])
        #expect(try item(.registration).path == ["Administration", "Server settings"])
        #expect(try item(.timeZoneAutomatic).path == ["Listening stats", "Time zone"])
    }

    /// Each of these is named by the heading it sits under, so its result has no path.
    @Test func aSettingNamedLikeItsGroupDoesNotRepeatIt() throws {
        #expect(try item(.ratingSources).path.isEmpty)
        #expect(try item(.storeRegion).path.isEmpty)
    }

    /// Results stand under their group's heading, so a path of nothing but that heading would say it twice.
    @Test func noPathOnlyRepeatsItsHeading() {
        for item in everything {
            #expect(item.path != [item.section], "\(item.id)")
            #expect(SettingsFixture.result(item.id).path == item.path, "\(item.id)")
        }
    }

    /// Settings doesn't know the server's registration policy, and the line under that row is the policy.
    @Test func registrationHasNoDescription() throws {
        #expect(try item(.registration).detail == nil)
    }

    @Test func logsAreListedOnlyWhileThereAreSome() {
        let none = SettingsIndex.items(SettingsIndexState(isBedtimeOn: true, hasLogFiles: false))
        #expect(!none.contains { $0.id == .logs })
        #expect(everything.last?.id == .logs)
    }

    /// Bedtime's hours stay listed while it is off, since the shared search turns their words into its switch.
    @Test func bedtimeReadsAsItsRowDoesOnAndOff() throws {
        let off = SettingsIndex.items(SettingsIndexState(isBedtimeOn: false, hasLogFiles: true))
        #expect(try item(.bedtime).detail == String(localized: "settings.bedtime_on_hint"))
        #expect(off.first { $0.id == .bedtime }?.detail == String(localized: "settings.bedtime_off_hint"))
        #expect(off.map(\.id) == everything.map(\.id))
    }

    @Test func everyNotificationTypeWithANameLeadsToItsOwnSetting() throws {
        let types = [
            "campfire_invite", "registration_decision", "registration_approval", "hardcover_reconnect",
            "hardcover_api_token_unusable"
        ]
        let settings = try types.map { type in
            let row = try #require(NotificationPrefRowModel(from: NotificationPreferenceDto(
                type: type, preference: NotificationPreference(inApp: true, push: true), pushEligible: true
            )))
            let setting = try #require(row.setting)
            #expect(try item(setting).title == row.displayName)
            return setting
        }
        #expect(settings == everything.filter { $0.page == .notifications }.map(\.id))
    }
}

/// What a match looks like: the right letters in bold, whatever script or symbol is around them.
@Suite("Settings search emphasis")
struct SettingEmphasisTests {
    private func bold(_ ranges: [Range<Int>], _ text: String) -> [String] {
        let styled = SettingEmphasis.apply(ranges, to: text)
        #expect(String(styled.characters) == text)
        return styled.runs
            .filter { $0.inlinePresentationIntent == .stronglyEmphasized }
            .map { String(styled[$0.range].characters) }
    }

    @Test func theMatchedLettersAreBold() {
        #expect(bold([0..<3], "Sleep after") == ["Sle"])
        #expect(bold([10..<13, 0..<5], "Where the sleep timer") == ["Where", "sle"])
        #expect(bold([], "Sleep after").isEmpty)
    }

    /// The offsets count UTF-16 units: an emoji before the match is two of them, an accent of its own is one.
    @Test func offsetsAreUTF16Units() {
        #expect(bold([3..<6], "😴 Sleep") == ["Sle"])
        #expect(bold([0..<5], "Re\u{301}gion") == ["Re\u{301}gi"])
    }

    @Test func halfACharacterTakesTheWholeOne() {
        #expect(bold([1..<2], "😴 Sleep") == ["😴"])
        #expect(bold([0..<2], "Re\u{301}gion") == ["Re\u{301}"])
    }

    @Test func rangesOutsideTheTextAreLeftOut() {
        #expect(bold([3..<99, 20..<21, -2..<1], "Sleep").isEmpty)
        #expect(bold([2..<2], "Sleep").isEmpty)
    }
}

/// A landing happens once, and a saved window never repeats it.
@Suite("Setting arrivals")
struct SettingArrivalTests {
    @Test func anArrivalIsGoodForOneLanding() {
        let arrival = SettingArrival(.bedtime)
        #expect(arrival.take())
        #expect(!arrival.take())
    }

    /// Looking for the same setting twice is two trips.
    @Test func eachChoiceIsItsOwnTrip() {
        #expect(SettingArrival(.bedtime) != SettingArrival(.bedtime))
    }

    @Test func destinationsForgetTheArrivalWhenSaved() throws {
        func saved<D: Codable>(_ destination: D) throws -> (String?, D) {
            let data = try JSONEncoder().encode(destination)
            return (String(bytes: data, encoding: .utf8), try JSONDecoder().decode(D.self, from: data))
        }
        let arrival = SettingArrival(.signOutOtherDevices)
        let devices = try saved(DevicesDestination(arrival: arrival))
        #expect(devices.0 == "{}")
        #expect(devices.1.arrival == nil)
        #expect(try saved(TimeZoneDestination(arrival: arrival)).0 == "{}")
        #expect(try saved(NotificationPrefsDestination(arrival: arrival)).0 == "{}")
        #expect(try saved(HardcoverDestination(arrival: arrival)).0 == "{}")
        let admin = try saved(AdminDestination(focus: .hardcoverToken, arrival: arrival))
        #expect(admin.1 == AdminDestination(focus: .hardcoverToken))
    }

    @Test func aResultOpensItsPageOnTheSelectedTab() {
        for page in SettingPage.allCases {
            let shell = MainShellModel()
            shell.open(page, landingOn: SettingArrival(.devices))
            #expect(shell.path(for: .home).count == (page == .settings ? 0 : 1))
            // A path that can't be saved would drop the window's whole place.
            #expect(shell.path(for: .home).codable != nil)
        }
    }

    // MARK: Waiting for the page

    /// Rating sources and Hardcover come in after the other server settings, and push what is below them down. When
    /// they fail to load, the page is as ready as it will get.
    @Test func administrationIsReadyOnceEverySectionIsIn() {
        #expect(AdminView.settingContent(.loading) == .loading)
        let waiting = SettingsFixture.server(ratingSources: [], hardcover: nil, areSourcesSettled: false)
        #expect(AdminView.settingContent(.ready(waiting)) == .loading)
        let halfway = SettingsFixture.server(hardcover: nil, areSourcesSettled: false)
        #expect(AdminView.settingContent(.ready(halfway)) == .loading)
        #expect(AdminView.settingContent(.ready(SettingsFixture.server())) == .ready)
        let failed = SettingsFixture.server(ratingSources: [], hardcover: nil)
        #expect(AdminView.settingContent(.ready(failed)) == .ready)
        #expect(AdminView.settingContent(.error(message: "No answer.")) == .ready)
    }

    @Test func aListWaitsForItsRows() {
        #expect(DevicesPhase.loading.settingContent == .loading)
        #expect(DevicesPhase.error("No answer.").settingContent == .loading)
        #expect(DevicesPhase.ready(devices: [], signingOut: [], signingOutOthers: false).settingContent == .ready)
        #expect(NotificationPrefsPhase.loading.settingContent == .loading)
        #expect(NotificationPrefsPhase.ready([]).settingContent == .ready)
    }

    // MARK: What VoiceOver hears

    @Test func theCountIsSpoken() {
        let row = SettingsFixture.result(.bedtime)
        #expect(SettingsSearchPhase.idle.announcement == nil)
        #expect(SettingsSearchPhase.waiting.announcement == String(localized: "settings_search.waiting_title"))
        #expect(SettingsSearchPhase.noMatches(query: "podcast").announcement == "No settings match “podcast”")
        #expect(SettingsSearchPhase.results([.init(section: "A", rows: [row])]).announcement == "1 result")
        #expect(SettingsSearchPhase.results([
            .init(section: "A", rows: [row]), .init(section: "B", rows: [row, row])
        ]).announcement == "3 results")
    }
}
