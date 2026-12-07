import Foundation
import Testing
@testable import ListenUp

@Suite("AudioSegment & SegmentMath")
struct AudioSegmentTests {
    private let segments = [
        AudioSegment(url: URL(string: "file:///a.m4a")!, durationMs: 1000, offsetMs: 0),
        AudioSegment(url: URL(string: "file:///b.m4a")!, durationMs: 2000, offsetMs: 1000),
        AudioSegment(url: URL(string: "file:///c.m4a")!, durationMs: 500, offsetMs: 3000)
    ]

    @Test func endOffsetIsOffsetPlusDuration() {
        #expect(segments[1].endOffsetMs == 3000)
    }

    @Test func segmentIndexFindsContainingSegment() {
        #expect(SegmentMath.segmentIndex(forPositionMs: 0, in: segments) == 0)
        #expect(SegmentMath.segmentIndex(forPositionMs: 999, in: segments) == 0)
        #expect(SegmentMath.segmentIndex(forPositionMs: 1000, in: segments) == 1)
        #expect(SegmentMath.segmentIndex(forPositionMs: 2999, in: segments) == 1)
        #expect(SegmentMath.segmentIndex(forPositionMs: 3000, in: segments) == 2)
    }

    @Test func segmentIndexClampsPastEndToLastSegment() {
        #expect(SegmentMath.segmentIndex(forPositionMs: 99_999, in: segments) == 2)
    }

    @Test func segmentIndexIsNilForEmpty() {
        #expect(SegmentMath.segmentIndex(forPositionMs: 0, in: []) == nil)
    }

    // MARK: - Which URL plays

    private func file(local: String? = nil, hls: String? = nil) -> PreparedFile {
        PreparedFile(localPath: local, streamingUrl: "https://s.test/audio/a.m4b", durationMs: 1000, startOffsetMs: 0,
                     hlsUrl: hls)
    }

    @Test func aStreamedOriginalPlaysTheOriginal() {
        #expect(AudioSegment.resolve([file()]).map(\.url.absoluteString) == ["https://s.test/audio/a.m4b"])
    }

    /// The server offers a transcode only when it decided this device can't decode the original: play that.
    @Test func aTranscodeOfferedPlaysTheTranscode() {
        let resolved = AudioSegment.resolve([file(hls: "https://s.test/hls/a/master.m3u8")])
        #expect(resolved.map(\.url.absoluteString) == ["https://s.test/hls/a/master.m3u8"])
    }

    /// A file on the device never streams, transcode or not.
    @Test func aDownloadedFilePlaysFromDiskEvenWithATranscodeOffered() {
        let resolved = AudioSegment.resolve([file(local: "/books/a.m4b", hls: "https://s.test/hls/a/master.m3u8")])
        #expect(resolved.map(\.url) == [URL(fileURLWithPath: "/books/a.m4b")])
    }
}
