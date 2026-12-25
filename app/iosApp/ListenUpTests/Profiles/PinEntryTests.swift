import Testing
@testable import ListenUp

@Suite("PIN entry")
struct PinEntryTests {
    @Test func theFourthDigitGivesThePin() {
        let entry = PinEntry()
        #expect([4, 7, 1].map { entry.type($0) } == [nil, nil, nil])
        #expect(entry.type(9) == "4719")
        #expect(entry.type(3) == nil)
        #expect(entry.count == 4)
    }

    @Test func deletingTakesTheLastDigit() {
        let entry = PinEntry()
        _ = entry.type(4)
        _ = entry.type(7)
        entry.delete()
        #expect(entry.digits == "4")
        entry.delete()
        entry.delete()
        #expect(entry.digits.isEmpty)
    }

    @Test func aFieldsTextBecomesDigitsWhateverTheKeyboard() {
        let entry = PinEntry()
        #expect(entry.fieldChanged(to: "4") == nil)
        // Arabic-Indic digits, and something that is no digit.
        #expect(entry.fieldChanged(to: "4٧x") == nil)
        #expect(entry.digits == "47")
        #expect(entry.fieldChanged(to: "4") == nil)
        #expect(entry.digits == "4")
        #expect(entry.fieldChanged(to: "47199") == "4719")
    }

    @Test func aWrongPinShowsThenEmpties() async {
        let entry = PinEntry()
        [1, 2, 3, 4].forEach { _ = entry.type($0) }
        #expect(!entry.showsProblem)

        let rejecting = Task { await entry.rejected() }
        await awaitObservation { entry.isWrong }
        #expect(entry.count == 4)
        await rejecting.value

        #expect(entry.digits.isEmpty)
        #expect(!entry.isWrong)
        #expect(entry.showsProblem)
        #expect(entry.rejections == 1)
    }

    /// Someone quick doesn't wait for the wrong digits to leave.
    @Test func typingWhileWrongDigitsShowStartsAfresh() async {
        let entry = PinEntry()
        [1, 2, 3, 4].forEach { _ = entry.type($0) }
        let rejecting = Task { await entry.rejected() }
        await awaitObservation { entry.isWrong }

        #expect(entry.type(5) == nil)
        await rejecting.value

        #expect(entry.digits == "5")
        #expect(!entry.showsProblem)
    }

    /// Coming back to a keypad whose last try was wrong says so, without a shake over nothing.
    @Test func aProblemFromBeforeOnlyShowsItsWords() async {
        let entry = PinEntry()
        await entry.rejected()
        #expect(entry.showsProblem)
        #expect(entry.rejections == 0)
    }
}
