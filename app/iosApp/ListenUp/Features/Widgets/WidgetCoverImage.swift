import Nuke
import Observation
import UIKit

/// A book's cover at the size the widgets draw it: its centre square, no bigger than the largest slot.
enum WidgetCoverImage {
    /// The medium widget's cover, 126 pt, at 3x. WidgetKit refuses a widget whose pictures are much larger than itself.
    nonisolated static let sidePixels: CGFloat = 378

    /// The cover through the app's own image pipeline, so a cached one is found and a missing one is fetched, else the
    /// copy a download left on this device. Nil when neither has it.
    static func jpeg(for cover: WidgetCover) async -> Data? {
        let serverBase = await knownServerBase()
        for serverFailed in [false, true] {
            guard let request = CoverImageRequest.book(
                bookId: cover.bookId,
                coverPath: cover.path,
                coverHash: cover.hash,
                targetPixels: sidePixels,
                serverBase: serverBase,
                serverFailed: serverFailed
            ) else { continue }
            if let image = try? await ImagePipeline.shared.image(for: request) { return await square(image) }
        }
        return nil
    }

    /// The server's address, waited for: in a launch the widgets' first book can come before it.
    private static func knownServerBase() async -> String? {
        for await url in Observations({ ImageServerBase.shared.url }) where url != nil { return url }
        return nil
    }

    /// `image`'s centre square as a JPEG, at most `sidePixels` wide.
    @concurrent
    nonisolated static func square(_ image: UIImage) async -> Data? {
        let shortSide = min(image.size.width, image.size.height)
        guard shortSide > 0 else { return nil }
        let side = min(sidePixels, (shortSide * image.scale).rounded(.down))
        let scale = side / shortSide
        let drawn = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format)
        return renderer.jpegData(withCompressionQuality: 0.85) { _ in
            image.draw(in: CGRect(
                x: (side - drawn.width) / 2, y: (side - drawn.height) / 2, width: drawn.width, height: drawn.height
            ))
        }
    }
}
