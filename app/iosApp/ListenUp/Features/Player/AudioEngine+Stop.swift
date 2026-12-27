import AVFoundation

/// Where the audio stops short of its end, for a book that is played as one part of itself.
///
/// AVFoundation does the stopping: the file the stop is in gets an end time of its own, and the queue pauses there
/// instead of moving on. Anything that had to come back here first would let the next part be heard for a moment. An
/// ordinary book has no stop, and neither property is ever touched for it. Stored state lives on `AudioEngine`,
/// because Swift extensions cannot declare stored properties.
extension AudioEngine {
    /// A file this much shorter than its stop ended too early for a position to tell that it was the stop.
    private static let shortFile = CMTime(value: 1, timescale: 1)
    /// How far an item that has run out steps back, so that it can end again.
    private static let stepBack = CMTime(value: 100, timescale: 1000)

    /// Stop at `positionMs`, a whole-book position, or with nil nowhere. Audio that had already stopped itself at the
    /// old place goes on, because that place no longer means anything.
    func setStop(atMs positionMs: Int64?) {
        guard positionMs != stopMs else { return }
        let goesOn = hasStoppedItself
        stopMs = positionMs
        placeStop()
        if goesOn { goOn() }
    }

    /// Forget the stop along with the book it was in, whose audio must not go on.
    func dropStop() {
        stopMs = nil
        placeStop()
    }

    /// Put the stop on the item it is in, and take it off the one that had it. Items are made afresh with every queue.
    func placeStop() {
        let index = stopMs.flatMap { SegmentMath.segmentIndex(forPositionMs: $0, in: segments) }
        let item = queue.first { $0.segmentIndex == index }?.item
        if let stopItem, stopItem !== item { stopItem.forwardPlaybackEndTime = .invalid }
        stopItem = item
        if let item, let index, let stopMs {
            item.forwardPlaybackEndTime = CMTime(value: stopMs - segments[index].offsetMs, timescale: 1000)
        }
        holdQueueAtStop()
    }

    /// The queue pauses at the end of the item with the stop, which also keeps a stop at a file's very end in that file.
    /// It is the player's property, not the item's, so every other item needs it back: they advance.
    func holdQueueAtStop() {
        let isStopCurrent = stopItem != nil && stopItem === player.currentItem
        let action: AVPlayer.ActionAtItemEnd = isStopCurrent ? .pause : .advance
        if player.actionAtItemEnd != action { player.actionAtItemEnd = action }
    }

    /// The player has paused at the stop by itself, though audio is still asked for: whoever moves it from there has to
    /// set it going again. A pause anyone asks for ends this.
    var hasStoppedItself: Bool { stopItem != nil && isPlayRequested && player.rate == 0 }

    /// An item ended while it had the stop: at the stop, or before it if its file is shorter than the book says. Never
    /// the end of the book.
    func handleEndedAtStop() {
        guard stopMs != nil else { return }
        let isAudioOver = stopItem.map { item in
            item.duration.isNumeric && item.duration + Self.shortFile < item.forwardPlaybackEndTime
        }
        continuation.yield(.reachedStop(isAudioOver: isAudioOver ?? false))
    }

    /// Play on from a stop that is gone. An item that has run out takes no Play, so it steps back and ends once more,
    /// this time as any file does: on to the next one, or the end of the book.
    private func goOn() {
        if let item = player.currentItem, item.duration.isNumeric {
            let lastPlace = item.duration - Self.stepBack
            if item.currentTime() > lastPlace {
                player.seek(to: lastPlace, toleranceBefore: .zero, toleranceAfter: .zero)
            }
        }
        player.rate = rate
    }
}
