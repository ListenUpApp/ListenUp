import AppIntents

/// "Listening Stats" — the listener's streaks, this week's listening and their top genres, as the stats
/// screen shows them. The counterpart of Android's `getListeningStats`.
struct ListeningStatsIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.stats_title"
    static let description = IntentDescription("intents.stats_description")

    @Dependency var assistant: any ListeningAssistant

    @MainActor
    func perform() async throws -> some ReturnsValue<ListeningStatsEntity> & ProvidesDialog {
        let week = try await assistant.listeningWeek()
        let dialog = IntentDialog(.intentsStatsSummary(Int32(clamping: week.currentStreakDays), week.listeningThisWeekText))
        return .result(value: week, dialog: dialog)
    }
}
