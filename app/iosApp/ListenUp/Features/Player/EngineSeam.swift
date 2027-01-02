import Foundation

/// The shared player's tag for one load. Every fact about that load carries it back, so the shared player can
/// drop a late fact about a book it has already moved on from.
typealias EngineLoadGeneration = Int32

/// One instruction from the shared player, in the order it was issued. Native mirror of Kotlin's
/// `EngineCommand`; the Kotlin adapter maps it once, so the coordinator never sees a bridged type.
nonisolated enum EngineInstruction: Sendable {
    /// `isPlayPressed` is false when the shared player loads by itself: a dropped stream recovering, say.
    case load(
        bookId: String, prepared: PreparedPlayback, generation: EngineLoadGeneration = 0, isPlayPressed: Bool = true)
    case play
    case pause
    case seek(toMs: Int64)
    case setRate(Float, isReset: Bool)
    case setBoost(Float, isReset: Bool)
    case setVolume(Float)
    case stop
    /// `stop`, answered with `unloaded`: the session ends once the engine has let go.
    case stopAndReport
}

/// What the engine is doing, as the coordinator reports it to the shared player.
nonisolated enum EnginePhaseFact: Sendable, Equatable { case idle, buffering, playing, paused, ended }

/// A typed engine failure: mapped once, here at the engine edge, never from message text.
nonisolated enum EngineFailure: Sendable, Equatable {
    case connectionLost(detail: String?)
    case unsupportedFormat(detail: String?)
    case couldNotStart(detail: String?)
}

/// The shared player's instructions, handed over the moment each arrives. One receiver: `PlayerCoordinator`.
///
/// Pushed, not pulled: the coordinator queues a load's start behind every instruction it has already received.
/// A stream it drained left issued instructions unread in the stream's buffer, so a load could finish and play
/// before the `.seek` sent right after it had even been seen.
protocol EngineInstructionSource {
    /// Start delivering. `receive` runs on the main actor, once per instruction, in the order they were issued.
    func deliver(to receive: @escaping @MainActor (EngineInstruction) -> Void)
}

/// Where the coordinator reports engine facts. `@MainActor`, like `PlaybackProgressReporting`. Every fact about a
/// book carries the generation of the `.load` the coordinator is executing; the route is not about a book.
protocol EngineFactReporting {
    /// The coordinator let go of the audio it had, whose last place it has reported, and takes the load prepared as
    /// `audioId`. Named by the audio, not the generation: a load can be taken after the next was sent.
    func audioTaken(_ audioId: Int64)
    func phase(_ phase: EnginePhaseFact, generation: EngineLoadGeneration)
    func position(ms: Int64, generation: EngineLoadGeneration)
    func rate(_ rate: Float, generation: EngineLoadGeneration)
    func boost(_ db: Float, generation: EngineLoadGeneration)
    func route(_ deviceName: String?)
    func failure(_ failure: EngineFailure, generation: EngineLoadGeneration)
    func unloaded(generation: EngineLoadGeneration)
    /// A remote play (lock screen, CarPlay, AirPods) while a failure has dropped the book, or after its end: the shared
    /// player prepares it afresh rather than the coordinator replaying a preparation that failed or has run out.
    func playRequested(generation: EngineLoadGeneration)
}
