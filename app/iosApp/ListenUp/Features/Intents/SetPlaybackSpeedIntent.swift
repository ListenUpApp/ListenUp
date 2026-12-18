import AppIntents
@preconcurrency import Shared

/// "Set Playback Speed" — plays the audiobook in ListenUp's player (after a restart, the most recent one in
/// progress) at a speed from 0.5× to 3.0×. The counterpart of
/// Android's `setPlaybackSpeed`, refusing what it refuses through the shared rule: a speed outside the range
/// (refused, never clamped, so Siri never reports a change that didn't happen), nothing loaded, or a book not
/// playing yet.
///
/// The parameter carries no `inclusiveRange`: the range is the shared rule's to enforce and word, the same
/// words Android's assistant is told.
struct SetPlaybackSpeedIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.speed_title"
    static let description = IntentDescription("intents.speed_description")

    @Parameter(title: "intents.speed_rate")
    var speed: Double

    @Dependency var assistant: any ListeningAssistant

    /// How the intent reads in the Shortcuts editor (https://developer.apple.com/documentation/appintents/parametersummary).
    static var parameterSummary: some ParameterSummary {
        Summary("Set playback speed to \(\.$speed)")
    }

    /// Answers with the book it changed, so the listener hears which one that was.
    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let bookTitle = try await assistant.changeSpeed(to: speed)
        let label = PlaybackPresets.shared.speedLabel(speed: Float(speed))
        return .result(dialog: IntentDialog(.intentsSpeedSet(bookTitle, label)))
    }
}
