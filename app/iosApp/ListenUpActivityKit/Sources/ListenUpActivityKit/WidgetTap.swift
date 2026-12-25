import Foundation

/// Where a tap on a widget leads, carried to the app as a URL.
///
/// The scheme is registered nowhere on purpose. iOS hands a widget's URL to the widget's own app whatever its scheme,
/// and no other app or web page can then open one to start a book.
public enum WidgetTap: Equatable, Sendable {
    /// The shown book: its player when it is loaded, else its page.
    case book(id: String)
    /// A Continue Listening row: play that book and show the player.
    case play(bookId: String)
    /// "Start a book".
    case library
    /// "Sign in to ListenUp": the app opens on sign-in by itself.
    case signIn
    /// "Choose a profile": the app opens on the list of people by itself.
    case chooseProfile

    private static let scheme = "listenup-widget"

    public var url: URL {
        let target: (host: String, bookId: String?) = switch self {
        case .book(let id): ("book", id)
        case .play(let bookId): ("play", bookId)
        case .library: ("library", nil)
        case .signIn: ("sign-in", nil)
        case .chooseProfile: ("profiles", nil)
        }
        var components = URLComponents()
        components.scheme = Self.scheme
        components.host = target.host
        if let bookId = target.bookId { components.queryItems = [URLQueryItem(name: "id", value: bookId)] }
        guard let url = components.url else { preconditionFailure("A scheme, a host and a query always make a URL") }
        return url
    }

    /// The tap `url` carries, or nil when it is not a widget's.
    public init?(url: URL) {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              components.scheme == Self.scheme
        else { return nil }
        let id = components.queryItems?.first { $0.name == "id" }?.value ?? ""
        switch components.host ?? "" {
        case "book" where !id.isEmpty: self = .book(id: id)
        case "play" where !id.isEmpty: self = .play(bookId: id)
        case "library": self = .library
        case "sign-in": self = .signIn
        case "profiles": self = .chooseProfile
        default: return nil
        }
    }
}
