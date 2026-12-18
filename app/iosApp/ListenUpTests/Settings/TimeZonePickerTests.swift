import Foundation
import Shared
import Testing
@testable import ListenUp

/// The zone list's sections and wording for a query: Current location before a search, every zone or the counted
/// matches, and what an empty search says.
@Suite("TimeZonePicker")
struct TimeZonePickerTests {
    private let london = TimeZoneEntry(id: "Europe/London", city: "London", region: "Europe", offsetLabel: "GMT+0")
    private let newYork =
        TimeZoneEntry(id: "America/New_York", city: "New York", region: "America", offsetLabel: "GMT−5")
    private let tokyo = TimeZoneEntry(id: "Asia/Tokyo", city: "Tokyo", region: "Asia", offsetLabel: "GMT+9")

    private func content(_ query: String, selectedId: String? = "Europe/London") -> TimeZonePickerContent {
        TimeZonePickerContent(
            entries: [london, newYork, tokyo],
            query: query,
            selectedId: selectedId,
            deviceZone: ZoneValue(london))
    }

    @Test func beforeASearchTheDevicesZoneLeadsThenEveryZone() {
        let content = content("")
        #expect(content.currentLocation == ZoneValue(london))
        #expect(content.header == "All time zones")
        #expect(content.rows.map(\.city) == ["London", "New York", "Tokyo"])
        #expect(content.noMatchMessage == nil)
    }

    @Test func theChosenZoneIsCheckedWhereverItAppears() {
        let content = content("", selectedId: "Asia/Tokyo")
        #expect(content.isSelected(ZoneValue(tokyo)))
        #expect(!content.isSelected(ZoneValue(london)))
    }

    @Test func aSearchListsOnlyTheMatchesUnderACount() {
        let content = content("tok")
        #expect(content.currentLocation == nil)
        #expect(content.header == "1 match")
        #expect(content.rows.map(\.id) == ["Asia/Tokyo"])
    }

    @Test func severalMatchesAreCountedInThePlural() {
        #expect(content("o").header == "3 matches")
    }

    /// People type "-" for the minus sign the offsets show; the shared search reads it as one.
    @Test func aTypedHyphenFindsAWestwardOffset() {
        #expect(content("GMT-5").rows.map(\.id) == ["America/New_York"])
    }

    @Test func aSearchThatMatchesNothingSaysSo() {
        let content = content("  Narnia ")
        #expect(content.header == nil)
        #expect(content.rows.isEmpty)
        #expect(content.currentLocation == nil)
        #expect(content.noMatchMessage == "No time zones match “Narnia”")
    }

    @Test func aBlankQueryIsNoSearch() {
        #expect(content("   ").currentLocation == ZoneValue(london))
    }
}
