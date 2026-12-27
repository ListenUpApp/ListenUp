import Foundation
import MediaPlayer
import os

/// Immutable snapshot of what the lock screen should show. The `Now Playing`
/// info center extrapolates the elapsed clock from `windowElapsedMs` + `rate`, so this
/// only needs pushing on discrete events (play/pause/seek/chapter/speed).
///
/// Every position field here is WINDOW-relative — scoped to the current chapter (or the whole
/// book when chapterless). Nothing on this type carries a book-relative value.
struct NowPlayingInfo: Equatable, Sendable {
    /// The book: the Lock Screen and CarPlay's headline.
    let title: String
    /// The chapter, as the book names it (`ChapterNaming`): the track line under the book.
    let artist: String
    /// Duration of the presented WINDOW in milliseconds — the current chapter's length, or the
    /// whole book when the book has no chapters.
    ///
    /// Named for its coordinate space on purpose. This used to be `durationMs`, documented
    /// "whole-book"; changing what it carries while leaving the name unqualified is exactly how the
    /// Android side shipped #1251, where a book-relative value reached a chapter-relative surface.
    /// If you are passing a whole-book value into this field, you are at the wrong altitude.
    let windowDurationMs: Int64
    /// Elapsed position WITHIN the presented window in milliseconds. See [windowDurationMs].
    let windowElapsedMs: Int64
    /// Playback rate — 0 when paused, the playback speed when playing.
    let rate: Double
    /// Filesystem path to the cover image, or `nil` when none is available.
    let artworkPath: String?
    /// The number the chapter is shown with, from 1, or `nil` when it has none: a chapterless book, or a chapter shown
    /// as its part's heading.
    let chapterNumber: Int?
    /// How many numbered chapters the book has; `nil` when there is no chapter number.
    let chapterCount: Int?
    /// The listener's chosen speed — what `rate` becomes when playing. Published separately because
    /// `rate` is 0 while paused, and the lock screen and CarPlay's rate button show this one.
    var defaultRate: Double = 1.0
    /// The author, in the album slot (title = book, artist = chapter, album = author).
    var album: String = ""
    /// Whether next track goes anywhere: false at the last chapter, where the system greys it out.
    var hasNextChapter: Bool = true
    /// Whether previous track goes anywhere: false only in a chapterless book, where it would jump to 0:00.
    var hasPreviousChapter: Bool = true
}

/// Remote-command intents `SystemIntegration` forwards to its handler. The
/// coordinator (Plan 2) conforms to this.
protocol RemoteCommandHandler: AnyObject {
    func remoteTogglePlayPause()
    func remotePlay()
    func remotePause()
    func remoteSkipForward()
    func remoteSkipBackward()
    /// Previous track: the previous chapter by the shared rule (restart after 3 s; chapter 1 restarts) — AirPods,
    /// CarPlay and headsets. False in a chapterless book, where there is none, so the system is told nothing moved.
    func remotePreviousTrack() -> Bool
    /// Next track: the next chapter. False when there is none (the last chapter), so the system is told nothing moved.
    func remoteNextTrack() -> Bool
    /// Seek to a position within the CURRENTLY PRESENTED WINDOW (the current chapter, or the whole
    /// book when chapterless) in milliseconds — which is what `changePlaybackPositionCommand`
    /// reports once the info center is chapter-scoped. The handler owns translating it back to a
    /// book position; see `PlayerCoordinator.remoteSeek(toWindowPositionMs:)`.
    func remoteSeek(toWindowPositionMs positionMs: Int64)
    /// Change the playback speed — `changePlaybackRateCommand`, which both the lock screen and the
    /// CarPlay now-playing rate button drive. `rate` is already clamped to `PlaybackRates`.
    func remoteSetRate(_ rate: Float)
}

/// Bridges player state to `MPNowPlayingInfoCenter` and routes
/// `MPRemoteCommandCenter` commands back to a `RemoteCommandHandler`.
final class SystemIntegration {
    /// Single-slot cache for the *current* Now Playing artwork, guarded by an unfair lock
    /// (iosApp concurrency rule: guard shared mutable state, no `nonisolated(unsafe)`).
    /// Now Playing shows one book at a time, so a single slot keeps memory bounded to one
    /// image and the cache deterministic (no `NSCache` pressure eviction).
    nonisolated private static let artworkCache =
        OSAllocatedUnfairLock<(path: String, artwork: MPMediaItemArtwork)?>(uncheckedState: nil)
    /// Lock-screen now-playing art is shown near screen-width; cap generously so it stays crisp.
    nonisolated private static let artworkMaxPixels = 1024

    private weak var handler: RemoteCommandHandler?

    /// Where now-playing snapshots are published. The session's center when a
    /// `MPNowPlayingSession` is in play, the process-global one otherwise.
    private let infoCenter: MPNowPlayingInfoCenter
    /// Where remote commands are registered — must pair with `infoCenter`: a session honors
    /// only its own command center.
    private let commandCenter: MPRemoteCommandCenter

    /// Create the bridge, optionally scoped to a `MPNowPlayingSession`.
    ///
    /// With a session (production): the system derives play/pause and timeline state from the
    /// `AVQueuePlayer` attached to it — the authoritative signal CarPlay and the lock screen
    /// render, rather than inferring it from audio-session activity. Without one (unit tests,
    /// previews): the legacy process-global centers.
    init(session: MPNowPlayingSession? = nil) {
        infoCenter = session?.nowPlayingInfoCenter ?? .default()
        commandCenter = session?.remoteCommandCenter ?? .shared()
    }

