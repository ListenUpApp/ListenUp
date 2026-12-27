import Foundation

/// The audio transport the coordinator drives. `AudioEngine` is the production
/// conformer; `FakePlaybackEngine` the test double. Platform-neutral — no
/// AVFoundation types cross this boundary, so it ports to macOS/watchOS as-is.
nonisolated protocol PlaybackEngine: Sendable {
    /// The engine's event stream. Created once at init; consumed once.
    nonisolated var events: AsyncStream<AudioEngineEvent> { get }
    /// Configure the session, enqueue `segments`, and seek to `startPositionMs` before
    /// returning. Returns `true` once the first item is ready and positioned; `false` on a
    /// configuration/queue failure or readiness timeout (a `.failed` event is emitted on
    /// those paths). The caller starts playback with `play()` only after a `true` result.
    func load(segments: [AudioSegment], startPositionMs: Int64) async -> Bool
    func play() async
    func pause() async
    func seek(toMs positionMs: Int64) async
    /// Stop by itself at `positionMs`, a whole-book position, and emit `.reachedStop`; nil for a book that plays to its
    /// end. Each `load` starts without one. A `seek` or `play` from there plays on.
    func setStop(atMs positionMs: Int64?) async
    func setRate(_ newRate: Float) async
    /// Linear output gain 0.0...1.0. Used for the sleep-timer fade-out.
    func setVolume(_ volume: Float) async
    /// Above-unity gain stage (dB) for the volume-boost feature. A separate stage from
    /// `setVolume`'s 0...1 sleep-timer fade — the two compose rather than replace each other.
    func setGainDb(_ db: Float) async
    /// The R128 loudness gain the engine has measured for the current book so far, or `nil`
    /// while there isn't enough audio to measure. Refines as playback covers more of the book.
    func currentMeasuredGainDb() async -> Float?
    /// Deactivate the shared audio session so other apps' audio can resume.
    func deactivateSession() async
    /// Unload the current book: stop playback, drop every per-item observer, empty the queue.
    /// The engine stays REUSABLE — a later `load` works. This is what "close book" and sign-out
    /// need; `release()` is the terminal variant, for when the profile closes.
    func unload() async
    /// Re-assert the shared audio session as active. Called before resuming
    /// after an interruption — some interruptions deactivate the session, and
    /// resuming into a dead session plays silence.
    func activateSession() async
    /// The system restarted its media services: every AVFoundation object this engine held is dead. Drop the
    /// loaded book and replace the player, so the next `load` runs on a live one. The session is configured
    /// again by that `load`.
    func rebuildAfterMediaServicesReset() async
    func release() async
}

// `@preconcurrency` because `Chapter` (a Swift Export-bridged KMP class) is not
// `Sendable`; this snapshot is built and consumed on the main actor, so treating
// the Shared-module `Sendable` gap as a warning is sound here.
@preconcurrency import Shared

/// A navigable series/contributor behind the playing book — the player overflow menu's
/// "Go to Series / Author / Narrator" targets. Native mirror of the shared `PlaybackNavRef`.
nonisolated struct ContributorNavRef: Sendable, Hashable, Identifiable {
    let id: String
    let name: String
    /// Their books in your library, for the byline menu ("14 books"); 0 where it isn't known.
    var bookCount = 0
}

/// Native, platform-neutral snapshot of a prepared book. The Kotlin adapter maps
/// the shared preparer's result into this so the protocol never leaks KMP types.
nonisolated struct PreparedPlayback: Sendable {
    let bookTitle: String
    let bookAuthor: String
    /// Comma-joined narrator(s); empty when the book has no narrator.
    let bookNarrator: String
    let coverPath: String?
    let resumeSpeed: Float
    /// Boost to start playback with: the book's custom boost, else the global default.
    /// Composes with `resumeSpeed` in the coordinator's gain math — a separate stage from
    /// `PlaybackEngine.setVolume`'s 0...1 sleep-timer fade.
    let resumeBoostDb: Float
    /// Client-measured R128 gain for this book (synced across devices), `nil` until measured.
    let measuredGainDb: Float?
    /// Server tag-read normalization gain (ReplayGain/iTunNORM), `nil` when the file carries no tag.
    let normalizationGainDb: Float?
    let resumePositionMs: Int64
    let chapters: [Chapter]
    let timeline: PreparedTimeline
    // Overflow-menu navigation targets. Defaulted so existing constructors (fakes/tests) compile
    // unchanged; only the Kotlin mapping populates them.
    // `var` (not `let`) so the synthesized memberwise init includes them with defaults — a `let`
    // with a default is treated as already-initialized and omitted from the init. Written once at
    // construction; the value-type struct stays effectively immutable in use.
    var seriesId: String?
    var authors: [ContributorNavRef] = []
    var narrators: [ContributorNavRef] = []
    /// Content hash of the current cover, so player surfaces content-address the cover and refresh it
    /// after a re-scrape instead of serving the stale id-stable local file. `var`-with-default like the
    /// fields above so existing fakes/tests compile unchanged; only the Kotlin mapping populates it.
    var coverHash: String?
    /// Names this audio to the shared player once the coordinator has taken it (`EngineFactReporting.audioTaken`).
    var audioId: Int64?
}

