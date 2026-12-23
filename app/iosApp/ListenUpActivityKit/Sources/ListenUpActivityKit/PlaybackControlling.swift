/// The playback-control seam between the playback App Intents (in this package)
/// and the app's player. The package defines the protocol; the app provides the
/// implementation and registers it with `AppDependencyManager`.
@MainActor
public protocol PlaybackControlling: Sendable {
    func togglePlayPause()
    func skipForward()
    func skipBackward()

    /// Start playback of a specific book by id without waiting for it — the Home Screen quick
    /// action's path. Forwards to the app's `PlayerCoordinator`.
    func playBook(id: String)

    /// Play a book by id — the "Play <book> in ListenUp" App Intent's path, through the shared starter
    /// every platform's assistant uses — and return once it plays, or once the call's time runs out
    /// with it still loading (`StartedBook.isStillStarting`), which goes on to play when ready. A
    /// book this device doesn't have, or one held for review, is refused in the shared error's own
    /// words (`IntentRefusal`), so Siri never reports a start that didn't happen.
    func play(bookId: String) async throws -> StartedBook

    /// Resume listening — the loaded book, else the most recent book in progress — started and
    /// answered as `play(bookId:)` answers, or nil when there is nothing to resume.
    func resume() async throws -> StartedBook?

    /// Play a book from a widget or Control Center, answered as `play(bookId:)` answers. Returns once the widgets'
    /// snapshot says so too, because iOS redraws them the moment the intent ends.
    func playInPlace(bookId: String) async throws

    /// Pause what plays or is about to, and return once the widgets' snapshot says so. Nothing playing stays as it is.
    func pauseInPlace() async

    /// Show the Library, for "Start a book" in Control Center.
    func openLibrary()

    /// Whether a book is loaded or loading in the player (playing, paused, buffering or preparing).
    /// `false` when the player is idle or its last load failed — the sleep-timer intent then resumes
    /// the most recent book first, because a timer has nothing to count down against otherwise.
    var hasLoadedBook: Bool { get }

    /// Start a sleep timer of `minutes`, or until the current chapter ends (`untilEndOfChapter`, with
    /// `minutes` nil), on the book in the player, and return that book's title, so the answer says
    /// which book it timed. `resumedBookId` names a book `resume()` just started for the timer: the
    /// timer waits until the player holds that book, never landing on the one it held before. Refused
    /// as the shared rules refuse it (`IntentRefusal`) — a chapterless book has no chapter end.
    func setSleepTimer(minutes: Int?, untilEndOfChapter: Bool, resumedBookId: String?) async throws -> String
}

/// A book an App Intent started, and how far it had got when the intent answered.
public struct StartedBook: Equatable, Sendable {
    /// The book started.
    public let bookId: String
    /// Its title as Siri says it.
    public let spokenTitle: String
    /// Still loading when the intent answered: it plays once ready, and nothing called it off.
    public let isStillStarting: Bool

    public init(bookId: String, spokenTitle: String, isStillStarting: Bool) {
        self.bookId = bookId
        self.spokenTitle = spokenTitle
        self.isStillStarting = isStillStarting
    }
}
