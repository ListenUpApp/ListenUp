import CoreGraphics
import Foundation

/// A picture's dots, row by row, each as red, green, blue and one byte more.
nonisolated struct CoverDots {
    let bytes: [UInt8]
    let width: Int
    let height: Int

    init(bytes: [UInt8], width: Int, height: Int) {
        self.bytes = bytes
        self.width = width
        self.height = height
    }

    /// `image` as so many dots, or nil where there is no memory for them.
    init?(_ image: CGImage, width: Int, height: Int) {
        guard let context = CGContext.dots(width: width, height: height) else { return nil }
        context.interpolationQuality = .high
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        guard let data = context.data else { return nil }
        let rowBytes = context.bytesPerRow
        var bytes: [UInt8] = []
        bytes.reserveCapacity(width * height * 4)
        for row in 0..<height {
            bytes.append(contentsOf: UnsafeRawBufferPointer(start: data + row * rowBytes, count: width * 4))
        }
        self.init(bytes: bytes, width: width, height: height)
    }

    /// How bright the picture looks, from 0 to 1. One strong colour looks brighter than its share in the sum says.
    var light: Double {
        var sums = [0, 0, 0]
        for start in stride(from: 0, to: bytes.count, by: 4) {
            for channel in 0..<3 { sums[channel] += Int(bytes[start + channel]) }
        }
        let means = sums.map { Double($0) / Double(width * height) / 255 }
        return max(Self.luma(means), 0.8 * (means.max() ?? 0))
    }

    /// How bright the three look together, as ITU-R BT.709 weighs them.
    static func luma(_ colour: [Double]) -> Double { 0.2126 * colour[0] + 0.7152 * colour[1] + 0.0722 * colour[2] }

    // MARK: - Bars

    /// How far two dots of one bar may differ in any colour: a compressed picture's bars are never quite even.
    private static let alike = 12
    /// Bars narrower than this share of the picture may be part of it.
    private static let narrowestBar = 0.03
    /// How much two bars facing each other may differ.
    private static let uneven = 0.02

    /// The picture without the even bars above and below a wide cover, or beside a tall one, that make it square. A
    /// cover with a plain margin all round keeps it: that is how it was drawn.
    var withoutBars: CGRect {
        let whole = CGRect(x: 0, y: 0, width: width, height: height)
        let left = (0..<width).prefix { isEvenColumn($0, like: 0) }.count
        let top = (0..<height).prefix { isEvenRow($0, like: 0) }.count
        guard left < width, top < height else { return whole }
        let right = (0..<width).reversed().prefix { isEvenColumn($0, like: width - 1) }.count
        let bottom = (0..<height).reversed().prefix { isEvenRow($0, like: height - 1) }.count
        let hasBarsAcross = Self.areBars(top, bottom, of: height)
        let hasBarsDown = Self.areBars(left, right, of: width)
        guard hasBarsAcross != hasBarsDown else { return whole }
        return hasBarsAcross
            ? CGRect(x: 0, y: top, width: width, height: height - top - bottom)
            : CGRect(x: left, y: 0, width: width - left - right, height: height)
    }

    private static func areBars(_ first: Int, _ second: Int, of all: Int) -> Bool {
        Double(min(first, second)) >= Double(all) * narrowestBar
            && Double(abs(first - second)) <= Double(all) * uneven
    }

    private func isEvenRow(_ row: Int, like other: Int) -> Bool {
        (0..<width).allSatisfy { isAlike(row * width + $0, other * width) }
    }

    private func isEvenColumn(_ column: Int, like other: Int) -> Bool {
        (0..<height).allSatisfy { isAlike($0 * width + column, other) }
    }

    private func isAlike(_ one: Int, _ other: Int) -> Bool {
        (0..<3).allSatisfy { abs(Int(bytes[one * 4 + $0]) - Int(bytes[other * 4 + $0])) <= Self.alike }
    }
}

/// How much of a cover's light is let through. A pale one is turned down more, so that all give about the same.
nonisolated enum CoverDimming {
    case front
    case wall

    /// - Parameter light: How bright the cover is, from 0 to 1.
    func share(light: Double) -> Double {
        switch self {
        case .front: min(max(0.24 / max(light, 0.01), 0.16), 0.62)
        case .wall: min(max(0.115 / max(light, 0.01), 0.10), 0.42)
        }
    }
}

