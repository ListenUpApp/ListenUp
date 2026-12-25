/// What the control says and does.
public struct NowListeningControlState: Equatable, Sendable {
    public let title: String
    public let bookId: String?
    public let isPlaying: Bool
    private let idleStatus: String

    public init(_ content: WidgetContent?) {
        switch content {
        case .listening(let listening):
            title = listening.book.title
            bookId = listening.book.id
            isPlaying = listening.isPlaying
            idleStatus = "Paused"
        case .signedOut:
            title = "Sign in to ListenUp"
            bookId = nil
            isPlaying = false
            idleStatus = "Opens the app"
        case .chooseProfile:
            title = "Choose a profile"
            bookId = nil
            isPlaying = false
            idleStatus = "Opens the app"
        case .nothingPlayed, nil:
            title = "Start a book"
            bookId = nil
            isPlaying = false
            idleStatus = "Pick from your library"
        }
    }

    public func status(isPlaying: Bool) -> String { isPlaying && bookId != nil ? "Playing" : idleStatus }

    public func symbol(isPlaying: Bool) -> String {
        guard bookId != nil else { return "book.closed.fill" }
        return isPlaying ? "pause.fill" : "play.fill"
    }
}
