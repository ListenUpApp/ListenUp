import Foundation
import Shared

/// Observes `HomeStatsViewModel` — flattens the sealed `HomeStatsUiState` into a
/// SwiftUI-native `StatsPhase` for the Home stats section. Thin over `FlowBridge`;
/// the `Data` mapping lives in a pure, testable initializer.
@Observable
final class HomeStatsObserver {
    // MARK: - State

    private(set) var statsPhase: StatsPhase = .loading

    // MARK: - Dependencies

    // view-model-owner: nobody — Dependencies.homeStatsViewModel is shared for the process.
    private let viewModel: HomeStatsViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: HomeStatsViewModel = Dependencies.shared.homeStatsViewModel) {
        self.viewModel = viewModel
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    /// Re-runs a failed stats observation; healthy stats are left alone by the shared VM.
    func refresh() {
        viewModel.refresh()
    }

    // MARK: - State mapping

    private func apply(_ state: HomeStatsUiState) {
        switch state.sealedType() {
        case .loading:
            statsPhase = .loading
        case .empty:
            statsPhase = .empty
        case .data(let dataType):
            let data = dataType.value
            statsPhase = .data(HomeStatsData(from: data))
        case .error:
            statsPhase = .error
        }
    }
}

// MARK: - Phase

/// Flattened stats state for a SwiftUI `switch` — the section has four surfaces.
enum StatsPhase: Equatable {
    case loading
    case empty
    case data(HomeStatsData)
    case error
}

// MARK: - Data content

/// Everything the Home stats section renders when `HomeStatsUiState.Data` is active.
struct HomeStatsData: Equatable {
    let listenTimeLabel: String
    let days: [DayBar]
    let maxDaySeconds: Int
    let genres: [GenreBar]
    let hasGenreData: Bool
    /// The header chip's days, or nil when there is no live streak.
    let streakChipDays: Int?
    /// The footer's best streak, or nil when there has never been one.
    let bestStreakDays: Int?

    init(from data: HomeStatsUiStateData) {
        self.listenTimeLabel = data.formattedListenTime
        self.days = data.dailyBuckets.map {
            DayBar(
                dayOffset: Int($0.dayOffsetFromToday),
                isoDayOfWeek: Int($0.isoDayOfWeek),
                seconds: Int($0.totalSeconds),
                date: $0.date)
        }
        self.maxDaySeconds = Int(data.maxDailySeconds)
        let genreTotal = data.topGenres.reduce(0) { $0 + Int($1.totalSeconds) }
        self.genres = data.topGenres.map {
            GenreBar(name: $0.genreName, seconds: Int($0.totalSeconds), total: genreTotal)
        }
        self.hasGenreData = data.hasGenreData
        self.streakChipDays = data.streak.chipDays.map { Int($0) }
        self.bestStreakDays = data.streak.bestDays.map { Int($0) }
    }
}

/// One bar in the 7-day listening chart. `dayOffset` 0 = today, up to 6 = six days ago; `isoDayOfWeek` is that day's
/// weekday in the zone listening days are counted in (1 = Monday … 7 = Sunday), so its label never reads this
/// device's clock.
struct DayBar: Identifiable, Equatable {
    var id: Int { dayOffset }
    let dayOffset: Int
    let isoDayOfWeek: Int
    let seconds: Int
    /// The day itself, ISO-8601, for the history to open at; nil opens it at the top.
    var date: String?
}

/// One genre's share in the top-genres breakdown.
struct GenreBar: Identifiable, Equatable {
    var id: String { name }
    let name: String
    let seconds: Int
    /// Its whole-number share of the genres shown, as the shared `genreShareBars` computes it.
    let percent: Int

    init(name: String, seconds: Int, percent: Int) {
        self.name = name
        self.seconds = seconds
        self.percent = percent
    }

    init(name: String, seconds: Int, total: Int) {
        self.init(name: name, seconds: seconds, percent: total > 0 ? Int(Double(seconds) / Double(total) * 100) : 0)
    }
}
