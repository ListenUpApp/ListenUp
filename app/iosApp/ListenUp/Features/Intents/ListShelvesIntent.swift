import AppIntents
import Foundation

/// "List My Shelves" — the listener's own shelves, most recently changed first; never a collection and never
/// another listener's shelf. The counterpart of Android's `listMyShelves`.
struct ListShelvesIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.shelves_title"
    static let description = IntentDescription("intents.shelves_description")

    @Dependency var assistant: any ListeningAssistant

    @MainActor
    func perform() async throws -> some ReturnsValue<[ShelfEntity]> & ProvidesDialog {
        let shelves = try await assistant.ownShelves()
        let dialog: LocalizedStringResource = shelves.isEmpty
            ? .intentsShelvesNone
            : .intentsShelvesSome(ListFormatter.localizedString(byJoining: shelves.map(\.name)))
        return .result(value: shelves, dialog: IntentDialog(dialog))
    }
}
