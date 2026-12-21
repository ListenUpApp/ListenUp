import AVFoundation

/// Pure decision for a device volume at zero — testable without an audio session or a clock.
///
/// Only *arriving* at zero pauses. A listener who presses play with the volume already at zero has chosen to play in
/// silence, and that choice stands until the volume is next above zero.
///
/// The choice is read once the book plays, not at the press: the audio session is often inactive until then, and its
/// volume is whatever it was when the session was last active.
nonisolated struct ZeroVolumePolicy {
    /// How long the volume must stay at zero before the book pauses, so sweeping past zero doesn't stop it.
    static let wait: Duration = .seconds(2)

    /// Outputs that set their own loudness, whatever volume the device reports while the book plays there.
    private static let outputsWithTheirOwnVolume: Set<AVAudioSession.Port> = [.airPlay, .carAudio, .HDMI, .lineOut]

    private var isPressUnread = false
    private var silenceChosen = false

    static func isSilent(volume: Float, outputs: [AVAudioSession.Port]) -> Bool {
        volume == 0 && outputsWithTheirOwnVolume.isDisjoint(with: outputs)
    }

    mutating func playPressed() { isPressUnread = true }

    mutating func shouldPause(isPlaying: Bool, isSilent: Bool) -> Bool {
        if isPlaying, isPressUnread {
            isPressUnread = false
            silenceChosen = true
        }
        if !isSilent { silenceChosen = false }
        return isPlaying && isSilent && !silenceChosen
    }
}

/// Whether the device's own volume makes the book inaudible, and word of when that may have changed.
protocol OutputVolume {
    var isSilent: Bool { get }
    /// Calls `onChange`, on whichever thread the change is posted, until the returned closure is called.
    func observe(_ onChange: @escaping @Sendable () -> Void) -> () -> Void
}

/// The shared audio session's volume, which the system keeps current while the session is active.
struct SystemOutputVolume: OutputVolume {
    var isSilent: Bool {
        let session = AVAudioSession.sharedInstance()
        return ZeroVolumePolicy.isSilent(
            volume: session.outputVolume, outputs: session.currentRoute.outputs.map(\.portType))
    }

    func observe(_ onChange: @escaping @Sendable () -> Void) -> () -> Void {
        // `@Sendable`, or the closure would inherit the main actor and trap when the session posts from its own thread.
        let observation = AVAudioSession.sharedInstance().observe(\.outputVolume) { @Sendable _, _ in onChange() }
        return { observation.invalidate() }
    }
}

/// Counts out `ZeroVolumePolicy.wait` once the volume is turned down to zero under a playing book, then says so.
/// The coordinator tells it what the player is doing, and does the pausing.
final class ZeroVolumePause {
    private let volume: OutputVolume
    private let clock: any Clock<Duration>
    private let onWaitedOut: () -> Void
    private var policy = ZeroVolumePolicy()
    private var countdown: Task<Void, Never>?

    var isCountingDown: Bool { countdown != nil }

    init(volume: OutputVolume, clock: any Clock<Duration>, onWaitedOut: @escaping () -> Void) {
        self.volume = volume
        self.clock = clock
        self.onWaitedOut = onWaitedOut
    }

    /// The listener asked for a book to play. At zero, that is a choice to play in silence.
    func playPressed(isPlaying: Bool) {
        policy.playPressed()
        update(isPlaying: isPlaying)
    }

    /// Something the decision rests on may have changed: the volume, the output, or whether the book is playing.
    func update(isPlaying: Bool) {
        guard shouldPause(isPlaying: isPlaying) else { return cancel() }
        guard countdown == nil else { return }
        countdown = Task { [weak self, clock] in
            try? await clock.sleep(for: ZeroVolumePolicy.wait)
            guard let self, !Task.isCancelled else { return }
            countdown = nil
            onWaitedOut()
        }
    }

    func shouldPause(isPlaying: Bool) -> Bool {
        policy.shouldPause(isPlaying: isPlaying, isSilent: volume.isSilent)
    }

    private func cancel() {
        countdown?.cancel()
        countdown = nil
    }
}
