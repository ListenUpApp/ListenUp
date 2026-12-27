import Shared
import SwiftUI

/// The chapter editor — every boundary in a book, and everything that can be done to one.
///
/// **This is the list, not the timeline.** Android pairs the list with a minimap and a detail lane;
/// the spec calls those "optional spatial sugar" and requires the list alone to be sufficient. So
/// every operation is reachable from a row — nudge either way, take the playhead, pin against
/// drift, rename, remove — and the lane is not on this screen.
///
/// Two things it is careful about. The playhead is offered only when the book being edited is the
/// one actually loaded in the player: a position borrowed from a different book would write a
/// number from somewhere else entirely. And a dirty draft is never dropped silently — this screen
/// holds the only copy of the reader's work until they save, so while it is dirty the sheet's
/// swipe-down is held and Cancel asks first (`EditSheetDismissal`; HIG, Sheets: "if people have
/// unsaved changes … use an action sheet to let them confirm").
struct ChapterEditorView: View {
    let bookId: String

    @Environment(\.dismiss) private var dismiss
    @State private var query: String = ""
    @State private var pendingDiscard = false
    @State private var renaming: EditableChapterRow?
    @State private var deleting: EditableChapterRow?
    @State private var renameText: String = ""
    @State private var retiming: EditableChapterRow?
    @State private var timeText: String = ""
    @State private var editingMarker: MarkerEdit?
    /// Set to say why the server can't keep part and book titles.
    @State private var isExplainingHeadings = false
    /// Bumped on every snap-to-playhead, so the snap lands with a tap under the thumb (spec §7.8).
    @State private var snaps = 0

