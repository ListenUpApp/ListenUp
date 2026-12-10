import Foundation

/// What an `NSError` carries beneath its own domain and code, written for a log line.
///
/// AVFoundation reports most playback failures as a generic top error (`AVFoundationErrorDomain -11800`,
/// "unknown") with the real reason as an underlying error, and Core Audio and AVAudioSession spell their
/// status codes as four characters (`561210739` is `'!ses'`, an expired session). A log that keeps only the
/// top domain and code cannot tell one cause from another.
nonisolated enum ErrorCauses {
    /// The most errors a chain names, so an error that (wrongly) contains itself cannot loop.
    static let maxDepth = 8

    /// `"<domain> <code>"` for [error], then for each underlying error breadth-first, joined by `" ← "`. A code
    /// that spells four printable characters is followed by them in quotes.
    static func chain(of error: NSError) -> String {
        var named: [String] = []
        var pending = [error]
        while !pending.isEmpty, named.count < maxDepth {
            let next = pending.removeFirst()
            named.append(describe(next))
            pending += next.underlyingErrors.map { $0 as NSError }
        }
        return named.joined(separator: " ← ")
    }

    /// The [chain] when it says more than the error's own domain and code (an underlying error, or a
    /// four-character code), else nil.
    static func detail(of error: Error) -> String? {
        let error = error as NSError
        guard !error.underlyingErrors.isEmpty || fourCharacterCode(error.code) != nil else { return nil }
        return chain(of: error)
    }

    private static func describe(_ error: NSError) -> String {
        let code = "\(error.domain) \(error.code)"
        return fourCharacterCode(error.code).map { "\(code) '\($0)'" } ?? code
    }

    /// [code] as the four printable ASCII characters it spells, the way Core Audio writes an `OSStatus`, or nil.
    private static func fourCharacterCode(_ code: Int) -> String? {
        guard code > 0, let word = UInt32(exactly: code) else { return nil }
        let bytes = withUnsafeBytes(of: word.bigEndian) { Array($0) }
        guard bytes.allSatisfy({ (0x20...0x7E).contains($0) }) else { return nil }
        return String(decoding: bytes, as: UTF8.self)
    }
}
