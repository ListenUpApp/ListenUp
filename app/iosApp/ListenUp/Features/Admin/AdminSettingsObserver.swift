import Foundation
import ListenupContract
@preconcurrency import Shared

/// Observes `AdminSettingsViewModel` — flattens the sealed `AdminSettingsUiState` into a
/// SwiftUI-native `AdminSettingsPhase` for the SERVER section of the admin screen.
///
/// Server name and remote URL are edit-buffer fields the user mutates locally; `isDirty`
/// gates the Save affordance and `isSaving` shows progress. A failure surfaces the typed
/// `AppError`'s message — iOS maps the typed error to inline state, never the Compose
/// errorBus (iosApp rule 10).
///
/// Thin over `FlowBridge`, mirroring `SettingsObserver`.
@Observable
final class AdminSettingsObserver {
    // MARK: - State

    private(set) var phase: AdminSettingsPhase = .loading

    // MARK: - Dependencies

    private let viewModel: AdminSettingsViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: AdminSettingsViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    func reload() { viewModel.loadSettings() }
    /// `reload()` for a pull-to-refresh: returns when the settings have loaded.
    func reloadNow() async { try? await viewModel.refreshNow() }
    func setServerName(_ name: String) { viewModel.setServerName(name: name) }
    func setRemoteUrl(_ url: String) { viewModel.setRemoteUrl(url: url) }
    func setHoldNewBooksForReview(_ enabled: Bool) { viewModel.setHoldNewBooksForReview(enabled: enabled) }

    func setPushNotificationsEnabled(_ enabled: Bool) { viewModel.setPushNotificationsEnabled(enabled: enabled) }

    func setMetadataRegion(_ region: String) { viewModel.setMetadataRegion(region: region) }

    func setRatingSourceEnabled(_ source: ExternalRatingSource, _ enabled: Bool) {
        viewModel.setRatingSourceEnabled(source: source, enabled: enabled)
    }

    func saveHardcoverApiToken(_ token: String) { viewModel.saveHardcoverApiToken(token: token) }
    func removeHardcoverApiToken() { viewModel.removeHardcoverApiToken() }
    func setHardcoverMetadataEnabled(_ enabled: Bool) { viewModel.setHardcoverMetadataEnabled(enabled: enabled) }
    func clearHardcoverTokenError() { viewModel.clearHardcoverTokenError() }

    func save() { viewModel.saveAll() }
    func clearError() { viewModel.clearError() }

    // MARK: - State mapping

    private func apply(_ state: AdminSettingsUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .ready(let readyType):
            let ready = readyType.value
            phase = .ready(AdminSettingsReadyModel.from(ready))
        case .error(let errorType):
            let error = errorType.value
            phase = .error(message: error.error.message)
        }
    }
}

// MARK: - Phase

/// Flattened server-settings state for a SwiftUI `switch`.
enum AdminSettingsPhase: Equatable {
    case loading
    case ready(AdminSettingsReadyModel)
    case error(message: String)
}

/// The flattened SERVER edit-buffer the screen binds to.
struct AdminSettingsReadyModel: Equatable {
    let serverName: String
    let remoteUrl: String
    let holdNewBooksForReview: Bool
    /// Whether the server can hold new books, and whether it can keep `metadataRegion`.
    let holdNewBooksAvailability: OptionAvailability
    let metadataRegionAvailability: OptionAvailability
    let pushNotificationsEnabled: Bool
    /// The library's Audible store token — where match searches start.
    let metadataRegion: String
    /// Every outside rating source, with its enabled flag and last-fetch health.
    let ratingSources: [RatingSourceRowModel]
    /// Admin → Hardcover (#1542); nil until it loads, and the section is left out meanwhile.
    let hardcover: HardcoverSourceModel?
    /// Whether `ratingSources` and `hardcover` have finished loading, a failure included.
    let areSourcesSettled: Bool
    let isDirty: Bool
    let isSaving: Bool
    /// Transient save/load failure message (nil when none), surfaced as an inline banner.
    let error: String?

