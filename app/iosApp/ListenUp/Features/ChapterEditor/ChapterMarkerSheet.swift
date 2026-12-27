import Shared
import SwiftUI

/// Naming a marker and placing it, in the standard edit sheet.
///
/// A new marker is only written on Save, so Cancel means what it says: the book is left as it was.
/// Moving is a push inside the sheet rather than a second sheet, and it too waits for Save.
///
/// Should the server turn out not to keep these titles while the sheet is open, Save and Remove say so and the sheet
/// stays, with the name that was typed.
struct ChapterMarkerSheet: View {
    let edit: MarkerEdit
    let chapters: [EditableChapterRow]
    let headings: OptionAvailability
    let partOpenings: OptionAvailability
    /// `trackBelow` is nil unless it was chosen here, so a choice arriving from another device meanwhile is kept.
    let onSave: (_ name: String, _ startsAtChapterId: String, _ trackBelow: TrackBelowChoice?) -> Void
    let onRemove: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var name: String
    @State private var startsAt: String
    @State private var chosen: TrackBelowChoice?
    @State private var isExplainingMerging = false

    init(
        edit: MarkerEdit,
        chapters: [EditableChapterRow],
        headings: OptionAvailability,
        partOpenings: OptionAvailability = .available,
        onSave: @escaping (_ name: String, _ startsAtChapterId: String, _ trackBelow: TrackBelowChoice?) -> Void,
        onRemove: @escaping () -> Void
    ) {
        self.edit = edit
        self.chapters = chapters
        self.headings = headings
        self.partOpenings = partOpenings
        self.onSave = onSave
        self.onRemove = onRemove
        _name = State(initialValue: edit.name)
        _startsAt = State(initialValue: edit.chapterId)
    }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// What is set for the chapter the part starts at.
    private var storedChoice: TrackBelowChoice {
        chapters.first { $0.id == startsAt }?.trackBelow?.choice ?? .automatic
    }

    private var hasChanges: Bool {
        edit.isNew || trimmedName != edit.name || startsAt != edit.chapterId || (chosen ?? storedChoice) != storedChoice
    }

    var body: some View {
        ExplainedOption(.partAndBookTitles, headings) { explain in
            editor { change in
                if let explain {
                    explain()
                } else {
                    change()
                    dismiss()
                }
            }
        }
    }

    /// `keep` makes a change and closes the sheet, or explains why it can't.
    private func editor(keep: @escaping (_ change: () -> Void) -> Void) -> some View {
        EditSheetScaffold(
            title: title,
            hasChanges: hasChanges && !edit.isNew,
            canSave: MarkerEdit.accepts(trimmedName) && hasChanges,
            isSaving: false,
            saveLabel: String(localized: "common.save"),
            onCancel: { dismiss() },
            onSave: { keep { onSave(trimmedName, startsAt, chosen) } },
            content: {
                Section {
                    AppTextField(
                        placeholder: String(localized: "chapter_editor.marker_name"),
                        text: $name,
                        entry: .words,
                        label: String(localized: "chapter_editor.marker_name"),
                        submitLabel: .done
                    )
                    // Capped as it is typed, as Android's field is. `canSave` still decides, because
                    // a character can be longer than one of the units the wire counts.
                    .onChange(of: name) { _, typed in
                        if typed.count > MarkerEdit.maxNameLength {
                            name = String(typed.prefix(MarkerEdit.maxNameLength))
                        }
                    }
                    startsAtRow
                }
                if edit.tier == .part && !edit.isNew { trackBelow }
                if !edit.isNew {
                    Section {
                        Button(String(localized: "chapter_editor.marker_remove_ios"), role: .destructive) {
                            keep(onRemove)
                        }
                    }
                }
            }
        )
        .serverSupportSheet(.mergingByHand, partOpenings, isPresented: $isExplainingMerging)
    }

