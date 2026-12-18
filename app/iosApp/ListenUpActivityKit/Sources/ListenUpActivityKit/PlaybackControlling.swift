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

    /// Play a book by id and return once it plays — the "Play <book> in ListenUp" App Intent's path,
    /// through the shared starter every platform's assistant uses. A book this device doesn't have,
    /// one held for review, or one that doesn't start in time is refused in the shared error's own
    /// words (`IntentRefusal`), so Siri never reports a start that didn't happen.
    func play(bookId: String) async throws

    /// Resume listening — the loaded book, else the most recent book in progress — and return the
    /// resumed book's id once it plays, or nil when there is nothing to resume. A book that can't
    /// play is refused as `play(bookId:)` refuses it.
    func resume() async throws -> String?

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
