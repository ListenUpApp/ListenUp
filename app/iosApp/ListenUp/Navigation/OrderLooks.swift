import SwiftUI

/// The looks at a reading order that are over: the reader followed the order, picked another, or it left the page.
/// A page rebuilt or restored after that shows what they follow, not the order it was opened on.
///
/// Kept beside the paths because a `NavigationPath` cannot be edited in place: replacing the destination would rebuild
/// the page on screen.
@Observable
final class OrderLooks {
    private(set) var ended: Set<UUID> = []

    init(ended: Set<UUID> = []) { self.ended = ended }

    func end(_ destination: SeriesDestination) {
        if let look = destination.lookId { ended.insert(look) }
    }

    /// The order `destination`'s page opens on; nil once its look is over.
    func orderId(for destination: SeriesDestination) -> String? {
        if let look = destination.lookId, ended.contains(look) { nil } else { destination.orderId }
    }

    /// The ended looks still in `paths`, as they are saved.
    func ended(in paths: [ShellSceneState.Entry]) -> Set<UUID> {
        guard !ended.isEmpty, let saved = try? JSONEncoder().encode(paths) else { return [] }
        return ended.filter { saved.range(of: Data($0.uuidString.utf8)) != nil }
    }
}
