import Foundation
import ListenUpActivityKit
@preconcurrency import Shared
@testable import ListenUp

/// A store in a directory of its own, removed with it.
final class TemporaryWidgetStore {
    let directory = FileManager.default.temporaryDirectory.appending(
        path: "widgets-\(UUID().uuidString)", directoryHint: .isDirectory
    )
    var store: WidgetSnapshotStore { WidgetSnapshotStore(directory: directory) }

    /// The cover files there now.
    var coverNames: [String] {
        let covers = directory.appending(path: "covers", directoryHint: .isDirectory)
        return ((try? FileManager.default.contentsOfDirectory(atPath: covers.path)) ?? []).sorted()
    }

    /// Puts something in the snapshot's place that no write can replace.
    func blockSnapshot() throws {
        let file = directory.appending(path: "snapshot.json")
        try FileManager.default.removeItem(at: file)
        try FileManager.default.createDirectory(
            at: file.appending(path: "in-the-way", directoryHint: .isDirectory), withIntermediateDirectories: true
        )
    }

    deinit { try? FileManager.default.removeItem(at: directory) }
}

extension WidgetBook {
    nonisolated static func fixture(
        _ id: String = "b1", title: String = "The Long Orbit", cover: String? = nil,
        progress: Double = 0.4, minutesLeft: Int = 336
    ) -> WidgetBook {
        let shortest = "\(minutesLeft / 60)h \(minutesLeft % 60)m"
        return WidgetBook(
            id: id, title: title, authors: "Mara Ellison", cover: cover, progress: progress,
            timeLeft: WidgetTimeLeft(
                full: "\(shortest) to go", short: "\(shortest) left", shortest: shortest,
                milliseconds: Int64(minutesLeft) * 60_000
            )
        )
    }
}

extension WidgetContent {
    nonisolated static func fixture(
        _ book: WidgetBook = .fixture(), chapter: String? = "Perihelion", isPlaying: Bool = false,
        upNext: [WidgetBook] = []
    ) -> WidgetContent {
        .listening(WidgetListening(book: book, chapter: chapter, isPlaying: isPlaying, upNext: upNext))
    }
}

extension NowListeningBook {
    static func fixture(
        id: String = "b1", coverPath: String? = nil, coverHash: String? = "h1", timeLeftMs: Int64 = 20_160_000,
        partName: String? = nil
    ) -> NowListeningBook {
        NowListeningBook(
            bookId: id, title: "The Long Orbit", authorNames: "Mara Ellison", coverPath: coverPath,
            coverHash: coverHash, progress: 0.5, timeLeftMs: timeLeftMs, partName: partName
        )
    }
}
