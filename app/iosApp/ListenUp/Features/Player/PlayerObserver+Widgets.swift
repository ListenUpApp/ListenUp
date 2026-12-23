import Foundation

/// What a widget's tap and its Play ask of the player.
extension PlayerObserver {
    /// Whether the player holds `bookId`, giving a launch a moment to restore its book: until the shared player has
    /// answered once, `currentBookId` is nil for the loaded book too.
    func holdsSoon(_ bookId: String, within limit: Duration = .seconds(1)) async -> Bool {
        let deadline = ContinuousClock.now + limit
        while currentBookId == nil, ContinuousClock.now < deadline, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(20))
        }
        return currentBookId == bookId
    }

    /// The shared error's words for why the loaded book can't play, or nil while nothing is wrong.
    var sharedErrorMessage: String? { snapshot.sharedErrorMessage }

    /// Whether a start has come to something: the book plays, failed, or was paused before it could play.
    var hasSettledStart: Bool { isPlaying || isErrored || (isVisible && !isPreparing && !isBuffering) }
}
