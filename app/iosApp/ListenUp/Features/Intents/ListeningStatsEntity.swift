import AppIntents
import Foundation

/// The listener's own week, as "Listening Stats" answers it: their streaks, how long they listened over the
/// last seven days, and the genres they listened to most. Transient — an answer, not something Shortcuts
/// persists or looks up again (https://developer.apple.com/documentation/appintents/transientappentity).
struct ListeningStatsEntity: TransientAppEntity, Equatable {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "intents.stats_title"

    @Property(title: "intents.stats_current_streak")
    var currentStreakDays: Int

    @Property(title: "intents.stats_longest_streak")
    var longestStreakDays: Int

    @Property(title: "intents.stats_this_week")
    var listeningThisWeek: Measurement<UnitDuration>

    @Property(title: "intents.stats_top_genres")
    var topGenres: [String]

    init() {
        currentStreakDays = 0
        longestStreakDays = 0
        listeningThisWeek = Measurement(value: 0, unit: .seconds)
        topGenres = []
    }

    init(currentStreakDays: Int, longestStreakDays: Int, secondsThisWeek: Int, topGenres: [String]) {
        self.init()
        self.currentStreakDays = currentStreakDays
        self.longestStreakDays = longestStreakDays
        self.listeningThisWeek = Measurement(value: Double(secondsThisWeek), unit: .seconds)
        self.topGenres = topGenres
    }

    /// This week's listening as a person says it: "3 hours, 20 minutes".
    var listeningThisWeekText: String {
        Duration.seconds(Int64(listeningThisWeek.converted(to: .seconds).value))
            .formatted(.units(allowed: [.hours, .minutes], width: .wide))
    }

    /// The week as Siri says it: the streak, when there is one, and this week's listening.
    var summary: LocalizedStringResource {
        currentStreakDays > 0
            ? .intentsStatsSummary(Int32(clamping: currentStreakDays), listeningThisWeekText)
            : .intentsStatsSummaryNoStreak(listeningThisWeekText)
    }

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(stringLiteral: String(localized: summary))
    }

    static func == (lhs: ListeningStatsEntity, rhs: ListeningStatsEntity) -> Bool {
        lhs.currentStreakDays == rhs.currentStreakDays
            && lhs.longestStreakDays == rhs.longestStreakDays
            && lhs.listeningThisWeek == rhs.listeningThisWeek
            && lhs.topGenres == rhs.topGenres
    }
}
