import Foundation

/// The files the app leaves for its widgets in the App Group: one snapshot, and the shown books' small covers.
///
/// Every file is replaced whole, so a widget reading while the app writes sees the old one or the new one. They stay
/// readable while the phone is locked, once it has been unlocked since it started: the Lock Screen draws them.
public struct WidgetSnapshotStore: Sendable {
    /// The App Group both targets' entitlements name.
    public static let appGroup = "group.com.calypsan.listenup.client"

    /// The store both processes share, or nil where the App Group is missing, as in an unsigned build.
    public static var shared: WidgetSnapshotStore? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
            .map { WidgetSnapshotStore(directory: $0.appending(path: "Widgets", directoryHint: .isDirectory)) }
    }

    private let directory: URL
    private var snapshotFile: URL { directory.appending(path: "snapshot.json") }
    private var coversDirectory: URL { directory.appending(path: "covers", directoryHint: .isDirectory) }

    public init(directory: URL) {
        self.directory = directory
    }

    // MARK: - Snapshot

    /// The last snapshot, or nil when there is none this version can read.
    public func read() -> WidgetSnapshot? {
        guard let data = try? Data(contentsOf: snapshotFile) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    /// Replaces the snapshot, and drops every cover it does not show.
    public func write(_ snapshot: WidgetSnapshot) throws {
        try save(JSONEncoder().encode(snapshot), to: snapshotFile)
        let listening = snapshot.content.listening
        let shown = listening.map { [$0.book] + $0.upNext } ?? []
        try removeCovers(except: Set(shown.compactMap { $0.cover }))
    }

    /// Removes everything, for when nothing may be left behind.
    public func removeAll() throws {
        guard FileManager.default.fileExists(atPath: directory.path) else { return }
        try FileManager.default.removeItem(at: directory)
    }

    // MARK: - Covers

    /// The file name for one version of a book's cover: a new cover is a new file.
    public static func coverName(bookId: String, version: String?) -> String {
        let name = "\(bookId)-\(version ?? "0")"
        return String(name.map { $0.isLetter || $0.isNumber || $0 == "-" ? $0 : "_" }) + ".jpg"
    }

    public func coverFile(_ name: String) -> URL { coversDirectory.appending(path: name) }

    public func hasCover(_ name: String) -> Bool {
        FileManager.default.fileExists(atPath: coverFile(name).path)
    }

    public func writeCover(_ jpeg: Data, named name: String) throws {
        try save(jpeg, to: coverFile(name))
    }

    private func removeCovers(except shown: Set<String>) throws {
        guard FileManager.default.fileExists(atPath: coversDirectory.path) else { return }
        for name in try FileManager.default.contentsOfDirectory(atPath: coversDirectory.path)
        where !shown.contains(name) {
            try FileManager.default.removeItem(at: coverFile(name))
        }
    }

    private func save(_ data: Data, to file: URL) throws {
        try FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(), withIntermediateDirectories: true
        )
        try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}
