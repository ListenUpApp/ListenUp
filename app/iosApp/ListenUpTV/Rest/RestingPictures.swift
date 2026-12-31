import Nuke
import SwiftUI
@preconcurrency import Shared

/// The still pictures a resting screen moves about while a book plays. Each is made once, before it shows.
struct RestingPictures {
    /// What moves behind the cover.
    enum Behind {
        /// Covers of other books. It repeats in all directions.
        case wall(CGImage, bookIds: Set<String>)
        /// The colours of the cover in front, for a library too small for a wall.
        case ground(CGImage)
    }

    let bookId: String
    /// Turned down, with its corners cut; nil only where there was no memory for it.
    let cover: CGImage?
    let coverSize: CGSize
    let behind: Behind?
}

/// Makes a resting screen's pictures. One cover at a time, each decoded no larger than it is shown and let go before
/// the next, and none of them kept in the app's own image cache.
enum RestingPainter {
    /// A square cover is this high, or a wide one this wide, in points.
    private static let coverHeight = 460.0
    private static let coverWidth = 620.0
    /// An Apple TV draws two dots to a point.
    private static let dotsToAPoint = 2.0

    /// How long the screen waits for the cover in front, and for all of those behind it.
    private static let coverWaits = Duration.seconds(5)
    private static let wallWaits = Duration.seconds(10)

    /// The pictures for `book`. It always comes back with some within seconds, whatever the network does.
    ///
    /// - Parameter before: What is behind the book before it, and stays when `book` isn't in it.
    static func paint(_ book: BookRow, before: RestingPictures.Behind? = nil) async -> RestingPictures {
        let cover = await coverImage(of: book, dots: coverWidth * dotsToAPoint, within: coverWaits)
        var behind = before
        switch before {
        case .wall(_, let ids)? where !ids.contains(book.id): break
        default: behind = await wall(behind: book)
        }
        let front = await FrontPicture.make(of: cover, withGround: behind == nil)
        if behind == nil { behind = front.ground.map { .ground($0) } }
        return RestingPictures(bookId: book.id, cover: front.cover, coverSize: front.size, behind: behind)
    }

    private static func wall(behind book: BookRow) async -> RestingPictures.Behind? {
        guard let drawn = try? await KoinHelper.shared.drawLibraryWall(playingBookId: book.id) else { return nil }
        let places = drawn.map(BookRow.init)
        guard places.count == WallPainting.places, let painting = WallPainting() else { return nil }
        let deadline = ContinuousClock.now + wallWaits
        for (number, other) in places.enumerated() where places.firstIndex(where: { $0.id == other.id }) == number {
            let cover = await coverImage(
                of: other, dots: WallPainting.coverDots, within: ContinuousClock.now.duration(to: deadline),
                isLocalFirst: true
            )
            guard !Task.isCancelled else { return nil }
            await painting.draw(cover, at: places.indices.filter { places[$0].id == other.id })
        }
        return await painting.picture.map { .wall($0, bookIds: Set(places.map(\.id))) }
    }

    /// The book's cover, or the plain tile with its name for a book without, or whose own doesn't come in time.
    ///
    /// - Parameter isLocalFirst: Whether the downloaded file does, though the server's may be newer.
    private static func coverImage(
        of book: BookRow, dots: CGFloat, within limit: Duration, isLocalFirst: Bool = false
    ) async -> CGImage? {
        let hasCover = book.coverPath != nil || book.coverHash != nil
        if hasCover, limit > .zero {
            let requests = [isLocalFirst, !isLocalFirst].compactMap { isLocal in
                CoverImageRequest.book(
                    bookId: book.id, coverPath: book.coverPath, coverHash: book.coverHash, targetPixels: dots,
                    serverBase: ImageServerBase.shared.url, serverFailed: isLocal
                )
            }
            if let image = await load(requests, within: limit) { return image }
        }
        let renderer = ImageRenderer(
            content: CoverName(book: book).frame(width: coverHeight, height: coverHeight)
        )
        renderer.scale = min(dots / coverHeight, dotsToAPoint)
        return renderer.cgImage
    }

