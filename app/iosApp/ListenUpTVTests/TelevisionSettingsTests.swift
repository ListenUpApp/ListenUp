import Testing
@testable import ListenUpTV

@Suite("TelevisionSettings")
struct TelevisionSettingsTests {
    /// An older server ignores Off, and the row would say something that isn't so.
    @Test func offIsLeftOutWhereTheServerCannotKeepIt() {
        #expect(TelevisionSettings.sleepChoices([nil, 15, 30], current: 15, canTurnOff: false) == [15, 30])
        #expect(TelevisionSettings.sleepChoices([nil, 15, 30], current: 15, canTurnOff: true) == [nil, 15, 30])
    }

    /// Without it no row would be ticked.
    @Test func offStaysWhereItIsWhatTheyHave() {
        #expect(TelevisionSettings.sleepChoices([nil, 15], current: nil, canTurnOff: false) == [nil, 15])
    }

    @Test func theServerIsNamedByWhatIsKnown() {
        #expect(TelevisionSettings.server(name: "Home", version: "0.21.4") == "Home · 0.21.4")
        #expect(TelevisionSettings.server(name: "", version: "0.21.4") == "0.21.4")
        #expect(TelevisionSettings.server(name: nil, version: nil) == nil)
    }

    @Test func skipsAreInMinutesOnlyWhereTheyAreWhole() {
        #expect(TelevisionSettings.length(ofSkip: 10) == "10 Seconds")
        #expect(TelevisionSettings.length(ofSkip: 60) == "1 Minute")
        #expect(TelevisionSettings.length(ofSkip: 90) == "90 Seconds")
    }
}
