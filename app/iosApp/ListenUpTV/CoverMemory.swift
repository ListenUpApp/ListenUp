import Foundation

/// How much memory decoded covers may take on a television.
///
/// Nuke allows 15% of the device's memory, up to 768 MB: far more than a television shows, on a device that ends an
/// app for using too much. On a 4K screen a cover five across is 640 pixels wide, 1.6 MB, and at most twenty of them
/// show at once. This holds the page and more than one on either side of it, and what scrolls past pushes out the
/// oldest, the larger covers of Home among them. Nuke empties the cache by itself when the system warns that memory is
/// short.
enum CoverMemory {
    static let most = 150 * 1024 * 1024

    /// The smaller of `most` and 15% of what the device has.
    static func limit(physicalMemory: UInt64) -> Int {
        min(most, Int(physicalMemory / 100 * 15))
    }
}