nonisolated struct PreparedTimeline: Sendable {
    let totalDurationMs: Int64
    let files: [PreparedFile]
}

nonisolated struct PreparedFile: Sendable {
    let localPath: String?
    /// The original file, signed.
    let streamingUrl: String
    let durationMs: Int64
    let startOffsetMs: Int64
    /// The server's transcode of this file as an HLS playlist, when it decided this device can't play the original;
    /// nil otherwise. Defaulted so fakes that stream originals stay unchanged.
    var hlsUrl: String?
}

/// Position + listening-event persistence. `bookId` is the value-class-erased id.
///
/// `@MainActor`-isolated, mirroring `SkipIntervalProviding`: the sole
/// consumer (`PlayerCoordinator`) is `@MainActor` and drives every callback on the main
/// actor. Isolation makes that a compile-time guarantee rather than a de-facto assumption —
/// which matters for the test fake, whose `AsyncGate` waits and `signal()`s must share one
/// isolation domain to be race-free (a non-isolated conformer's `nonisolated async` waits
/// hop to the generic executor and lose wakeups against a main-actor `signal()`).
protocol PlaybackProgressReporting {
    /// A finished book that starts again outside the end credits of `durationMs` begins a re-listen
    /// (the shared tracker decides).
    func onPlaybackStarted(bookId: String, positionMs: Int64, speed: Float, durationMs: Int64)
    /// A pause in the end credits of `durationMs` finishes the book (the shared tracker decides).
    func onPlaybackPaused(bookId: String, positionMs: Int64, speed: Float, durationMs: Int64)
    func onPositionUpdate(bookId: String, positionMs: Int64, speed: Float)
    /// A seek splits the listening span so the jumped-over range isn't counted as listened. A seek while paused
    /// into the end credits of `durationMs` finishes the book (the shared tracker decides).
    func onSeek(bookId: String, beforeMs: Int64, afterMs: Int64, speed: Float, durationMs: Int64)
    func onSpeedChanged(bookId: String, positionMs: Int64, newSpeed: Float)
    /// User reset this book's speed to the default: the per-book speed is removed, not overwritten.
    func onSpeedReset(bookId: String, positionMs: Int64, defaultSpeed: Float)
    /// User picked a per-book volume boost.
    func onVolumeBoostChanged(bookId: String, positionMs: Int64, newBoostDb: Float)
    /// User reset this book's boost to the global default.
    func onBoostReset(bookId: String, positionMs: Int64, defaultBoostDb: Float)
    /// A refined R128 loudness measurement became available for this book.
    func onMeasuredGain(bookId: String, positionMs: Int64, gainDb: Float)
    /// The engine reported end-of-media at `positionMs`; the shared tracker ignores it unless it is near `durationMs`.
    func onBookFinished(bookId: String, positionMs: Int64, durationMs: Int64)
    /// Blocking critical save — used on pause, seek, and app backgrounding. A place inside the end credits of
    /// `durationMs` finishes the book (the shared tracker decides).
    func savePositionNow(bookId: String, positionMs: Int64, durationMs: Int64) async
}

/// The part of a book the player has, when it isn't the book itself: where the audio stops, and what it is called.
///
/// Asked for each time it matters, because the listener can go on with the audio as something else without a load.
protocol HeldPartProviding {
    /// The part the player has `bookId` as; nil for the book itself, or when it has another book.
    func heldPart(of bookId: String) -> PlayingPart?
    /// Call `receive` whenever the player has something else.
    func onChange(_ receive: @escaping @MainActor () -> Void)
}

/// The user's skip-interval settings, projected as native streams. Each stream emits
/// the current value immediately and re-emits whenever the setting is written from any
/// surface (e.g. the Settings screen) — so a change lands on the player live, mid-session.
///
/// `@MainActor`-isolated: the conformer holds a main-actor `FlowBridge` and the sole
/// consumer (`PlayerCoordinator`) is `@MainActor` — isolation enforces it, no `@unchecked`.
protocol SkipIntervalProviding {
    /// Forward skip interval in seconds. Emits current value, then on every change.
    var forwardSeconds: AsyncStream<Int> { get }
    /// Backward skip interval in seconds. Emits current value, then on every change.
    var backwardSeconds: AsyncStream<Int> { get }
}
