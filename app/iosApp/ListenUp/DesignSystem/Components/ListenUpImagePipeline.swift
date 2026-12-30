import Foundation
import Nuke

/// The app's one Nuke pipeline, installed at launch before any image view appears.
///
/// Nuke's default pipeline caches on disk only through `URLCache`, which keys on the URL, honours the
/// server's cache headers and never stores the resized thumbnails every list actually shows
/// (2026-09-29 iOS audit, performance). This one:
/// - uses a `DataCache` keyed on each request's token-free image identity (`"<bookId>:<coverHash>"`
///   for covers), so a cover fetched once is there offline and across token rotation;
/// - stores both the original bytes and the processed thumbnails (`storeAll`), so a scroll back
///   through the library decodes a small thumbnail instead of re-resizing the original;
/// - loads through `AuthenticatingDataLoader`, which adds the access token for the connected server.
enum ListenUpImagePipeline {
    /// Big enough for a large library's thumbnails plus the originals behind the ones opened recently.
    static let diskCacheLimit = 300 * 1024 * 1024

    /// The most one image download may be before Nuke cancels it. The server caps a cover at 10 MiB;
    /// twice that leaves room for contributor photos and avatars and still refuses a runaway response.
    static let maximumImageBytes = 20 * 1024 * 1024

    /// `decodedImageLimit` is how many bytes of decoded images may stay in memory; nil leaves that to Nuke.
    static func makeConfiguration(
        dataLoader: any DataLoading, decodedImageLimit: Int? = nil
    ) -> ImagePipeline.Configuration {
        var configuration = ImagePipeline.Configuration.withDataCache(
            name: "audio.listenup.images",
            sizeLimit: diskCacheLimit
        )
        configuration.dataLoader = dataLoader
        configuration.dataCachePolicy = .storeAll
        configuration.maximumResponseDataSize = maximumImageBytes
        if let decodedImageLimit { configuration.imageCache = ImageCache(costLimit: decodedImageLimit) }
        return configuration
    }

    static func install(decodedImageLimit: Int? = nil) {
        ImagePipeline.shared = ImagePipeline(
            configuration: makeConfiguration(
                dataLoader: AuthenticatingDataLoader.shared, decodedImageLimit: decodedImageLimit
            )
        )
    }
}