    var body: some View {
        WithObserver(id: bookId) { deps in
            (
                ChapterEditorObserver(viewModel: deps.createChapterEditorViewModel(bookId: bookId)),
                deps.playerObserver
            )
        } content: { observer, player in
            NavigationStack {
                content(observer, player: player)
                    .navigationTitle(String(localized: "chapter_editor.title"))
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { toolbar(observer) }
            }
            .interactiveDismissDisabled(dismissal(observer).blocksInteractiveDismiss)
            // ⛔ The ViewModel's scope outlives this view otherwise, and an in-flight save orphans.
            .onDisappear { observer.close() }
            .onChange(of: observer.didFinish) { _, finished in
                if finished { dismiss() }
            }
            .confirmationDialog(
                String(localized: "chapter_editor.discard_title"),
                isPresented: $pendingDiscard,
                titleVisibility: .visible
            ) {
                Button(String(localized: "common.discard"), role: .destructive) {
                    observer.resetToSource()
                    dismiss()
                }
                Button(String(localized: "common.cancel"), role: .cancel) {}
            } message: {
                Text(String(localized: "chapter_editor.discard_body"))
            }
            .alert(String(localized: "chapter_editor.rename_title"), isPresented: renameBinding) {
                TextField(String(localized: "chapter_editor.rename_label"), text: $renameText)
                Button(String(localized: "common.cancel"), role: .cancel) { renaming = nil }
                Button(String(localized: "common.save")) {
                    if let row = renaming { observer.retitle(row.id, to: renameText) }
                    renaming = nil
                }
                .disabled(renameText.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .alert(String(localized: "chapter_editor.edit_time_title"), isPresented: retimeBinding) {
                TextField(String(localized: "chapter_editor.edit_time_label"), text: $timeText)
                    .keyboardType(TextEntry.timecode.keyboardType)
                    .textInputAutocapitalization(TextEntry.timecode.capitalization.textInput)
                    .autocorrectionDisabled(!TextEntry.timecode.autocorrects)
                Button(String(localized: "common.cancel"), role: .cancel) { retiming = nil }
                Button(String(localized: "common.save")) {
                    if let row = retiming, let ms = typedStartMs { observer.retime(row.id, toMs: ms) }
                    retiming = nil
                }
                // ⛔ Refused rather than guessed at: a guessed boundary lands where nobody asked.
                .disabled(typedStartMs == nil)
            } message: {
                if typedStartMs == nil {
                    Text(String(localized: "chapter_editor.edit_time_invalid"))
                }
            }
            .confirmationDialog(
                String(localized: "chapter_editor.delete_title"),
                isPresented: deleteBinding,
                titleVisibility: .visible
            ) {
                Button(String(localized: "common.delete"), role: .destructive) {
                    if let row = deleting { observer.remove(row.id) }
                    deleting = nil
                }
                Button(String(localized: "common.cancel"), role: .cancel) { deleting = nil }
            } message: {
                Text(String(localized: "chapter_editor.delete_body"))
            }
            .serverSupportSheet(.partAndBookTitles, observer.headings, isPresented: $isExplainingHeadings)
            .sheet(item: $editingMarker) { edit in
                ChapterMarkerSheet(
                    edit: edit,
                    chapters: observer.chapters,
                    headings: observer.headings,
                    partOpenings: observer.partOpenings,
                    onSave: { name, startsAt, trackBelow in
                        if edit.isNew {
                            observer.startMarker(edit.chapterId, tier: edit.tier, title: name)
                        } else {
                            observer.saveMarker(
                                edit.chapterId, tier: edit.tier, title: name, toChapterId: startsAt,
                                trackBelow: trackBelow
                            )
                        }
                    },
                    onRemove: { observer.removeMarker(edit.chapterId, tier: edit.tier) }
                )
                .presentationDetents([.medium, .large])
            }
        }
    }

    // MARK: - Content

    @ViewBuilder
    private func content(_ observer: ChapterEditorObserver, player: PlayerObserver) -> some View {
        switch observer.phase {
        case .loading:
            LoadingStateView()

        case .failed(let message):
            ContentUnavailableView {
                Label(String(localized: "chapter_editor.title"), systemImage: "list.bullet.indent")
            } description: {
                Text(message)
            }

        case .editing:
            editing(observer, playheadMs: playheadMs(player))
        }
    }

    @ViewBuilder
    func editing(_ observer: ChapterEditorObserver, playheadMs: Int64?) -> some View {
        VStack(spacing: 0) {
            if !observer.chapters.isEmpty {
                ChapterTimelineView(
                    model: observer.timeline,
                    playheadMs: playheadMs,
                    bookDurationMs: observer.bookDurationMs,
                    chapterCount: observer.chapterCount
                )
                .padding(.horizontal, Spacing.m)
                .padding(.top, Spacing.xs)
            }
            chapterList(observer, playheadMs: playheadMs)
        }
    }

    @ViewBuilder
    private func chapterList(_ observer: ChapterEditorObserver, playheadMs: Int64?) -> some View {
        List {
            if observer.changedElsewhere { Section { changedElsewhereNotice } }
            if let problem = observer.problem { Section { problemNotice(problem) } }
            if let drift = observer.drift { Section { driftSection(observer, drift: drift, playheadMs: playheadMs) } }
            chapterSection(observer, playheadMs: playheadMs)
        }
        .listStyle(.insetGrouped)
        .haptic(.press, trigger: snaps)
        .searchable(text: $query, prompt: Text(String(localized: "chapter_editor.jump_to_title")))
        .safeAreaBar(edge: .bottom) { addAtPlayheadBar(observer, playheadMs: playheadMs) }
    }

    private var changedElsewhereNotice: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(String(localized: "chapter_editor.changed_elsewhere_title"))
                .font(.subheadline.weight(.semibold))
            Text(String(localized: "chapter_editor.changed_elsewhere_body"))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    /// ⛔ Inline and staying put, not a toast. A refused save means nothing left the device and a
    /// specific row needs fixing — a message that fades takes the row number with it.
    private func problemNotice(_ problem: String) -> some View {
        Label(problem, systemImage: "exclamationmark.triangle.fill")
            .font(.subheadline)
            .foregroundStyle(Color.listenUpOrange)
    }

    private func driftSection(
        _ observer: ChapterEditorObserver,
        drift: DriftModel,
        playheadMs: Int64?
    ) -> some View {
        DriftPanel(
            drift: drift,
            canPin: observer.selectedChapterId != nil && playheadMs != nil,
            needsSelection: observer.selectedChapterId == nil,
            onPin: {
                if let id = observer.selectedChapterId, let at = playheadMs {
                    observer.pinAnchor(id, atMs: at)
                }
            },
            onApply: { observer.applyDrift() },
            onCancel: { observer.cancelDrift() }
        )
    }

    @ViewBuilder
    private func chapterSection(_ observer: ChapterEditorObserver, playheadMs: Int64?) -> some View {
        let rows = filtered(observer.chapters)
        if observer.chapters.isEmpty {
            Section { emptyState(observer, playheadMs: playheadMs) }
        } else if rows.isEmpty {
            Section {
                Text(String(localized: .chapterEditorNoMatches(query)))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        } else if isSearching {
            // A search result is a flat set: a section says where a chapter sits in the book, and
            // the rows around it have been filtered away.
            Section {
                ForEach(rows) { row in chapterRow(observer, row: row, playheadMs: playheadMs) }
            } header: {
                bookSubtitle(observer)
            }
        } else {
            if let titles = observer.partSuggestionTitles { partSuggestion(observer, titles: titles) }
            ForEach(observer.sections) { section in
                Section {
                    ForEach(section.rows) { row in chapterRow(observer, row: row, playheadMs: playheadMs) }
                } header: {
                    sectionHeader(observer, section: section)
                }
            }
        }
    }

    private var isSearching: Bool { !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private func bookSubtitle(_ observer: ChapterEditorObserver) -> some View {
        Text(ChapterEditorSubtitle.text(bookTitle: observer.bookTitle, chapterCount: observer.chapterCount))
    }

    /// The book's subtitle above chapters no marker opens, which is every chapter of a flat book;
    /// otherwise the markers that open this section.
    @ViewBuilder
    private func sectionHeader(_ observer: ChapterEditorObserver, section: ChapterEditorSection) -> some View {
        if section.markers.isEmpty {
            bookSubtitle(observer)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                ForEach(section.markers, id: \.tier) { marker in
                    ChapterMarkerHeader(
                        marker: marker,
                        headings: observer.headings,
                        onEdit: {
                            editingMarker = MarkerEdit(
                                chapterId: marker.chapterId, tier: marker.tier, name: marker.title, isNew: false
                            )
                        },
                        onExplain: { isExplainingHeadings = true }
                    )
                }
            }
        }
    }

    /// The offer to mark chapters that look like parts: its own section, its answers as rows, the
    /// shape a grouped list gives any choice that belongs to the list itself.
    private func partSuggestion(_ observer: ChapterEditorObserver, titles: [String]) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 2) {
                Text(String(format: String(localized: "chapter_editor.suggestion_title"), titles.count))
                    .font(.headline)
                Text(String(
                    format: String(localized: "chapter_editor.suggestion_body"),
                    titles.formatted(.list(type: .and))
                ))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            }
            Button(String(localized: "chapter_editor.suggestion_accept_ios")) { observer.acceptPartSuggestion() }
            Button(String(localized: "chapter_editor.suggestion_dismiss_ios")) { observer.dismissPartSuggestion() }
        }
    }