nonisolated extension CGContext {
    /// Somewhere to draw so many dots, in sRGB.
    static func dots(width: Int, height: Int, isClear: Bool = false) -> CGContext? {
        guard let colours = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        let alpha: CGImageAlphaInfo = isClear ? .premultipliedLast : .noneSkipLast
        return CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: colours,
            bitmapInfo: alpha.rawValue
        )
    }
}

/// The colours of a cover, spread out until nothing of its shape is left, turned down to one light for every cover.
nonisolated enum CoverGround {
    /// The side of the tiny square a cover is made into before its colours are spread out.
    static let seedSide = 48
    static let width = 960
    static let height = 540

    private static let light = 0.095
    private static let moreColour = 1.65
    /// Enough grain to break up the steps between dark colours, which would show as bands.
    private static let grain = 1.5

    /// The ground, of a slice from the middle of the cover.
    ///
    /// - Parameter seed: The cover as `seedSide` by `seedSide` dots.
    static func dots(of seed: CoverDots) -> CoverDots {
        let cells = (0..<seedSide).map { Bell(at: Double($0), blur: 5, reach: 15) }
        var channels = (0..<3).map { channel -> [Double] in
            let one = stride(from: channel, to: seed.bytes.count, by: 4).map { Double(seed.bytes[$0]) }
            return stretchedAcross(stretchedDown(one, rows: cells), columns: cells)
        }
        saturate(&channels)
        let dotsToACell = Double(width) / Double(seedSide)
        let above = Double(width - height) / 2
        let rows = (0..<height).map { Bell(at: (Double($0) + above + 0.5) / dotsToACell - 0.5, blur: 1.3, reach: 4) }
        let columns = (0..<width).map { Bell(at: (Double($0) + 0.5) / dotsToACell - 0.5, blur: 1.3, reach: 4) }
        let slices = channels.map { stretchedDown($0, rows: rows) }
        let means = slices.map { $0.reduce(0, +) / Double($0.count) }
        let down = light * 255 / max(CoverDots.luma(means), 1)
        let spread = slices.map { stretchedAcross($0, columns: columns) }
        var bytes = [UInt8](repeating: 255, count: width * height * 4)
        for dot in 0..<(width * height) {
            let speck = (Double.random(in: 0...1) + Double.random(in: 0...1) - 1) * grain
            for channel in 0..<3 {
                bytes[dot * 4 + channel] = UInt8(min(max(spread[channel][dot] * down + speck, 0), 255).rounded())
            }
        }
        return CoverDots(bytes: bytes, width: width, height: height)
    }

    /// How much each cell from `first` on adds to one dot. Past the edges the outermost cell goes on.
    private struct Bell {
        let cells: [Int]
        let shares: [Double]

        init(at place: Double, blur: Double, reach: Int) {
            let first = Int(place) - reach
            let around = Array(first..<(first + 2 * reach + 2))
            let bells = around.map { CoverGround.bell((Double($0) - place) / blur) }
            let all = bells.reduce(0, +)
            cells = around.map { min(max($0, 0), CoverGround.seedSide - 1) }
            shares = bells.map { $0 / all }
        }
    }

    static func bell(_ place: Double) -> Double { exp(-place * place / 2) }

    private static func stretchedDown(_ channel: [Double], rows: [Bell]) -> [Double] {
        rows.flatMap { row -> [Double] in
            (0..<seedSide).map { column -> Double in
                var sum = 0.0
                for at in row.cells.indices { sum += channel[row.cells[at] * seedSide + column] * row.shares[at] }
                return sum
            }
        }
    }

    private static func stretchedAcross(_ channel: [Double], columns: [Bell]) -> [Double] {
        stride(from: 0, to: channel.count, by: seedSide).flatMap { row -> [Double] in
            columns.map { column -> Double in
                var sum = 0.0
                for at in column.cells.indices { sum += channel[row + column.cells[at]] * column.shares[at] }
                return sum
            }
        }
    }

    /// Makes the colours stronger, without making anything lighter.
    private static func saturate(_ channels: inout [[Double]]) {
        for at in channels[0].indices {
            let colour = channels.map { $0[at] }
            let middle = ((colour.max() ?? 0) + (colour.min() ?? 0)) / 2
            for channel in channels.indices {
                channels[channel][at] = min(max(middle + (colour[channel] - middle) * moreColour, 0), 255)
            }
        }
    }
}
