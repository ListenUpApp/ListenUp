import Foundation

/// What the widgets and the Control Center button show, as the app last wrote it. The app is the only writer: a widget
/// runs in its own process, with no library, player or string catalog to ask.
public struct WidgetSnapshot: Codable, Equatable, Sendable {
    public var content: WidgetContent
    /// When the app wrote it: what "playing" is still worth believing depends on it (see `WidgetMoment`).
    public var writtenAt: Date

    public init(content: WidgetContent, writtenAt: Date) {
        self.content = content
        self.writtenAt = writtenAt
    }
}

/// The states a widget has. A picture that was true when it was written, never a live meter.
public enum WidgetContent: Codable, Equatable, Sendable {
    /// Nobody is signed in: no book, and nothing left from whoever was.
    case signedOut
    /// Several people share the device and none of their libraries is open.
    case chooseProfile
    /// Signed in with no book in progress.
    case nothingPlayed
    case listening(WidgetListening)

    public var listening: WidgetListening? {
        if case .listening(let listening) = self { listening } else { nil }
    }

    public var isPlaying: Bool { listening?.isPlaying == true }

    /// The same content at rest.
    public var paused: WidgetContent {
        guard var listening else { return self }
        listening.isPlaying = false
        return .listening(listening)
    }

    /// Whether `other` differs from this by nothing but listening time passing.
    public func differsOnlyInTime(from other: WidgetContent) -> Bool {
        self != other && withoutTime == other.withoutTime
    }

    private var withoutTime: WidgetContent {
        guard var listening else { return self }
        listening.book = listening.book.withoutTime
        listening.upNext = listening.upNext.map { $0.withoutTime }
        return .listening(listening)
    }
}

/// A book to go on with, and the others in progress after it.
public struct WidgetListening: Codable, Equatable, Sendable {
    public var book: WidgetBook
    /// What the book calls the current chapter; nil for a book without chapters.
    public var chapter: String?
    public var isPlaying: Bool
    public var upNext: [WidgetBook]

    public init(book: WidgetBook, chapter: String?, isPlaying: Bool, upNext: [WidgetBook]) {
        self.book = book
        self.chapter = chapter
        self.isPlaying = isPlaying
        self.upNext = upNext
    }
}

/// A book as a widget draws it, its times already in the listener's words.
public struct WidgetBook: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    /// The book's title, or the name of the story in it that playing it goes on with.
    public let title: String
    /// The line under the title: the authors, or the book a story is from.
    public let authors: String
    /// The cover's file in the store, or nil for a book without one. The file may still be on its way.
    public let cover: String?
    /// How far through, `0...1`.
    public var progress: Double
    public var timeLeft: WidgetTimeLeft

    public init(
        id: String, title: String, authors: String, cover: String?, progress: Double, timeLeft: WidgetTimeLeft
    ) {
        self.id = id
        self.title = title
        self.authors = authors
        self.cover = cover
        self.progress = progress
        self.timeLeft = timeLeft
    }

    /// What VoiceOver reads for the book: title, the line under it and time left.
    public var spokenSummary: String {
        [title, authors, timeLeft.full].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    fileprivate var withoutTime: WidgetBook {
        var book = self
        book.progress = 0
        book.timeLeft = WidgetTimeLeft(full: "", short: "", shortest: "", milliseconds: 0)
        return book
    }
}

/// The time left, in the three lengths the sizes have room for.
public struct WidgetTimeLeft: Codable, Equatable, Sendable {
    /// "5 hr, 36 min left"
    public let full: String
    /// "5h 36m left"
    public let short: String
    /// "5h 36m"
    public let shortest: String
    /// The same as a number, for telling a move from listening.
    public let milliseconds: Int64

    public init(full: String, short: String, shortest: String, milliseconds: Int64) {
        self.full = full
        self.short = short
        self.shortest = shortest
        self.milliseconds = milliseconds
    }
}
