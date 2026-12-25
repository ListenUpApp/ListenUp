import Foundation

/// The digits of one PIN typed so far. In memory only, and never shown.
@Observable
final class PinEntry {
    static let length = 4
    /// How long wrong digits stay, in the error colour, before they empty.
    static let wrongShowsFor: Duration = .milliseconds(450)

    private(set) var digits = ""
    /// The digits showing were wrong and are about to empty.
    private(set) var isWrong = false
    /// Nothing was typed since the last problem, so its words still stand.
    private(set) var showsProblem = true
    /// Counts the PINs that were wrong: each is felt and shaken once.
    private(set) var rejections = 0

    var count: Int { digits.count }
    private var isFull: Bool { count == Self.length }

    /// Types `digit`. Returns the PIN once it is whole.
    func type(_ digit: Int) -> String? {
        if isWrong { clear() }
        guard !isFull, (0...9).contains(digit) else { return nil }
        showsProblem = false
        digits += String(digit)
        return isFull ? digits : nil
    }

    func delete() {
        if isWrong { clear() } else { digits = String(digits.dropLast()) }
    }

    func clear() {
        isWrong = false
        digits = ""
    }

    /// Another PIN is asked for.
    func startOver() {
        clear()
        showsProblem = true
    }

    /// What a text field holding these digits now says. Returns the PIN once it is whole.
    func fieldChanged(to text: String) -> String? {
        let typed = text.compactMap(\.wholeNumberValue)
        if typed.count < count {
            delete()
            return nil
        }
        var pin: String?
        for digit in typed.dropFirst(count) { pin = type(digit) ?? pin }
        return pin
    }

    /// The digits were wrong: they show it, then empty.
    func rejected() async {
        showsProblem = true
        guard isFull else { return }
        isWrong = true
        rejections += 1
        try? await Task.sleep(for: Self.wrongShowsFor)
        if isWrong { clear() }
    }
}