    /// A new marker opens on its default name, editable, and is only written if the sheet saves.
    private func startMarker(_ observer: ChapterEditorObserver, row: EditableChapterRow, tier: MarkerTier) {
        let word = switch tier {
        case .part: String(localized: "chapter_editor.marker_part_word")
        case .book: String(localized: "chapter_editor.marker_book_word")
        }
        editingMarker = MarkerEdit(
            chapterId: row.id,
            tier: tier,
            name: observer.defaultMarkerTitle(row.id, tier: tier, tierWord: word),
            isNew: true
        )
    }

    private func chapterRow(
        _ observer: ChapterEditorObserver,
        row: EditableChapterRow,
        playheadMs: Int64?
    ) -> some View {
        ChapterEditRow(
            row: row,
            isSelected: row.id == observer.selectedChapterId,
            isPlaying: playheadMs.map { row.holds($0) } ?? false,
            playheadMs: playheadMs,
            onSelect: { observer.select(row.id) },
            onNudge: { observer.nudge(row.id, byMs: $0) },
            onSnapToPlayhead: { at in
                observer.snapToPlayhead(row.id, atMs: at)
                snaps += 1
            },
            onToggleLock: { observer.toggleLock(row.id) },
            onEditTime: {
                timeText = ChapterTimeFormat.shared.precise(ms: row.startMs)
                retiming = row
            },
            onInsertBelow: { observer.insertBelow(row.id, title: String(localized: "chapter_editor.new_chapter_title")) },
            onPlayFrom: { observer.playFrom(row.id) },
            onRename: {
                renameText = row.title
                renaming = row
            },
            onDelete: { deleting = row },
            onStartMarker: { startMarker(observer, row: row, tier: $0) },
            headings: observer.headings,
            onExplainHeadings: { isExplainingHeadings = true },
            partOpenings: observer.partOpenings,
            onTurnTrackBelow: { observer.turnTrackBelow(row.id) }
        )
    }