    /// The first of `requests` that brings a picture.
    private static func load(_ requests: [ImageRequest], within limit: Duration) async -> CGImage? {
        await withTaskGroup(of: CGImage?.self) { group in
            group.addTask {
                for var request in requests where !Task.isCancelled {
                    request.options.insert(.disableMemoryCache)
                    // Behind every cover that somebody is looking at.
                    request.priority = .low
                    // What a file holds may be older than what the cache's key says.
                    if request.url?.isFileURL == true { request.options.insert(.disableDiskCache) }
                    if let image = try? await ImagePipeline.shared.image(for: request).cgImage { return image }
                }
                return nil
            }
            group.addTask {
                try? await Task.sleep(for: limit)
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
    }
}

private extension BookRow {
    init(_ book: WallBook) {
        self.init(
            id: book.id, title: book.title, authorNames: book.authorName ?? "", hasDocuments: false,
            coverPath: book.coverPath, coverHash: book.coverHash
        )
    }
}

/// The cover in front, and the ground made of its colours where one is needed.
nonisolated private struct FrontPicture {
    let cover: CGImage?
    /// In points.
    let size: CGSize
    let ground: CGImage?

    private static let height = 460.0
    private static let widest = 620.0
    private static let rounding = 34.0
    private static let dotsToAPoint = 2.0
    /// The most of a 1920 by 1080 screen's dots that one of the cover's may fill.
    private static let coarsest = 1.8
    /// A cover this close to square is cut to one.
    private static let almostSquare = 1.05

    @concurrent
    static func make(of image: CGImage?, withGround needsGround: Bool) async -> FrontPicture {
        guard let image, let dots = CoverDots(image, width: image.width, height: image.height) else {
            return FrontPicture(cover: nil, size: CGSize(width: height, height: height), ground: nil)
        }
        let cut = image.cropping(to: dots.withoutBars) ?? image
        let size = shown(width: Double(cut.width), height: Double(cut.height))
        let context = CGContext.dots(
            width: Int((size.width * dotsToAPoint).rounded()), height: Int((size.height * dotsToAPoint).rounded()),
            isClear: true
        )
        context?.scaleBy(x: dotsToAPoint, y: dotsToAPoint)
        context?.drawCover(cut, in: CGRect(origin: .zero, size: size), rounding: rounding, dimming: .front)
        let seed = needsGround
            ? CoverDots(cut, width: CoverGround.seedSide, height: CoverGround.seedSide) : nil
        return FrontPicture(
            cover: context?.makeImage(), size: size, ground: seed.flatMap { CoverGround.dots(of: $0).image }
        )
    }

    private static func shown(width: Double, height: Double) -> CGSize {
        let shape = width / height
        var size = CGSize(width: Self.height * shape, height: Self.height)
        if (1 / almostSquare...almostSquare).contains(shape) {
            size.width = Self.height
        } else if shape > 1 {
            size = CGSize(width: widest, height: widest / shape)
        }
        let fits = min(1, coarsest * min(width, height) / min(size.width, size.height))
        return CGSize(width: size.width * fits, height: size.height * fits)
    }
}

/// The covers behind the book, as one picture that repeats in all directions.
actor WallPainting {
    static let places = columns * rows
    private static let columns = 6
    private static let rows = 4
    private static let place = 410.0
    private static let cover = 380.0
    private static let rounding = 26.0
    /// Drawn this small and shown half as large again: it is dark, and a third of the memory.
    private static let dotsToAPoint = 1 / 1.5
    static let coverDots = (cover * dotsToAPoint).rounded()

    private static let dotsWide = (RestMotion.wall.width * dotsToAPoint).rounded()
    private static let dotsTall = (RestMotion.wall.height * dotsToAPoint).rounded()
    /// How many dots of the next copy it has at its right and its foot. The next one lies on them, so that no edge
    /// between two lets the dark through.
    private static let overlap = 2.0
    /// How large the picture is shown, with the overlap: a little more than the wall it repeats after.
    static let shown = CGSize(
        width: RestMotion.wall.width * (1 + overlap / dotsWide),
        height: RestMotion.wall.height * (1 + overlap / dotsTall)
    )

    private let context: CGContext

    init?() {
        guard let context = CGContext.dots(
            width: Int(Self.dotsWide + Self.overlap), height: Int(Self.dotsTall + Self.overlap)
        ) else { return nil }
        // From the top left, like the screen.
        context.translateBy(x: 0, y: CGFloat(context.height))
        context.scaleBy(x: Self.dotsWide / RestMotion.wall.width, y: -Self.dotsTall / RestMotion.wall.height)
        self.context = context
    }

    var picture: CGImage? { context.makeImage() }

    func draw(_ image: CGImage?, at places: [Int]) {
        guard let image, let dots = CoverDots(image, width: image.width, height: image.height) else { return }
        let cut = image.cropping(to: dots.withoutBars) ?? image
        let whole = CGRect(origin: .zero, size: Self.shown)
        for place in places {
            let row = place / Self.columns
            let left = Double(place % Self.columns) * Self.place + (row.isMultiple(of: 2) ? 0 : Self.place / 2)
            let top = Double(row) * Self.place
            // What reaches past an edge comes in again at the one across, and what stands at one shows in the overlap.
            let squares = [top, top + RestMotion.wall.height].flatMap { y -> [CGRect] in
                [left - RestMotion.wall.width, left, left + RestMotion.wall.width].map { x -> CGRect in
                    CGRect(x: x, y: y, width: Self.cover, height: Self.cover)
                }
            }
            for square in squares where square.intersects(whole) {
                context.saveGState()
                context.translateBy(x: square.minX, y: square.maxY)
                context.scaleBy(x: 1, y: -1)
                context.drawCover(
                    cut, in: CGRect(origin: .zero, size: square.size), rounding: Self.rounding, dimming: .wall
                )
                context.restoreGState()
            }
        }
    }
}

private nonisolated extension CGContext {
    /// Fills `frame` with `image`, as far as it is of that shape, with its corners cut and the light turned down.
    func drawCover(_ image: CGImage, in frame: CGRect, rounding: CGFloat, dimming: CoverDimming) {
        let light = CoverDots(image, width: 64, height: 64)?.light ?? 1
        let scale = max(frame.width / CGFloat(image.width), frame.height / CGFloat(image.height))
        let size = CGSize(width: CGFloat(image.width) * scale, height: CGFloat(image.height) * scale)
        saveGState()
        addPath(CGPath(roundedRect: frame, cornerWidth: rounding, cornerHeight: rounding, transform: nil))
        clip()
        interpolationQuality = .high
        draw(image, in: CGRect(
            x: frame.midX - size.width / 2, y: frame.midY - size.height / 2, width: size.width, height: size.height
        ))
        setFillColor(gray: 0, alpha: 1 - dimming.share(light: light))
        fill(frame)
        restoreGState()
    }
}

private nonisolated extension CoverDots {
    var image: CGImage? {
        guard let context = CGContext.dots(width: width, height: height), let data = context.data else { return nil }
        for row in 0..<height {
            bytes[(row * width * 4)..<((row + 1) * width * 4)].withUnsafeBytes { dots in
                guard let start = dots.baseAddress else { return }
                (data + row * context.bytesPerRow).copyMemory(from: start, byteCount: dots.count)
            }
        }
        return context.makeImage()
    }
}
