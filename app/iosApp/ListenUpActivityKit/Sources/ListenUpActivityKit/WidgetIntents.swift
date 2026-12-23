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

/// The Control Center button: on plays its book, off pauses, both where the listener is. With no book to play it brings
/// the app to the front instead.
///
/// Apple opens the app from a control with an `OpenIntent` on a button. This control is a toggle whose book comes and
/// goes, a control's template can't switch between the two, and an `OpenIntent` would open the app for every Play. So
/// it asks for the foreground when it needs it, the way `IntentModes.ForegroundMode.dynamic` describes; iOS may ask the
/// listener first.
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
        switch ListeningRequest(isOn: value, bookId: bookId) {
        case .pause: await playback.pauseInPlace()
        case .play(let bookId): try await playback.playInPlace(bookId: bookId)
        case .openApp:
            // Throws when the listener or iOS says no; then nothing may wait for the next time the app is opened.
            if systemContext.currentMode == .background { try await continueInForeground(alwaysConfirm: false) }
            playback.openLibrary()
        }
        return .result()
    }
}

/// What a tap on the control asks for.
enum ListeningRequest: Equatable {
    case play(bookId: String)
    case pause
    /// There is no book to play.
    case openApp

    init(isOn: Bool, bookId: String?) {
        guard let bookId else {
            self = .openApp
            return
        }
        self = isOn ? .play(bookId: bookId) : .pause
    }
}
#endif
