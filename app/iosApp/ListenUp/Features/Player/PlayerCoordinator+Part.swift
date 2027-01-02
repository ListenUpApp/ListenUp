import Foundation
@preconcurrency import Shared

/// A book that is played as one part of itself, a story of a collection say: it stops at the end of the part, and the
/// lock screen, a headset or CarPlay move within it. Everything here goes by the part the player has (`heldPart`), which
/// for an ordinary book is nil. The rules are the shared `PlayingPart`'s.
extension PlayerCoordinator {
    /// A playhead this close to the end can be the one that reached it: the clock here runs a little behind the audio.
    /// Further off, what reports the end is late, and the listener has moved away since.
    private static let nearTheEndMs: Int64 = 5000

    /// The part the engine's book is played as, or nil for the book itself.
    var heldPart: PlayingPart? { engineBook.flatMap { heldParts?.heldPart(of: $0.bookId) } }

    /// Whether `event` is a part's own business, and is dealt with. Never for an ordinary book.
    func handledForPart(_ event: AudioEngineEvent) -> Bool {
        guard let part = heldPart else { return false }
        switch event {
        case .reachedStop(let isAudioOver):
            steps.yield(.partEnd(isAudioOver: isAudioOver))
            return true
        case .ended:
            steps.yield(.partEnd(isAudioOver: true))
            return true
        case .position(let ms, _):
            return isAboutTheEnd(of: part, sampledMs: ms)
        case .failed:
            return failedAtTheEnd(of: part)
        case .statusChanged, .volumeBoostAvailable:
            return false
        }
    }

    /// A sample at the end of `part` while it plays: the stop was missed. AVPlayer samples the old place until a move has
    /// landed, so one that comes while the clock is nowhere near the end is of the place the listener left, and is
    /// dropped. A stop that was truly missed always finds the clock near, because it runs along with the audio.
    ///
    /// Paused, such a sample must not undo a move either. And once the player rests at the end nothing it samples moves
    /// it from there: the audio ran on for a moment, and a file can be a moment shorter than the book says it is.
    private func isAboutTheEnd(of part: PlayingPart, sampledMs: Int64) -> Bool {
        let isSampledAtEnd = part.isAtEnd(positionMs: sampledMs)
        guard isPlaybackActive else { return isSampledAtEnd || part.isAtEnd(positionMs: bookPositionMs) }
        guard isSampledAtEnd else { return false }
        if isNearTheEnd(of: part) {
            steps.yield(.partEnd(isAudioOver: false))
            positionTracker.update(positionMs: part.stopMs, rate: 0)
        }
        return true
    }

    private func isNearTheEnd(of part: PlayingPart) -> Bool { part.stopMs - bookPositionMs <= Self.nearTheEndMs }

    /// The audio reached the end of the part, in its turn among the instructions: the listener may have moved, paused or
    /// picked something else since. The player rests at the end, where Play finds it.
    func applyPartEnd(isAudioOver: Bool) async {
        guard !isEngineLoading, isPlaybackActive, let part = heldPart else { return }
        // The listener moved away as the audio ended. The engine may have stopped before the move landed, so it is told
        // to play from the new place; if it never stopped, this changes nothing.
        guard isAudioOver || isNearTheEnd(of: part) else { return await engine.play() }
        // It has fallen silent by itself. This is for an end only the position samples saw, and so nothing resumes it.
        await engine.pause()
        guard let loaded = engineBook, isPlaybackActive else { return }
        rest(atTheEndOf: part)
        reportPaused(loaded.bookId)
        await engine.seek(toMs: part.stopMs)
    }

    /// A stream that breaks in the last second of the book has played all there is to hear of its last part. The shared
    /// tracker ends the part, and no error shows.
    private func failedAtTheEnd(of part: PlayingPart) -> Bool {
        guard let loaded = engineBook, isPlaybackActive, part.isHeardOut(failedAtMs: bookPositionMs)
        else { return false }
        progress.onBookFinished(bookId: loaded.bookId, positionMs: bookPositionMs, durationMs: bookDurationMs)
        rest(atTheEndOf: part)
        stopPlayerBehindFailure()
        return true
    }

    /// Paused at the end of `part`. The phase goes first: the shared player pauses a playhead that is past the end and
    /// still sounds.
    private func rest(atTheEndOf part: PlayingPart) {
        pauseCause = nil
        positionTracker.update(positionMs: part.stopMs, rate: 0)
        refreshChapterIndex()
        lastSyncedChapterIndex = chapterIndex
        lastReportedPositionMs = part.stopMs
        enginePhase = .paused
        facts.position(ms: part.stopMs, generation: factGeneration)
        updateNowPlaying()
    }

    /// What plays goes on as something else. A load sets its own stop once it is through.
    func applyPartChange() async {
        guard engineBook != nil, !isEngineLoading else { return }
        updateNowPlaying()
        await engine.setStop(atMs: heldPart?.stopMs)
    }

    /// A move from outside the app, kept inside the part that plays. At its end the player stops, as it does by itself.
    func move(toMs positionMs: Int64) async {
        guard let part = heldPart else {
            // Moved back into it, a book that had ended is only paused: Play goes on from there. The engine was last told
            // to play, so it is told to pause before it has something to play again.
            if enginePhase == .ended, positionMs < bookDurationMs {
                await engine.pause()
                enginePhase = .paused
            }
            return await seek(toMs: positionMs)
        }
        let placeMs = part.clamp(positionMs: positionMs)
        if part.isAtEnd(positionMs: placeMs) {
            if !isAdvancing, part.isAtEnd(positionMs: bookPositionMs) { return }
            await pause()
        }
        await seek(toMs: placeMs)
    }

    /// The next chapter of `part`, or its end after the last one; nothing once it is there.
    func nextTrack(in part: PlayingPart) -> Bool {
        guard !part.isAtEnd(positionMs: bookPositionMs) else { return false }
        let next = ChapterNavigation.shared.nextStartMs(positionMs: bookPositionMs, chapters: chapters)
        steps.yield(.remote(.seekBook(min(next ?? part.stopMs, part.stopMs))))
        return true
    }
}
