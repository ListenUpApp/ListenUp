import AppIntents

/// "Go to Chapter" — moves the current audiobook to the start of a chapter, counted from 1 as a person says
/// it. The counterpart of Android's `goToChapter`, refusing what it refuses through the shared rule: a chapter
/// the book doesn't have, a chapterless book, nothing loaded, or a finished book (moving it would play it
/// again unasked).
struct GoToChapterIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.chapter_title"
    static let description = IntentDescription("intents.chapter_description")

    @Parameter(title: "intents.chapter_number")
    var chapterNumber: Int

    @Dependency var assistant: any ListeningAssistant

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let move = try await assistant.moveToChapter(chapterNumber)
        return .result(dialog: IntentDialog(.intentsChapterMoved(Int32(clamping: move.number), move.title)))
    }
}
