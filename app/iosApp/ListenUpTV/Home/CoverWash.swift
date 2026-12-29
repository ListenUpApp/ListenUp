import CoreImage.CIFilterBuiltins
import Nuke
import SwiftUI

/// The colour of the cover in focus, for the page behind it.
@Observable
final class CoverWash {
    private(set) var colour: Color = .clear

    /// Focus passes over covers on its way: only one it rests on changes the page.
    private static let rest: Duration = .milliseconds(300)
    private static let sample: CGFloat = 64

    func follow(_ book: BookRow?) async {
        guard let book else { return }
        try? await Task.sleep(for: Self.rest)
        guard !Task.isCancelled, let average = await Self.colour(of: book), !Task.isCancelled else { return }
        colour = Color(uiColor: average.uiColor)
    }

    /// The one colour that a book's cover comes to, or nil when it can't be read.
    static func colour(of book: BookRow) async -> SRGBColor? {
        guard let request = CoverImageRequest.book(
            bookId: book.id, coverPath: book.coverPath, coverHash: book.coverHash, targetPixels: sample,
            serverBase: ImageServerBase.shared.url
        ), let image = try? await ImagePipeline.shared.image(for: request).cgImage else { return nil }
        return await average(of: image)
    }

    /// Costly to make, and made to be shared between threads.
    nonisolated private static let context = CIContext()

    @concurrent
    nonisolated static func average(of image: CGImage) async -> SRGBColor? {
        let filter = CIFilter.areaAverage()
        filter.inputImage = CIImage(cgImage: image)
        filter.extent = CGRect(x: 0, y: 0, width: image.width, height: image.height)
        guard let output = filter.outputImage else { return nil }
        var pixel = [UInt8](repeating: 0, count: 4)
        context.render(
            output, toBitmap: &pixel, rowBytes: 4, bounds: CGRect(x: 0, y: 0, width: 1, height: 1), format: .RGBA8,
            colorSpace: CGColorSpace(name: CGColorSpace.sRGB)
        )
        return SRGBColor(red: Double(pixel[0]) / 255, green: Double(pixel[1]) / 255, blue: Double(pixel[2]) / 255)
    }
}

/// A dark glow of one colour, black at the edges. It changes with every book, so nothing stands still.
struct WashView: View {
    let colour: Color

    var body: some View {
        Color.black.overlay {
            GeometryReader { room in
                RadialGradient(
                    colors: [colour.opacity(0.3), .clear], center: UnitPoint(x: 0.72, y: 0.18), startRadius: 0,
                    endRadius: room.size.width * 0.7
                )
            }
        }
        .animation(.smooth(duration: 0.8), value: colour)
        .accessibilityHidden(true)
    }
}

extension SRGBColor {
    /// How bright it is, from 0 to 1, as ITU-R BT.709 weighs the three.
    var light: Double { 0.2126 * red + 0.7152 * green + 0.0722 * blue }
}
