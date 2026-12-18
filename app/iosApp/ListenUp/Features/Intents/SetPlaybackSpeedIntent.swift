import AppIntents
@preconcurrency import Shared

/// "Set Playback Speed" — plays the current audiobook at a speed from 0.5× to 3.0×. The counterpart of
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

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        try await assistant.changeSpeed(to: speed)
        return .result(dialog: IntentDialog(.intentsSpeedSet(PlaybackPresets.shared.speedLabel(speed: Float(speed)))))
    }
}
