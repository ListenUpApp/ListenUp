import AVFoundation

/// Where the audio stops short of its end, for a book that is played as one part of itself.
///
/// AVFoundation does the stopping: the file the stop is in gets an end time of its own, and the queue pauses there
/// instead of moving on. Anything that had to come back here first would let the next part be heard for a moment. An
/// ordinary book has no stop, and neither property is ever set for it. Stored state lives on `AudioEngine`,
/// because Swift extensions cannot declare stored properties.
extension AudioEngine {
    /// A file this much shorter than its stop ended too early for a position to tell that it was the stop.
    private static let shortFile = CMTime(value: 1, timescale: 1)
    /// A file with no more than this left has run out. The book's last one plays it again, so that it can end once more.
    private static let stepBackMs: Int64 = 100
    /// A stop this close to the end of the book is the end of the book.
    private static let nearTheBooksEndMs: Int64 = 1_000
    /// Audio this far past the place of a stop that is gone has played through it.
    private static let clearlyPastMs: Int64 = 500

    /// Stop at `positionMs`, a whole-book position, or with nil nowhere. Audio that had already stopped itself at the
    /// old place goes on, because that place no longer means anything.
    func setStop(atMs positionMs: Int64?) {
        guard positionMs != stopMs else { return }
        let goesOn = hasStoppedItself
        let (oldItem, oldStopMs) = (stopItem, stopMs)
        stopMs = positionMs
        placeStop()
        if let oldItem, let oldStopMs, oldItem !== stopItem, oldItem === player.currentItem {
            liftedStop = (oldItem, oldStopMs)
        } else if let stopItem, stopItem === liftedStop?.item {
            liftedStop = nil
        }
        holdQueueAtEnd()
        // The player's rate can still read as playing right after it stopped itself, so asked-for audio is enough.
        if goesOn || (isWhereStopWasLifted && isPlayRequested) { goOn() }
    }

    /// Forget the stop along with the book it was in, whose audio must not go on. The queue stays held until the next
    /// book's replaces it: a player let go here could still leave a finished file after that, and take out a fresh one.
    func dropStop() {
        stopMs = nil
        placeStop()
        liftedStop = nil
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
    }

    /// The queue pauses at the end of the item with the stop, which also keeps a stop at a file's very end in that file.
    /// It is the player's property, not the item's, so every other item needs it back: they advance.
    ///
    /// An item that has run out keeps it once its stop is gone, until `goOn` replaces it. One the queue was already let go
    /// on isn't caught again: the player may be leaving it this moment (`isLeavingByItself`).
    func holdQueueAtEnd() {
        let isStopCurrent = stopItem != nil && stopItem === player.currentItem
        let staysHeld = player.actionAtItemEnd == .pause && isWhereStopWasLifted && hasFileRunOut
        let isHeld = isStopCurrent || staysHeld
        let action: AVPlayer.ActionAtItemEnd = isHeld ? .pause : .advance
        if player.actionAtItemEnd != action { player.actionAtItemEnd = action }
    }

    /// The player moves on to the next item by itself, on a thread of its own, so it may have begun to. The queue must
    /// not be rebuilt under that: a move that lands afterwards takes the fresh item out, and nothing is left to play,
    /// though audio is asked for.
    private var isLeavingByItself: Bool { player.actionAtItemEnd == .advance && player.rate > 0 }

    /// The current item has nothing left to play. Such an item takes no Play.
    private var hasFileRunOut: Bool {
        guard let item = player.currentItem else { return false }
        let (elapsed, duration) = (item.currentTime(), item.duration)
        guard elapsed.isNumeric, duration.isNumeric else { return false }
        return Int64(CMTimeGetSeconds(elapsed) * 1000) > Int64(CMTimeGetSeconds(duration) * 1000) - Self.stepBackMs
    }

    /// The item that plays had a stop that is gone. Never so for an ordinary book.
    var isWhereStopWasLifted: Bool { liftedStop.map { $0.item === player.currentItem } ?? false }

    /// The player has paused at the stop by itself, though audio is still asked for: whoever moves it from there has to
    /// set it going again. A pause anyone asks for ends this.
    var hasStoppedItself: Bool {
        (stopItem != nil || isWhereStopWasLifted) && isPlayRequested && player.rate == 0
    }

    /// An item ended while it had the stop: at the stop, or before it if its file is shorter than the book says. Never
    /// the end of the book.
    func handleEndedAtStop() {
        guard stopMs != nil else { return }
        let isAudioOver = stopItem.map { item in
            item.duration.isNumeric && item.duration + Self.shortFile < item.forwardPlaybackEndTime
        }
        continuation.yield(.reachedStop(isAudioOver: isAudioOver ?? false))
    }

    /// An end that arrives for an item whose stop is gone: it may have ended at that stop, just before it went. Whether
    /// this deals with it. Never for an ordinary book, whose items have had no stop.
    func settleLiftedStop(endedItem itemId: ObjectIdentifier) -> Bool {
        guard let liftedStop, ObjectIdentifier(liftedStop.item) == itemId, liftedStop.item === player.currentItem
        else { return false }
        // The stop was the book's own end, so whichever of the two this is, the book is over.
        if let last = segments.last, liftedStop.stopMs >= last.endOffsetMs - Self.nearTheBooksEndMs {
            self.liftedStop = nil
            return false
        }
        if isPlayRequested {
            self.liftedStop = nil
            // Its last file has run out, if short of the length the book gives it, and nothing comes after: a true end.
            if isLeavingByItself, hasFileRunOut, currentSegmentIndex == segments.count - 1 { return false }
            goOn()
            return true
        }
        let item = liftedStop.item
        return item.duration.isNumeric && item.currentTime() + Self.shortFile < item.duration
    }

    /// Audio that sounds beyond the place of a stop that is gone never ended there, so its next end is a true one.
    func forgetLiftedStop(playedTo positionMs: Int64) {
        guard let liftedStop, player.rate > 0, positionMs > liftedStop.stopMs + Self.clearlyPastMs else { return }
        self.liftedStop = nil
        holdQueueAtEnd()
    }

    /// Play on from a stop that is gone. From a file that has run out either the player moves on or this does, never both.
    func goOn() {
        if !isLeavingByItself, let placeMs = placeAfterFileMs {
            decodeRecovery.begin(atMs: placeMs)
            restart(atMs: placeMs, playing: true)
        } else {
            holdQueueAtEnd()
            player.rate = rate
        }
    }

    /// Where the book goes on from a file that has run out, or nil while there is more of it to play. A fresh item goes
    /// on: the next file's, or in the last file one that plays its last moment again and ends as any book does. Being
    /// fresh, it can't be confused with the one that ended at the stop. A move of the listener's that is still under way
    /// is where it goes on instead.
    private var placeAfterFileMs: Int64? {
        guard hasFileRunOut, let index = currentSegmentIndex, let duration = player.currentItem?.duration
        else { return nil }
        let fileEndMs = Int64(CMTimeGetSeconds(duration) * 1000)
        let segment = segments[index]
        let lastPlaceMs = segment.offsetMs + max(0, min(fileEndMs, segment.durationMs) - Self.stepBackMs)
        if !decodeRecovery.hasLanded, decodeRecovery.intendedMs < lastPlaceMs {
            return max(segment.offsetMs, decodeRecovery.intendedMs)
        }
        return index + 1 < segments.count ? segments[index + 1].offsetMs : lastPlaceMs
    }
}
