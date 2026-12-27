import KotlinStdlib
import ListenupContract
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Renders "Narrated by AI" in the editor, on the book page and on the AI voice's own page to PNGs, to lay beside the
/// boards. Off unless LU_SNAPSHOT_DIR is set (xcodebuild passes TEST_RUNNER_LU_SNAPSHOT_DIR through), so it never runs
/// in CI. Test target only: no app launch, no audio.
@Suite("Narrated by AI review snapshots", .serialized,
       .enabled(if: ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"] != nil))
struct NarratedByAiSnapshotExportTests {
    private struct Look {
        var name = ""
        var text = DynamicTypeSize.large
        var appearance = UIUserInterfaceStyle.light

        static let all = [
            Look(), Look(name: "-dark", appearance: .dark), Look(name: "-ax5", text: .accessibility5)
        ]
    }

    private func export(
        _ name: String, look: Look, showing content: some View, then act: (HostedView) async -> Void = { _ in }
    ) async throws {
        let dir = URL(fileURLWithPath: try #require(ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"]))
        let hosted = await HostedView(
            content.tint(Color.listenUpOrange)
                .environment(\.askServerAgain) {}
                .environment(\.horizontalSizeClass, .compact)
                .environment(\.verticalSizeClass, .regular),
            dynamicTypeSize: look.text, appearance: look.appearance
        )
        defer { hosted.close() }
        // An alert and a sheet read the text size from the window, not from the page they open over.
        hosted.window.traitOverrides.preferredContentSizeCategory = UIContentSizeCategory(look.text)
        await hosted.settle()
        await act(hosted)
        try await Task.sleep(for: .milliseconds(1_200))
        let windows = (hosted.window.windowScene?.windows ?? []).filter {
            !$0.isHidden && ($0 === hosted.window || $0.windowLevel > hosted.window.windowLevel)
        }.sorted { $0.windowLevel < $1.windowLevel }
        for window in windows { window.overrideUserInterfaceStyle = look.appearance }
        try await Task.sleep(for: .milliseconds(300))
        let image = UIGraphicsImageRenderer(bounds: hosted.window.bounds).image { _ in
            for window in windows { window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        }
        try #require(image.pngData()).write(to: dir.appendingPathComponent("\(name)\(look.name).png"))
    }

    // MARK: - The editor

    private static let people = ["Tomas Verrin", "Petra Lindqvist"]

    private func choice(
        isOn: Bool, note: AiNarrationNote? = nil, availability: OptionAvailability = .available
    ) -> AiNarrationChoice {
        AiNarrationChoice(isOn: isOn, note: AiNarrationChoice.words(for: note), availability: availability)
    }

    private func role(_ id: String, _ title: String, _ names: [String], canRemove: Bool) -> BookEditRoleSection {
        BookEditRoleSection(
            id: id, title: title, contributors: names.map { EditableRelation.contributor(name: $0) }, query: "",
            results: [], searching: false, canRemove: canRemove
        )
    }

    /// The two roles every book has, in the sheet they sit in.
    private func editor(_ choice: AiNarrationChoice, narrators: [String]) -> some View {
        let observer = BookEditObserver(viewModel: Dependencies.shared.createBookEditViewModel())
        let view = BookEditView(bookId: "orbit")
        let canRemoveNarrators = !choice.isOn && !narrators.isEmpty
        return EditSheetScaffold(
            title: String(localized: "book.detail_edit_book"), hasChanges: true, canSave: true, isSaving: false,
            onCancel: {}, onSave: {}
        ) {
            view.roleSection(
                role("author", "Author", ["Ines Marlowe"], canRemove: true), aiNarration: choice, observer: observer
            )
            view.roleSection(
                role("narrator", "Narrator", narrators, canRemove: canRemoveNarrators), aiNarration: choice,
                observer: observer
            )
            view.seriesSection(observer)
        }
    }

    @Test func editorOffAndOn() async throws {
        for look in Look.all {
            try await export("01-editor-off", look: look, showing: editor(choice(isOn: false), narrators: Self.people))
            try await export("02-editor-on", look: look, showing: editor(
                choice(isOn: true, note: .takesNarratorsOff), narrators: Self.people
            ))
            try await export("03-editor-on-from-details", look: look, showing: editor(
                choice(isOn: true, note: .tickedFromDetails), narrators: []
            ))
        }
    }

    @Test func editorOnAnOlderServer() async throws {
        let old = choice(
            isOn: false, availability: .needsNewerServer(needed: nil, running: "0.9.21", isAdmin: true)
        )
        for look in Look.all {
            let page = editor(old, narrators: Self.people)
            try await export("04-editor-older-server", look: look, showing: page)
            try await export("05-older-server-explained", look: look, showing: page) { hosted in
                #expect(hosted.activate(labelled: String(localized: "book.narrated_by_ai")), "\(hosted.tree)")
            }
        }
    }

    // MARK: - The book page

    @Test func bookPage() async throws {
        let author = CastMember(id: "marlowe", name: "Ines Marlowe", roles: ["author"])
        for look in Look.all {
            let page = NavigationStack {
                ScrollView {
                    BookDetailHero(
                        header: nil, title: "The Long Orbit", subtitle: nil, seriesPaths: [], authors: [author],
                        author: "Ines Marlowe", narrators: [], narratorsText: "", narratedByAi: true,
                        duration: "9 hr 24 min", year: 2024, isAbridged: false, onOpenCast: {}
                    )
                    .padding(.horizontal)
                }
            }
            try await export("06-book-page", look: look, showing: page)
        }
    }

    // MARK: - The AI voice's own page

    @Test func markAllItsBooks() async throws {
        for look in Look.all {
            let observer = ContributorDetailObserver(viewModel: Dependencies.shared.createContributorDetailViewModel())
            observer.apply(virtualVoice)
            let screen = ContributorDetailView(contributorId: "voice")
            let page = NavigationStack {
                screen.content(observer: observer)
                    .background(Color.luSurface)
                    .navigationTitle("Virtual Voice")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .topBarTrailing) { screen.moreMenu(observer) } }
            }
            try await export("07-mark-books", look: look, showing: page)
            try await export("08-mark-books-confirm", look: look, showing: page) { hosted in
                let row = AiVoiceGroup.counted(
                    6, one: "contributor.ai_voice_mark_row_one", many: "contributor.ai_voice_mark_row"
                )
                #expect(hosted.activate(labelled: row), "\(hosted.tree)")
            }
        }
    }

    private var virtualVoice: ContributorDetailUiStateReady {
        ContributorDetailUiStateReady(
            contributor: Contributor(
                id: ContributorId(value: "voice"), name: "Virtual Voice", description: nil, imagePath: nil,
                website: nil, birthDate: nil, deathDate: nil, aliases: [], sortName: nil, asin: nil, imageFrame: nil
            ),
            roleSections: [RoleSection(
                role: "narrator", displayName: "Narrated by", bookCount: 6,
                previewBooks: [
                    libraryBook("orbit", title: "The Long Orbit"), libraryBook("salt", title: "The Salt Road")
                ]
            )],
            bookProgress: [:], bookCreditedAs: [:], series: [], bookCount: 6,
            totalDuration: ExportedKotlinPackages.kotlin.time.Duration.Companion.shared.ZERO, isDeleting: false,
            deleteError: nil, canEditMetadata: true, canCurateLibrary: true,
            photoFraming: FeatureAvailabilityAvailable.shared, aiVoice: AiVoiceOffer(books: 6, isMarking: false)
        )
    }
}
