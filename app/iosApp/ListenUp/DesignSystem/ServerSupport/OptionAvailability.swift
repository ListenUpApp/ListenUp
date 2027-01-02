import Foundation
import Shared

/// Whether an option that needs something of the server can be used: the shared `FeatureAvailability` as a native
/// value.
///
/// An option that isn't `available` stays where it is, grayed, with `reason` under it. It shows the value it has,
/// changes nothing, and explains itself when it is tapped (`ExplainedOption`).
enum OptionAvailability: Hashable {
    case available
    /// The server is too old. `needed` is the first version that can do it, nil while no release can.
    case needsNewerServer(needed: String?, running: String, isAdmin: Bool)
    /// The server was never reached, so nobody knows yet what it can do.
    case serverUnknown

    init(_ availability: any FeatureAvailability) {
        switch availability.sealedType() {
        case .available:
            self = .available
        case .needsNewerServer(let type):
            let needs = type.value
            self = .needsNewerServer(
                needed: needs.neededVersion, running: needs.serverVersion, isAdmin: needs.isAdmin
            )
        case .serverUnknown:
            self = .serverUnknown
        }
    }

    var isAvailable: Bool { self == .available }

    /// The one line under the option, "Needs ListenUp server 0.9.21 or newer"; nil when it works.
    var reason: String? {
        switch self {
        case .available:
            nil
        case .needsNewerServer(let needed?, _, _):
            String(format: String(localized: "server_support.needs_version"), needed)
        case .needsNewerServer(nil, _, _):
            String(localized: "server_support.needs_newer")
        case .serverUnknown:
            String(localized: "server_support.needs_connection")
        }
    }
}

/// What the explanation calls an option.
enum ExplainedName: Equatable {
    /// By its own label, as the screen shows it.
    case label(String)
    /// The chapter editor's titles. Plural, so they have sentences of their own for a translation to follow.
    case partAndBookTitles
    /// Signing another device in, which is something to do rather than something to have.
    case signingInDevices
    /// Marking a book as narrated by AI: again something to do.
    case markingAiNarration
    /// Choosing by hand what becomes of the track that opens a part: something to do as well.
    case mergingByHand
    /// Adding part of a book to a reading order, and a book from outside the order's series: two more things to do.
    case addingPartOfBook
    case addingOutsideBooks

    /// New Reading Order, Add Books and the edits of a book in an order: commands, which read oddly in a sentence.
    static var readingOrderEditing: ExplainedName { .label(String(localized: "server_support.option_order_editing")) }
}

/// Why an option can't be used on the connected server, and who can change that.
struct ServerSupportExplanation: Equatable {
    let title: String
    let paragraphs: [String]

    /// Nil when there is nothing to explain.
    init?(_ name: ExplainedName, _ availability: OptionAvailability) {
        switch availability {
        case .available:
            return nil
        case .serverUnknown:
            title = String(localized: "server_support.explain_connect_title")
            paragraphs = [Self.unknown(name)]
        case .needsNewerServer(let needed, let running, let isAdmin):
            title = Self.title(name)
            paragraphs = [Self.fact(name, needed: needed, running: running), Self.remedy(name, isAdmin: isAdmin)]
        }
    }

    private static var signingIn: String { String(localized: "device_sign_in.row_option") }
    private static var markingAi: String { String(localized: "server_support.ai_narration_option") }
    private static var merging: String { String(localized: "server_support.part_opening_option") }
    private static var addingPart: String { String(localized: "server_support.book_parts_option") }
    private static var addingOutside: String { String(localized: "server_support.outside_books_option") }

    /// "Bedtime needs a newer server"
    private static func title(_ name: ExplainedName) -> String {
        switch name {
        case .label(let label): String(format: String(localized: "server_support.explain_title"), label)
        case .partAndBookTitles: String(localized: "server_support.titles_title")
        case .signingInDevices: title(.label(signingIn))
        case .markingAiNarration: title(.label(markingAi))
        case .mergingByHand: title(.label(merging))
        case .addingPartOfBook: title(.label(addingPart))
        case .addingOutsideBooks: title(.label(addingOutside))
        }
    }

    /// That the app can't tell yet whether the option works.
    private static func unknown(_ name: ExplainedName) -> String {
        switch name {
        case .label(let label): String(format: String(localized: "server_support.explain_connect"), label)
        case .partAndBookTitles: String(localized: "server_support.titles_connect")
        case .signingInDevices: String(localized: "device_sign_in.row_connect")
        case .markingAiNarration: String(localized: "server_support.ai_narration_connect")
        case .mergingByHand: String(localized: "server_support.part_opening_connect")
        case .addingPartOfBook: String(localized: "server_support.book_parts_connect")
        case .addingOutsideBooks: String(localized: "server_support.outside_books_connect")
        }
    }

    /// "This server runs ListenUp 0.9.1. Bedtime needs 0.9.21 or newer."
    private static func fact(_ name: ExplainedName, needed: String?, running: String) -> String {
        switch (name, needed) {
        case (.label(let label), let needed?):
            String(format: String(localized: "server_support.explain_version"), running, label, needed)
        case (.label(let label), nil):
            String(format: String(localized: "server_support.explain_newer"), running, label)
        case (.partAndBookTitles, let needed?):
            String(format: String(localized: "server_support.titles_version"), running, needed)
        case (.partAndBookTitles, nil):
            String(format: String(localized: "server_support.titles_newer"), running)
        case (.signingInDevices, _):
            fact(.label(signingIn), needed: needed, running: running)
        case (.markingAiNarration, _):
            fact(.label(markingAi), needed: needed, running: running)
        case (.mergingByHand, _):
            fact(.label(merging), needed: needed, running: running)
        case (.addingPartOfBook, _):
            fact(.label(addingPart), needed: needed, running: running)
        case (.addingOutsideBooks, _):
            fact(.label(addingOutside), needed: needed, running: running)
        }
    }

    /// What to do about it: an admin can update the server, anyone else can ask.
    private static func remedy(_ name: ExplainedName, isAdmin: Bool) -> String {
        switch (isAdmin, name) {
        case (false, _): String(localized: "server_support.explain_member")
        case (true, .label(let label)): String(format: String(localized: "server_support.explain_admin"), label)
        case (true, .partAndBookTitles): String(localized: "server_support.titles_admin")
        case (true, .signingInDevices): String(localized: "device_sign_in.row_admin")
        case (true, .markingAiNarration): String(localized: "server_support.ai_narration_admin")
        case (true, .mergingByHand): String(localized: "server_support.part_opening_admin")
        case (true, .addingPartOfBook): String(localized: "server_support.book_parts_admin")
        case (true, .addingOutsideBooks): String(localized: "server_support.outside_books_admin")
        }
    }
}
