import Foundation
import ListenupContract
import SwiftUI
@preconcurrency import Shared

/// Turns every `AppError` on the shared bus into a system alert (via `ErrorAlertCenter`).
///
/// The iOS counterpart of Compose's `GlobalErrorSnackbar` — the same role, the platform's own
/// surface (iosApp rule 10) — mounted in the same place in the hierarchy: on the authenticated
/// shell, not the app root. The pre-auth screens — server connect,
/// login, register, claim invite — already render their failures inline with `ErrorBanner`, so a
/// root-level consumer would say everything twice before the user is even signed in.
///
/// Before this existed, `ErrorBus` had ~106 `emit` sites across the shared code and not one Swift
/// consumer, so every ViewModel following the canonical `errorBus.emit(result.error)` failure branch
/// produced a snackbar on Android and nothing at all here. That was invisible in review, because the
/// ViewModel looked correct.
///
/// **One accepted divergence from Compose.** Compose enriches `AuthError.RateLimited` with the
/// concrete `retryAfterSeconds`, and iOS shows that subtype's constant instead ("Too many attempts.
/// Try again later."). `AuthError` and its subtypes are deliberately absent from the Swift Export
/// surface — only the `AppError` interface is exported — so Swift cannot name the type to read the
/// field, and widening the export surface for one sentence is the wrong trade. Less specific, never
/// wrong.
@Observable
final class GlobalErrorObserver {
    /// The process's one consumer of the error bus, or nil before the first sign-in.
    private(set) static var shared: GlobalErrorObserver?

    /// Start posting bus errors to `ErrorAlertCenter.shared`. Called on authentication — resolving
    /// the bus earlier would touch the shared graph before a session exists. Later calls do nothing.
    static func activate() {
        if shared == nil { shared = GlobalErrorObserver(center: .shared) }
    }

    /// Stops listening to the open profile's bus. The next sign-in's `activate` listens to its own.
    static func deactivate() { shared = nil }

    private let bridge = FlowBridge()

    init(center: ErrorAlertCenter, errorBus: ErrorBus = KoinHelper.shared.getErrorBus()) {
        bridge.bind(errorBus.errors) { [weak center] error in
            // Logged as well as shown: the on-screen sentence is for the reader, the log line is for
            // whoever has to find out why. `debugInfo` carries the per-instance technical detail that
            // `message` deliberately does not.
            Log.error("AppError [\(error.code)] \(error.message)", detail: error.debugInfo)
            guard Self.postsToSharedAlert(code: error.code) else { return }
            center?.post(Self.alert(for: error))
        }
    }

    /// The alert for `error`. "Something went wrong" is for a fault, so an error that isn't one is its own title.
    static func alert(for error: any AppError) -> ErrorAlert {
        if saysItAll(error) { return ErrorAlert(title: error.message, message: nil) }
        return ErrorAlert(message: alertText(
            code: error.code, message: error.message, correlationId: error.correlationId
        ))
    }

    /// Whether nothing went wrong: a save that went through with something left out or still to come, or something this
    /// server is too old for, or that has to wait for the first connection to it.
    private static func saysItAll(_ error: any AppError) -> Bool {
        error is TransportErrorChapterTitlesNotKept || error is TransportErrorPhotoPositionNotKept
            || error is TransportErrorImageNotUploaded || error is TransportErrorImageUploadQueued
            || error is TransportErrorServerTooOld || error is TransportErrorServerNeverReached
    }

    /// Whether the shared alert presents this error. A refused delete because another book shares the folder is
    /// presented by Book Detail's own alert, which names that book; posting it here too would stack two alerts.
    static func postsToSharedAlert(code: String) -> Bool {
        code != "BOOK_FOLDER_NOT_EXCLUSIVE"
    }

    /// What the alert says: the error's own words, except that a genuine server fault (`INTERNAL_ERROR` with a
    /// correlation id) also names its reference, the head of that id, so a screenshot leads straight to the
    /// server's log line. The same rule as Kotlin's `AppError.serverReference`, read from the exported fields.
    static func alertText(code: String, message: String, correlationId: String?) -> String {
        guard code == "INTERNAL_ERROR",
              let id = correlationId?.trimmingCharacters(in: .whitespaces), !id.isEmpty
        else { return message }
        return String(localized: .errorServerReference(String(id.prefix(8))))
    }
}
