import Synchronization
@testable import ListenUp

/// A volume dial a test can turn, reporting each turn as the audio session does.
final class FakeOutputVolume: OutputVolume {
    private(set) var isSilent = false
    private var onChange: (@Sendable () -> Void)?

    func observe(_ onChange: @escaping @Sendable () -> Void) -> () -> Void {
        self.onChange = onChange
        return { [weak self] in self?.onChange = nil }
    }

    func turn(toZero isZero: Bool) {
        isSilent = isZero
        onChange?()
    }

    /// The dial has moved, and the audio session, inactive at the time, only now has the new reading.
    func correctUnheard(toZero isZero: Bool) { isSilent = isZero }

    /// The volume no longer counts, and only the route change says so: AirPlay picked while the dial stays at zero.
    func moveToOutputWithItsOwnVolume() { isSilent = false }
}

/// A clock that moves only when a test moves it, so a wait is counted out without waiting.
nonisolated final class ManualClock: Clock {
    struct Instant: InstantProtocol {
        var offset: Duration = .zero
        func advanced(by duration: Duration) -> Instant { Instant(offset: offset + duration) }
        func duration(to other: Instant) -> Duration { other.offset - offset }
        static func < (lhs: Instant, rhs: Instant) -> Bool { lhs.offset < rhs.offset }
    }

    private struct State {
        var now = Instant()
        var nextId = 0
        var sleepers: [Int: (deadline: Instant, wake: CheckedContinuation<Void, any Error>)] = [:]
    }

    private let state = Mutex(State())

    var now: Instant { state.withLock(\.now) }
    var minimumResolution: Duration { .zero }

    func sleep(until deadline: Instant, tolerance: Duration?) async throws {
        let id = state.withLock { state in
            state.nextId += 1
            return state.nextId
        }
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { wake in
                state.withLock { $0.sleepers[id] = (deadline, wake) }
                if Task.isCancelled { cancel(id) }
            }
        } onCancel: {
            cancel(id)
        }
    }

    /// Whether something is asleep on this clock: moving time before then would move nothing.
    var hasSleeper: Bool { state.withLock { !$0.sleepers.isEmpty } }

    func advance(by duration: Duration) {
        let due = state.withLock { state in
            let now = state.now.advanced(by: duration)
            state.now = now
            let due = state.sleepers.filter { $0.value.deadline <= now }
            for id in due.keys { state.sleepers[id] = nil }
            return due.values.map(\.wake)
        }
        for wake in due { wake.resume() }
    }

    private func cancel(_ id: Int) {
        state.withLock { $0.sleepers.removeValue(forKey: id)?.wake }?.resume(throwing: CancellationError())
    }
}
