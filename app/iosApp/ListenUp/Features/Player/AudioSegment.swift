import Foundation

/// One playable audio segment, resolved for the engine. The coordinator builds
/// these from the KMP timeline — picking the local file when downloaded, the
/// server's transcode when it made one, the original otherwise — so `AudioEngine`
/// never sees a KMP type.
nonisolated struct AudioSegment: Equatable, Sendable {
    /// The resolved playable URL (a `file://` URL when downloaded, else remote).
    let url: URL
    /// This segment's duration in milliseconds.
    let durationMs: Int64
    /// This segment's start offset within the whole-book timeline, in milliseconds.
    let offsetMs: Int64

    /// The whole-book position (ms) at which this segment ends.
    var endOffsetMs: Int64 { offsetMs + durationMs }

    /// Resolve a prepared timeline's files into playable segments — the local file when
    /// downloaded, else the server's HLS transcode when it offered one (it decided this
    /// device can't decode the original), else the original; files with none are dropped.
    static func resolve(_ files: [PreparedFile]) -> [AudioSegment] {
        files.compactMap { file -> AudioSegment? in
            let url: URL
            if let localPath = file.localPath {
                url = URL(fileURLWithPath: localPath)
            } else if let hls = file.hlsUrl.flatMap(URL.init(string:)) {
                url = hls
            } else if let remote = URL(string: file.streamingUrl) {
                url = remote
            } else {
                return nil
            }
            return AudioSegment(url: url, durationMs: file.durationMs, offsetMs: file.startOffsetMs)
        }
    }
}

/// An event emitted by `AudioEngine` on its single output stream. One stream,
/// one consumer (`PlayerCoordinator`), carrying both position and lifecycle.
nonisolated enum AudioEngineEvent: Sendable, Equatable {
    /// A real position sample — whole-book position and the current rate
    /// (0 when paused, the playback speed when playing).
    case position(ms: Int64, rate: Double)
    /// The engine's readiness changed.
    case statusChanged(AudioEngineStatus)
    /// The final segment played to its end.
    case ended
    /// The player stopped by itself at the place `setStop` named, or, when `isAudioOver`, well before it, because the
    /// file it is in ran out.
    case reachedStop(isAudioOver: Bool)
    /// Playback failed, typed once at the engine edge; the shared player picks the copy.
    case failed(EngineFailure)
    /// Whether the volume boost applies: not when the book would only start without its stage.
    case volumeBoostAvailable(Bool)
}

/// `AudioEngine` readiness.
nonisolated enum AudioEngineStatus: Sendable, Equatable {
    /// No item loaded.
    case idle
    /// An item is loaded but stalled, waiting on data.
    case buffering
    /// An item is loaded and playable.
    case ready
}

/// Resolves a whole-book position to the segment that contains it.
nonisolated enum SegmentMath {
    /// Returns the index of the segment containing `positionMs`, or `nil` if
    /// `segments` is empty. A position past the end clamps to the last segment.
    static func segmentIndex(forPositionMs positionMs: Int64, in segments: [AudioSegment]) -> Int? {
        guard !segments.isEmpty else { return nil }
        for (index, segment) in segments.enumerated() where positionMs < segment.endOffsetMs {
            return index
        }
        return segments.count - 1
    }
}