    /// Begin routing remote commands to `handler`. Call once, after construction.
    func attach(handler: RemoteCommandHandler) {
        self.handler = handler
        configureRemoteCommands()
    }

    /// Push a fresh lock-screen snapshot.
    func update(_ info: NowPlayingInfo) {
        infoCenter.nowPlayingInfo = Self.dictionary(from: info)
        // Next track greys out at the last chapter. Previous greys out only in a chapterless book: in a chaptered
        // one it can always restart the chapter.
        commandCenter.nextTrackCommand.isEnabled = info.hasNextChapter
        commandCenter.previousTrackCommand.isEnabled = info.hasPreviousChapter
    }

    /// Set the lock-screen skip intervals the system shows on its skip controls.
    /// Re-pushed whenever the user's skip-interval setting changes so the
    /// lock-screen glyphs reflect the chosen values.
    func updateSkipIntervals(forwardSeconds: Int, backwardSeconds: Int) {
        commandCenter.skipForwardCommand.preferredIntervals = [NSNumber(value: forwardSeconds)]
        commandCenter.skipBackwardCommand.preferredIntervals = [NSNumber(value: backwardSeconds)]
    }

    /// Clear the lock screen (playback stopped / no book).
    func clear() {
        infoCenter.nowPlayingInfo = nil
    }

    /// Map a `NowPlayingInfo` to the `MPNowPlayingInfoCenter` dictionary. Pure,
    /// `nonisolated`, and `static` so it is testable without touching the live
    /// info center or the main actor.
    nonisolated static func dictionary(from info: NowPlayingInfo) -> [String: Any] {
        var dict: [String: Any] = [
            MPMediaItemPropertyTitle: info.title,
            MPMediaItemPropertyArtist: info.artist,
            MPMediaItemPropertyAlbumTitle: info.album,
            MPMediaItemPropertyPlaybackDuration: Double(info.windowDurationMs) / 1000.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(info.windowElapsedMs) / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate: info.rate,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: info.defaultRate
        ]
        // Omitted rather than zeroed for a chapterless book: 0-of-0 renders as a real position.
        if let number = info.chapterNumber, let count = info.chapterCount {
            // The system counts from zero: 0 is shown as "Chapter 1"
            // (https://developer.apple.com/documentation/mediaplayer/mpnowplayinginfopropertychapternumber).
            dict[MPNowPlayingInfoPropertyChapterNumber] = number - 1
            dict[MPNowPlayingInfoPropertyChapterCount] = count
        }
        if let path = info.artworkPath, let artwork = artwork(forPath: path) {
            dict[MPMediaItemPropertyArtwork] = artwork
        }
        return dict
    }

    /// Resolve (and memoize) the downsampled lock-screen artwork for `path`.
    /// `nonisolated static` + `OSAllocatedUnfairLock`-guarded single slot, so `dictionary(from:)` stays pure-signature.
    nonisolated static func artwork(forPath path: String) -> MPMediaItemArtwork? {
        artworkCache.withLockUnchecked { cache in
            if let cache, cache.path == path { return cache.artwork }
            guard let image = ImageDownsampler.downsampledImage(atPath: path, maxPixelSize: artworkMaxPixels) else {
                return nil
            }
            let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
            cache = (path, artwork)
            return artwork
        }
    }

    private func configureRemoteCommands() {
        let center = commandCenter

        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            self?.handler?.remoteTogglePlayPause()
            return .success
        }
        center.playCommand.addTarget { [weak self] _ in
            self?.handler?.remotePlay()
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            self?.handler?.remotePause()
            return .success
        }
        center.skipForwardCommand.addTarget { [weak self] _ in
            self?.handler?.remoteSkipForward()
            return .success
        }
        center.skipBackwardCommand.addTarget { [weak self] _ in
            self?.handler?.remoteSkipBackward()
            return .success
        }
        // Chapter as the track, for AirPods, CarPlay and headsets. Registering these may change what the
        // Lock Screen draws beside play (track arrows instead of the interval skips); that is checked on a device.
        center.previousTrackCommand.isEnabled = true
        center.previousTrackCommand.addTarget { [weak self] _ in
            guard let handler = self?.handler else { return .noActionableNowPlayingItem }
            return handler.remotePreviousTrack() ? .success : .commandFailed
        }
        center.nextTrackCommand.isEnabled = true
        center.nextTrackCommand.addTarget { [weak self] _ in
            guard let handler = self?.handler else { return .noActionableNowPlayingItem }
            return handler.remoteNextTrack() ? .success : .commandFailed
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else {
                return .commandFailed
            }
            self?.handler?.remoteSeek(toWindowPositionMs: Int64(event.positionTime * 1000))
            return .success
        }
        // Speed from outside the app: the lock screen and CarPlay's `CPNowPlayingPlaybackRateButton`
        // both drive this command, and CarPlay reads `supportedPlaybackRates` to draw its button
        // (rule 13 — car and lock screen share this one registration). Advertising the in-app
        // catalogue keeps all three surfaces offering the same speeds.
        center.changePlaybackRateCommand.supportedPlaybackRates = PlaybackRates.catalogue.map { NSNumber(value: $0) }
        center.changePlaybackRateCommand.isEnabled = true
        center.changePlaybackRateCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackRateCommandEvent,
                  let rate = PlaybackRates.accepted(event.playbackRate) else {
                return .commandFailed
            }
            self?.handler?.remoteSetRate(rate)
            return .success
        }
    }
}
