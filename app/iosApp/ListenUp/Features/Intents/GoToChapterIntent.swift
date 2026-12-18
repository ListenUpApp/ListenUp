import AppIntents

/// "Go to Chapter" — moves the audiobook in ListenUp's player (after a restart, the most recent one in progress,
/// which the listener may not have opened on this device) to the start of a chapter, counted from 1 as a person says
/// it. The counterpart of Android's `goToChapter`, refusing what it refuses through the shared rule: a chapter
/// the book doesn't have, a chapterless book, nothing loaded, or a finished book (moving it would play it
/// again unasked).
struct GoToChapterIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.chapter_title"
    static let description = IntentDescription("intents.chapter_description")

    @Parameter(title: "intents.chapter_number")
    var chapterNumber: Int

    @Dependency var assistant: any ListeningAssistant

    /// How the intent reads in the Shortcuts editor (https://developer.apple.com/documentation/appintents/parametersummary).
    static var parameterSummary: some ParameterSummary {
        Summary("Go to chapter \(\.$chapterNumber)")
    }

    /// Answers with the book it moved, so the listener hears which one that was.
    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let move = try await assistant.moveToChapter(chapterNumber)
        let dialog: LocalizedStringResource = .intentsChapterMoved(
            Int32(clamping: move.number), move.bookTitle, move.title
        )
        return .result(dialog: IntentDialog(dialog))
    }
}
