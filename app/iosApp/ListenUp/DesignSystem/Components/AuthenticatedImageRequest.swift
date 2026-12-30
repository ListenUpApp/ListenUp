import Foundation
import Nuke
@preconcurrency import Shared

/// The shared authenticated-image-request core behind `CoverImageRequest` and
/// `ContributorImageRequest`: resize processors, the local-file request, and the authenticated
/// server request (Bearer header, URL-keyed cache so a cached image survives token rotation).
///
/// The two public builders keep their resource-specific head (how they resolve the local file and
/// the endpoint URL) and route the common tail through here, so the token/`URLRequest`/cache shape
/// lives in exactly one place. A future image resource (e.g. series artwork) should reuse this
/// rather than copying the tail a third time.
enum AuthenticatedImageRequest {
    /// Resize processors for a target pixel width (empty when `targetPixels <= 0`).
    static func processors(targetPixels: CGFloat) -> [any ImageProcessing] {
        targetPixels > 0 ? [ImageProcessors.Resize(width: targetPixels, unit: .pixels)] : []
    }

    /// Resize processors for an image shown whole inside a square: its longer side comes to `squarePixels`, so that a
    /// tall cover isn't kept larger than it is shown.
    static func processors(fittingSquare squarePixels: CGFloat) -> [any ImageProcessing] {
        guard squarePixels > 0 else { return [] }
        let square = CGSize(width: squarePixels, height: squarePixels)
        return [ImageProcessors.Resize(size: square, unit: .pixels, contentMode: .aspectFit)]
    }

    /// A Nuke request for a durable local file path. `cacheKey`, when supplied, overrides Nuke's
    /// URL-derived cache key so a content change at a stable path still busts the cache.
    /// `isPrivate` keeps the resized picture out of the disk cache, which nothing empties when someone is removed.
    static func localFile(
        _ path: String,
        processors: [any ImageProcessing],
        cacheKey: String? = nil,
        isPrivate: Bool = false
    ) -> ImageRequest {
        var request = ImageRequest(
            url: URL(fileURLWithPath: path), processors: processors, options: isPrivate ? .disableDiskCache : []
        )
        if let cacheKey { request.imageID = cacheKey }
        return request
    }

    /// A Nuke request for an authenticated server URL: attaches `Authorization: Bearer` but keys the
    /// cache on `cacheKey` when supplied (else the URL, Nuke's default) so a cached image survives
    /// token rotation and never re-downloads just because the access token rotated.
    static func authenticated(
        url: URL,
        processors: [any ImageProcessing],
        cacheKey: String? = nil
    ) async -> ImageRequest? {
        // freshAccessToken (not accessToken): the image URLSession path bypasses the RPC channel's
        // 401-heal, so a stale token here 401s forever with no retry — the "photo won't refresh" bug.
        // This refreshes the token when it's expired before attaching it.
        let token = try? await KoinHelper.shared.freshAccessToken()
        // No token → return no request rather than firing a tokenless one: an authenticated endpoint
        // answers that with a 401, which Nuke records as a hard failure (no auto-retry). `try? await`
        // also collapses a *cancelled* token fetch to nil, so a superseded task stops here too instead
        // of 401ing. nil leaves the caller's `request` untouched; the successor task rebuilds with a
        // fresh token. (Honors "never swallow cancellation into a bad request".)
        guard let token else { return nil }
        var urlRequest = URLRequest(url: url)
        urlRequest.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        var request = ImageRequest(urlRequest: urlRequest, processors: processors)
        if let cacheKey { request.imageID = cacheKey }
        return request
    }
}