    /// Whether the chapter that opens the part is shown as its heading. A pop-up button, because it is a flat list of
    /// options where one is always on. While the server can't keep a choice, the row is a picture of the one in force.
    private var trackBelow: some View {
        Section {
            if partOpenings.isAvailable {
                if dynamicTypeSize.isAccessibilitySize {
                    // The system's own row cuts a value of two lines off at these sizes.
                    Menu {
                        trackBelowChoices.pickerStyle(.inline)
                    } label: {
                        trackBelowRow(MenuValueLabel(value: (chosen ?? storedChoice).label, ink: .listenUpOrange))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(String(localized: "chapter_editor.track_below_ios"))
                    .accessibilityValue((chosen ?? storedChoice).label)
                } else {
                    trackBelowChoices.pickerStyle(.menu)
                }
            } else {
                Button { isExplainingMerging = true } label: {
                    trackBelowRow(MenuValueLabel(value: storedChoice.label)).opacity(UnavailableStyle.opacity)
                }
                .buttonStyle(.plain)
                .speaksReason(
                    String(localized: "chapter_editor.track_below_ios"), value: storedChoice.label,
                    availability: partOpenings
                )
            }
        } footer: {
            if let reason = partOpenings.reason {
                Button { isExplainingMerging = true } label: { Text(Self.learnMore(after: reason)) }
                    .buttonStyle(.plain)
                    // The row says it.
                    .accessibilityHidden(true)
            } else {
                Text(String(localized: "chapter_editor.track_below_note_ios"))
            }
        }
    }

    private var trackBelowChoices: some View {
        Picker(
            String(localized: "chapter_editor.track_below_ios"),
            selection: Binding(get: { chosen ?? storedChoice }, set: { chosen = $0 })
        ) {
            ForEach(TrackBelowChoice.allCases, id: \.self) { Text($0.label).tag($0) }
        }
    }

    /// The name with the value at the end of its line. At the accessibility sizes the value goes under the name, as
    /// `UnavailableRow` does.
    private func trackBelowRow(_ value: MenuValueLabel) -> some View {
        let name = Text(String(localized: "chapter_editor.track_below_ios")).foregroundStyle(Color.primary)
        return Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    name
                    value
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(spacing: Spacing.s) {
                    name
                    Spacer(minLength: 0)
                    value
                }
            }
        }
        .contentShape(Rectangle())
    }

    /// "Needs a newer ListenUp server. Learn more"
    private static func learnMore(after reason: String) -> AttributedString {
        var link = AttributedString(String(localized: "server_support.learn_more_ios"))
        link.foregroundColor = .listenUpOrange
        return AttributedString("\(reason). ") + link
    }

    private var title: String {
        switch (edit.tier, edit.isNew) {
        case (.part, true): String(localized: "chapter_editor.marker_new_part_ios")
        case (.book, true): String(localized: "chapter_editor.marker_new_book_ios")
        case (.part, false): String(localized: "chapter_editor.marker_edit_part_ios")
        case (.book, false): String(localized: "chapter_editor.marker_edit_book_ios")
        }
    }

    /// ⛔ A plain row for a new marker, not a disabled link: it starts where it was asked to, and a
    /// chevron would promise a choice this sheet does not offer until the marker exists.
    @ViewBuilder
    private var startsAtRow: some View {
        if edit.isNew {
            startsAtLabel
        } else {
            NavigationLink {
                ChapterMarkerStartPicker(chapters: chapters, tier: edit.tier) {
                    startsAt = $0
                    // It was chosen for another track.
                    chosen = nil
                }
            } label: {
                startsAtLabel
            }
        }
    }

    private var startsAtLabel: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(String(localized: "chapter_editor.marker_starts_at_ios"))
            if let chapter = chapters.first(where: { $0.id == startsAt }) {
                Text(Self.startsAtText(chapter))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    /// "Chapter 2, Dawn · 0:01:00", or "Part One, 0:11:50" for a chapter without a number.
    static func startsAtText(_ chapter: EditableChapterRow) -> String {
        let time = ChapterTimeFormat.shared.clock(ms: chapter.startMs)
        guard let number = chapter.number else {
            return String(
                format: String(localized: "chapter_editor.marker_starts_at_value_named"), chapter.title, time)
        }
        return String(format: String(localized: "chapter_editor.marker_starts_at_value"), number, chapter.title, time)
    }
}

/// The chapters a marker can move to. One already opening that tier is not among them.
private struct ChapterMarkerStartPicker: View {
    let chapters: [EditableChapterRow]
    let tier: MarkerTier
    let onPick: (String) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List(chapters.filter { !$0.opens(tier) }) { chapter in
            Button {
                onPick(chapter.id)
                dismiss()
            } label: {
                HStack(spacing: 12) {
                    ChapterNumberLabel(number: chapter.number)
                    Text(chapter.title)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    Text(ChapterTimeFormat.shared.clock(ms: chapter.startMs))
                        .font(.footnote.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            .foregroundStyle(.primary)
        }
        .navigationTitle(String(localized: "chapter_editor.marker_move_title_ios"))
        .navigationBarTitleDisplayMode(.inline)
    }
}
