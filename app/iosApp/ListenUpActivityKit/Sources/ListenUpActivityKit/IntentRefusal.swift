import Foundation

/// A request ListenUp refused, told in the shared error's own words — the `AppError.message` the app's
/// shared rules wrote for the person listening — so Siri and Shortcuts say exactly what Android's
/// assistant is told.
///
/// `CustomLocalizedStringResourceConvertible` is what App Intents reads for a thrown error's spoken and
/// displayed text (https://developer.apple.com/documentation/appintents/appintenterror); the message is
/// already final, so the resource carries it verbatim rather than as a catalog key.
public struct IntentRefusal: Error, Equatable, LocalizedError, CustomLocalizedStringResourceConvertible {
    public let message: String

    public init(message: String) {
        self.message = message
    }

    public var errorDescription: String? { message }

    public var localizedStringResource: LocalizedStringResource { "\(message)" }
}