    /// Pure mapping from the Swift Export-bridged KMP `Ready` state.
    static func from(_ ready: AdminSettingsUiStateReady) -> AdminSettingsReadyModel {
        AdminSettingsReadyModel(
            serverName: ready.serverName,
            remoteUrl: ready.remoteUrl,
            holdNewBooksForReview: ready.holdNewBooksForReview,
            holdNewBooksAvailability: OptionAvailability(ready.holdNewBooksAvailability),
            metadataRegionAvailability: OptionAvailability(ready.metadataRegionAvailability),
            pushNotificationsEnabled: ready.pushNotificationsEnabled,
            metadataRegion: ready.metadataRegion,
            ratingSources: ready.ratingSources.map { RatingSourceRowModel.from($0) },
            hardcover: ready.hardcoverSource.map { HardcoverSourceModel.from($0, save: ready.hardcoverTokenSave) },
            areSourcesSettled: ready.areSourcesSettled,
            isDirty: ready.isDirty,
            isSaving: ready.isSaving,
            error: ready.error?.message
        )
    }
}

/// One outside rating source in the admin Rating Sources list: its display name (via
/// `ExternalRatingSource.displayName`), a switch bound to `enabled`, and a health line, mirroring
/// Android's `RatingSourceRow`. The health line reads, first match wins: why the source cannot run
/// at all, then until when it has paused itself, then its last error, then when it last fetched,
/// then that it never has. Hardcover adds a second line naming whose account it fetches with.
/// An unavailable source's switch stays operable: switching it off is still meaningful.
struct RatingSourceRowModel: Equatable, Identifiable {
    let source: ExternalRatingSource
    let enabled: Bool
    let lastFetchedAtMs: Int64?
    let lastError: String?
    /// Set while the source has paused itself after repeated failures (epoch millis).
    let pausedUntilMs: Int64?
    /// Why the source cannot run at all, or nil when it can.
    let unavailable: RatingSourceUnavailable?
    /// The account a connection-backed source (Hardcover) fetches with.
    let connectionUsername: String?

    var id: ExternalRatingSource { source }

    static func from(_ status: RatingSourceStatus) -> RatingSourceRowModel {
        RatingSourceRowModel(
            source: status.source,
            enabled: status.enabled,
            lastFetchedAtMs: status.lastFetchedAt,
            lastError: status.lastError,
            pausedUntilMs: status.pausedUntil,
            unavailable: status.unavailable,
            connectionUsername: status.connectionUsername
        )
    }

    /// The row's whole subtitle: the health line, then Hardcover's connection line beneath it.
    func subtitle(now: Date = Date()) -> String {
        [healthLine(now: now), connectionLine].compactMap { $0 }.joined(separator: "\n")
    }

    /// "Using simonhull's Hardcover account" — Hardcover only, and only once someone has connected.
    var connectionLine: String? {
        guard source == .hardcover, let connectionUsername else { return nil }
        return String(localized: .adminRatingSourceUsingConnection(connectionUsername))
    }

    /// The health line, in the priority the type documents. A pause names a future date, so it
    /// reads as an absolute long date ("October 6, 2026"), not a relative phrase. `now`, `timeZone`
    /// and `locale` are injectable so tests get deterministic text.
    func healthLine(
        now: Date = Date(),
        timeZone: TimeZone = .current,
        locale: Locale = .current
    ) -> String {
        if let unavailable {
            return Self.unavailableLine(unavailable)
        }
        if let pausedUntilMs {
            var style = Date.FormatStyle(date: .long, time: .omitted, locale: locale)
            style.timeZone = timeZone
            let until = Date(timeIntervalSince1970: Double(pausedUntilMs) / 1000).formatted(style)
            if let lastError {
                return String(localized: .adminRatingSourcePaused(until, lastError))
            }
            return String(localized: .adminRatingSourcePausedPlain(until))
        }
        if let lastError {
            return String(localized: .adminRatingSourceError(lastError))
        }
        if let lastFetchedAtMs {
            let fetched = Date(timeIntervalSince1970: Double(lastFetchedAtMs) / 1000)
            let relative = RelativeDateTimeFormatter()
            relative.unitsStyle = .full
            let phrase = relative.localizedString(for: fetched, relativeTo: now)
            return String(localized: .adminRatingSourceLastFetched(phrase))
        }
        return String(localized: "admin.rating_source_never_fetched")
    }

    private static func unavailableLine(_ reason: RatingSourceUnavailable) -> String {
        switch reason {
        case .notConfigured: return String(localized: "admin.rating_source_not_configured")
        case .noConnection: return String(localized: "admin.rating_source_no_connection")
        case .unknown: return String(localized: "admin.rating_source_unavailable")
        }
    }
}
