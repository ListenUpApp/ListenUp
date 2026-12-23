#if os(iOS)
import AppIntents

/// The widget's Play: plays its book from where the listener left it, without opening the app.
///
/// An `AudioPlaybackIntent`, so iOS runs it in the app's process, starting that in the background when the app is
/// closed. It names the book rather than toggling: a widget that is behind must not pause what its Play was tapped for.
public struct PlayWidgetBookIntent: AudioPlaybackIntent {
    public static let title: LocalizedStringResource = "Play Audiobook"
    public static let isDiscoverable = false
    public static var supportedModes: IntentModes { .background }

    @Parameter(title: "Book")
    public var bookId: String

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    public init(bookId: String) {
        self.bookId = bookId
    }

    @MainActor
    public func perform() async throws -> some IntentResult {
        try await playback.playInPlace(bookId: bookId)
        return .result()
    }
}

/// The widget's Pause. Pauses what plays; with nothing playing it only lets the widget catch up.
public struct PauseWidgetBookIntent: AudioPlaybackIntent {
    public static let title: LocalizedStringResource = "Pause Audiobook"
    public static let isDiscoverable = false
    public static var supportedModes: IntentModes { .background }

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    @MainActor
    public func perform() async throws -> some IntentResult {
        await playback.pauseInPlace()
        return .result()
    }
}

/// The Control Center button: on plays its book, off pauses, both where the listener is. With no book to play it opens
/// the app at the Library instead.
public struct SetListeningIntent: SetValueIntent, AudioPlaybackIntent {
    public static let title: LocalizedStringResource = "Play or Pause Audiobook"
    public static let isDiscoverable = false
    public static var supportedModes: IntentModes { [.background, .foreground(.dynamic)] }

    /// Whether the book should play, as iOS sets it from the button.
    @Parameter(title: "Playing")
    public var value: Bool

    @Parameter(title: "Book")
    public var bookId: String?

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    public init(bookId: String?) {
        self.bookId = bookId
    }

    @MainActor
    public func perform() async throws -> some IntentResult {
        if !value {
            await playback.pauseInPlace()
        } else if let bookId {
            try await playback.playInPlace(bookId: bookId)
        } else {
            try await continueInForeground(alwaysConfirm: false)
            playback.openLibrary()
        }
        return .result()
    }
}
#endif