    @ViewBuilder
    private func emptyState(_ observer: ChapterEditorObserver, playheadMs: Int64?) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(String(localized: "chapter_editor.empty_title"))
                .font(.headline)
            Text(String(localized: "chapter_editor.empty_body"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            if let at = playheadMs {
                Button(String(localized: "chapter_editor.empty_add_first")) {
                    observer.addAt(at, title: String(localized: "chapter_editor.new_chapter_title"))
                }
                .buttonStyle(.borderedProminent)
                .onBrandFillLabel()
            }
        }
        .padding(.vertical, Spacing.xs)
    }

    /// ⛔ Absent, not disabled, when there is no playhead for THIS book — see the type's note.
    @ViewBuilder
    private func addAtPlayheadBar(_ observer: ChapterEditorObserver, playheadMs: Int64?) -> some View {
        if let at = playheadMs, !observer.chapters.isEmpty {
            Button {
                observer.addAt(at, title: String(localized: "chapter_editor.new_chapter_title"))
            } label: {
                Label(String(localized: "chapter_editor.add_at_playhead"), systemImage: "plus")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .onBrandFillLabel()
            .padding()
        }
    }

    // MARK: - Toolbar

    @ToolbarContentBuilder
    private func toolbar(_ observer: ChapterEditorObserver) -> some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) {
            Button(String(localized: "common.cancel")) {
                switch dismissal(observer).onCancel {
                case .dismiss: dismiss()
                case .confirmDiscard: pendingDiscard = true
                }
            }
        }
        ToolbarItem(placement: .topBarTrailing) {
            Button {
                observer.beginDrift()
            } label: {
                Label(String(localized: "chapter_editor.drift_title"), systemImage: "waveform.path.ecg")
            }
            .disabled(!observer.canFixDrift)
        }
        ToolbarItem(placement: .topBarTrailing) {
            Button {
                observer.undo()
            } label: {
                Label(String(localized: "chapter_editor.undo"), systemImage: "arrow.uturn.backward")
            }
            .disabled(!observer.canUndo)
        }
        ToolbarItem(placement: .confirmationAction) {
            // Invariant: while saving the action is REPLACED by a spinner, not merely disabled —
            // the same load-bearing guard against double-submit `EditSheetScaffold` documents.
            if observer.isSaving {
                ProgressView()
            } else {
                Button(String(localized: "chapter_editor.done")) { observer.save() }
                    .disabled(!observer.isDirty)
            }
        }
    }

    // MARK: - Helpers

    private func dismissal(_ observer: ChapterEditorObserver) -> EditSheetDismissal {
        EditSheetDismissal(hasChanges: observer.isDirty)
    }

    /// The playhead, but only when the book being edited is the one loaded in the player.
    private func playheadMs(_ player: PlayerObserver) -> Int64? {
        guard player.currentBookId == bookId else { return nil }
        return player.bookPositionMs
    }

    /// ⛔ Filters rows that were already numbered against the full set — never the other way round.
    private func filtered(_ rows: [EditableChapterRow]) -> [EditableChapterRow] {
        ChapterListFilter.matching(rows, query: query)
    }

    private var renameBinding: Binding<Bool> {
        Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })
    }

    private var retimeBinding: Binding<Bool> {
        Binding(get: { retiming != nil }, set: { if !$0 { retiming = nil } })
    }

    /// What the time field holds, read through the shared parser every client uses.
    private var typedStartMs: Int64? {
        ChapterTimeFormat.shared.parsePrecise(text: timeText)
    }

    private var deleteBinding: Binding<Bool> {
        Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })
    }
}
