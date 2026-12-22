import SwiftUI
import Shared

/// Observes the shared `SettingsSearchViewModel`: hands it this device's settings and what is typed, and maps what it
/// finds to native rows.
///
/// Held by Settings for as long as Settings is open, the pages under it included, so coming back from one finds the
/// results as they were.
@Observable
final class SettingsSearchObserver {
    private(set) var phase: SettingsSearchPhase = .idle

    /// What is in the field. The field writes here, not to the shared flow, so a keystroke never waits for its echo.
    var query = "" {
        didSet { if query != oldValue { viewModel.setQuery(query: query) } }
    }

    private var items: [SettingId: SettingItem] = [:]

    private let viewModel: SettingsSearchViewModel
    private let bridge = FlowBridge()

    init(viewModel: SettingsSearchViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
    }

    /// What to show in place of Settings, or nil to show Settings: nothing typed, or no answer to it yet.
    var results: SettingsSearchPhase? {
        let isBlank = query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return isBlank || phase == .idle ? nil : phase
    }

    /// The settings this device has, in the order Settings shows them.
    func setItems(_ items: [SettingItem]) {
        self.items = Dictionary(uniqueKeysWithValues: items.map { ($0.id, $0) })
        viewModel.setEntries(entries: items.map(\.entry))
    }

    func apply(_ state: any SettingsSearchUiState) {
        phase = switch state.sealedType() {
        case .idle: .idle
        case .waiting: .waiting
        case .noMatches(let none): .noMatches(query: none.value.query)
        case .results(let results): .results(results.value.groups.map { group in
            SettingResultGroup(
                section: group.section,
                rows: group.matches.compactMap { match in
                    items[match.id].map { SettingResultRow(match, item: $0) }
                }
            )
        })
        }
    }
}

/// What Search in Settings shows, native, so a list never re-reads the bridged state.
enum SettingsSearchPhase: Equatable {
    case idle
    /// Only a Hardcover setting could match, and the server hasn't said whether this listener has it.
    case waiting
    case noMatches(query: String)
    case results([SettingResultGroup])

    /// What VoiceOver hears once typing pauses; nil while there is nothing to say.
    var announcement: String? {
        switch self {
        case .idle:
            return nil
        case .waiting:
            return String(localized: "settings_search.waiting_title")
        case .noMatches(let query):
            return String(format: String(localized: "settings_search.no_matches"), query)
        case .results(let groups):
            let count = groups.reduce(0) { $0 + $1.rows.count }
            return count == 1
                ? String(localized: "settings_search.result_count_one")
                : String(format: String(localized: "settings_search.result_count"), Int32(count))
        }
    }
}

/// The results under one of Settings' headings.
struct SettingResultGroup: Equatable, Identifiable {
    let section: String
    let rows: [SettingResultRow]

    var id: String { section }
}

/// One result, ready to draw: the matched words emphasised, and where it leads.
struct SettingResultRow: Equatable, Identifiable {
    let id: SettingId
    let title: AttributedString
    let detail: AttributedString?
    /// "Account, Devices", for a row on a deeper page; empty when there is nothing to add to the heading above it.
    let path: [String]
    /// The keyword that found it, when its own words didn't.
    let matchedKeyword: String?
    let look: SettingLook
    let page: SettingPage

    init(_ match: SettingMatch, item: SettingItem) {
        id = item.id
        title = SettingEmphasis.apply(match.titleEmphasis.map(SettingEmphasis.offsets), to: match.title)
        detail = match.descriptionText.map {
            SettingEmphasis.apply(match.descriptionEmphasis.map(SettingEmphasis.offsets), to: $0)
        }
        path = item.path
        matchedKeyword = match.matchedKeyword
        look = item.look
        page = item.page
    }
}

/// Turns the shared search's emphasis, counted in UTF-16 units, into bold text.
enum SettingEmphasis {
    static func offsets(_ range: EmphasisRange) -> Range<Int> {
        let start = Int(range.start)
        return start..<max(start, Int(range.end))
    }

    /// `text` with `ranges` in bold, in the primary colour so they also stand out of a grey line. A range outside the
    /// text is left out, and one that cuts a character in two takes the whole character.
    static func apply(_ ranges: [Range<Int>], to text: String) -> AttributedString {
        var result = AttributedString(text)
        let units = text.utf16
        for range in ranges where range.lowerBound >= 0 && !range.isEmpty && range.upperBound <= units.count {
            let start = units.index(units.startIndex, offsetBy: range.lowerBound)
            let end = units.index(units.startIndex, offsetBy: range.upperBound)
            let whole = text.rangeOfComposedCharacterSequences(for: start..<end)
            guard
                let lower = AttributedString.Index(whole.lowerBound, within: result),
                let upper = AttributedString.Index(whole.upperBound, within: result)
            else { continue }
            result[lower..<upper].inlinePresentationIntent = .stronglyEmphasized
            result[lower..<upper].foregroundColor = .primary
        }
        return result
    }
}
