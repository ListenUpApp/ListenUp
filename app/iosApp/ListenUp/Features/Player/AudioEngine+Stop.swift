import AVFoundation

/// Where the audio stops short of its end, for a book that is played as one part of itself.
///
/// The periodic time observer looks four times a second, which would let the next part be heard for a moment; a
/// boundary observer fires as the playhead passes the place. Stored state lives on `AudioEngine`, because Swift
/// extensions cannot declare stored properties.
extension AudioEngine {
    /// Tell of the playhead reaching `positionMs`, a whole-book position, or of no place with nil.
    func setStop(atMs positionMs: Int64?) {
        stopMs = positionMs
        watchForStop()
    }

    /// A boundary is a time in whichever item plays, so it is watched for only while that is the item it is in.
    func watchForStop() {
        if let stopObserver {
            player.removeTimeObserver(stopObserver)
            self.stopObserver = nil
        }
        guard let stopMs, let stopSegmentIndex, stopSegmentIndex == currentSegmentIndex else { return }
        let withinSegment = CMTime(value: stopMs - segments[stopSegmentIndex].offsetMs, timescale: 1000)
        stopObserver = player.addBoundaryTimeObserver(
            forTimes: [NSValue(time: withinSegment)], queue: .main
        ) { [weak self] in
            guard let self else { return }
            self.signalContinuation.yield(.stopReached)
        }
    }

    /// The segment that holds the stop, or nil without one.
    var stopSegmentIndex: Int? {
        stopMs.flatMap { SegmentMath.segmentIndex(forPositionMs: $0, in: segments) }
    }

    func handleStopReached() {
        guard stopMs != nil else { return }
        continuation.yield(.reachedStop(isAudioOver: false))
    }
}
