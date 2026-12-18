#if os(iOS)
import AppIntents

/// Toggles play/pause from Siri or Shortcuts. `LiveActivityIntent.perform()`
/// runs in the app's process, where `playback` resolves to the app's player.
public struct TogglePlaybackIntent: LiveActivityIntent {
    public static let title: LocalizedStringResource = "Play or Pause"

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    public func perform() async throws -> some IntentResult {
        await playback.togglePlayPause()
        return .result()
    }
}

/// Skips playback forward by the user's configured interval.
public struct SkipForwardIntent: LiveActivityIntent {
    public static let title: LocalizedStringResource = "Skip Forward"

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    public func perform() async throws -> some IntentResult {
        await playback.skipForward()
        return .result()
    }
}

/// Skips playback backward by the user's configured interval.
public struct SkipBackwardIntent: LiveActivityIntent {
    public static let title: LocalizedStringResource = "Skip Backward"

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    public func perform() async throws -> some IntentResult {
        await playback.skipBackward()
        return .result()
    }
}

/// Resumes the user's most-recently-played in-progress audiobook — "Resume my book
/// in ListenUp" (no book name) and the Control Center / Lock Screen resume button.
///
/// Resumes through the shared `PlaybackControlling` seam, which plays the loaded book, else the
/// latest book in progress (the same "Continue Listening" source the Home screen renders), and
/// says which book it is playing, or still starting when it is slow to load: a book that can't play
/// is refused in the shared error's words, and with nothing to resume it throws a spoken,
/// user-facing error.
///
/// A `LiveActivityIntent` (not `AudioPlaybackIntent`): like the other package controls,
/// `perform()` runs in the app's process, so the Control Center button reaches the real
/// player. `openAppWhenRun` opens the app so cold-start playback can foreground the player.
public struct ResumePlaybackIntent: LiveActivityIntent {
    public static let title: LocalizedStringResource = "Resume Audiobook"
    public static let openAppWhenRun = true

    @Dependency public var playback: any PlaybackControlling

    public init() {}

    @MainActor
    public func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let start = try await playback.resume() else {
            throw ResumePlaybackError.nothingToResume
        }
        return .result(dialog: start.dialog)
    }
}

extension StartedBook {
    /// What Siri says once a book is started: that it's playing, or, when it's still loading, that
    /// it's starting — true either way, since a slow start goes on to play when ready.
    public var spokenAnswer: LocalizedStringResource {
        isStillStarting ? "Starting \(spokenTitle)…" : "Playing \(spokenTitle)."
    }

    /// `spokenAnswer`, as the intent's dialog.
    public var dialog: IntentDialog { IntentDialog(spokenAnswer) }
}

/// "Set a sleep timer in ListenUp" — a countdown of `minutes` (default 30, as on Android), or until the
/// current chapter ends, on the book in ListenUp's player, which after a restart is the most recent book
/// in progress. The answer names that book.
///
/// With nothing loaded it first resumes the most recent book, as the Android launcher shortcut does, and
/// the timer waits until the player holds that book (`resumedBookId`), so it never lands on another.
/// With nothing to resume it throws the same spoken error as `ResumePlaybackIntent` and sets no timer.
///
/// The two parameters are one choice: `untilEndOfChapter` on means the chapter's end, and `minutes`, which
/// always holds a value here (its default keeps "set a sleep timer" one step, as on Android), is not sent —
/// and the summary hides it (https://developer.apple.com/documentation/appintents/parametersummary). So the
/// "minutes or the end of the chapter, not both" refusal Android's assistant can meet has no iOS form; every
/// other refusal (a chapterless book's chapter end) is the shared rule's (`IntentRefusal`).
///
/// This package has no string catalog, so its titles, summaries and dialog are English literals, as its
/// sibling intents' are.
public struct SleepTimerIntent: LiveActivityIntent {
    public static let title: LocalizedStringResource = "Set Sleep Timer"
    public static let openAppWhenRun = true

    @Parameter(title: "Minutes", default: 30, inclusiveRange: (1, 720))
    public var minutes: Int

    @Parameter(title: "Until End of Chapter", default: false)
    public var untilEndOfChapter: Bool

    @Dependency public var playback: any PlaybackControlling

    public static var parameterSummary: some ParameterSummary {
        When(\.$untilEndOfChapter, .equalTo, true) {
            Summary("Sleep at the end of the chapter") {
                \.$untilEndOfChapter
            }
        } otherwise: {
            Summary("Sleep in \(\.$minutes) minutes") {
                \.$untilEndOfChapter
            }
        }
    }

    public init() {}

    @MainActor
    public func perform() async throws -> some IntentResult & ProvidesDialog {
        var resumedBookId: String?
        if !playback.hasLoadedBook {
            guard let resumed = try await playback.resume() else {
                throw ResumePlaybackError.nothingToResume
            }
            resumedBookId = resumed.bookId
        }
        let title = try await playback.setSleepTimer(
            minutes: untilEndOfChapter ? nil : minutes,
            untilEndOfChapter: untilEndOfChapter,
            resumedBookId: resumedBookId
        )
        return .result(dialog: Self.dialog(minutes: untilEndOfChapter ? nil : minutes, bookTitle: title))
    }

    /// What Siri says once the timer is set: how long, and on which book.
    static func dialog(minutes: Int?, bookTitle: String) -> IntentDialog {
        switch minutes {
        case nil: IntentDialog("Sleep timer set for the end of the chapter in \(bookTitle).")
        case 1: IntentDialog("Sleep timer set for 1 minute on \(bookTitle).")
        case let minutes?: IntentDialog("Sleep timer set for \(minutes) minutes on \(bookTitle).")
        }
    }
}

/// Failure surfaced to Siri / Shortcuts / Control Center when resume is requested but
/// the user has no in-progress book. `errorDescription` is what Siri speaks.
public enum ResumePlaybackError: Swift.Error, LocalizedError, Equatable {
    case nothingToResume

    public var errorDescription: String? {
        switch self {
        case .nothingToResume:
            return "There's nothing to resume. Start a book first."
        }
    }
}
#endif
