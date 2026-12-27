import Shared
import SwiftUI

/// One boundary, and everything that can be done to it without leaving the list.
///
/// The list alone has to be sufficient — the spec calls the timeline "optional spatial sugar" — so
/// every operation the editor offers is reachable here: nudge, type the start, snap, lock, insert
/// below, play from here, rename, delete.
///
/// The start time is rendered to the tenth of a second. A boundary is aimed at by ear, and a whole
/// second is wider than the gap the ear is judging.
struct ChapterEditRow: View {
    let row: EditableChapterRow
    let isSelected: Bool
    let isPlaying: Bool
    let playheadMs: Int64?
    let onSelect: () -> Void
    let onNudge: (Int64) -> Void
    let onSnapToPlayhead: (Int64) -> Void
    let onToggleLock: () -> Void
    let onEditTime: () -> Void
    let onInsertBelow: () -> Void
    let onPlayFrom: () -> Void
    let onRename: () -> Void
    let onDelete: () -> Void
    /// Asks for a new marker. Offered only for `row.startableTiers`: once a chapter opens a tier, its
    /// section header edits the one it has.
    let onStartMarker: (MarkerTier) -> Void
    /// Whether the server can keep markers, and what says why when it can't.
    let headings: OptionAvailability
    let onExplainHeadings: () -> Void
    /// Whether the server can keep what is chosen for the track below a part.
    let partOpenings: OptionAvailability
    /// Merges this chapter into the heading of the part it opens, or takes it out again.
    let onTurnTrackBelow: () -> Void

    /// Coarse ± step, the same one every other client's rows use.
    private static let nudgeMs: Int64 = 1_000

    var body: some View {
        HStack(spacing: 12) {
            ChapterNumberLabel(number: row.number)

            VStack(alignment: .leading, spacing: 2) {
                Text(row.title)
                    .font(.subheadline.weight(isSelected ? .semibold : .regular))
                    .lineLimit(1)
                HStack(spacing: 8) {
                    // The time is its own control: tap it to type the start to the millisecond (§7.4).
                    Button(action: onEditTime) {
                        Text(ChapterTimeFormat.shared.precise(ms: row.startMs))
                            .font(.caption.monospacedDigit())
                    }
                    .buttonStyle(.borderless)
                    .foregroundStyle(.secondary)
                    .accessibilityLabel(String(localized: "chapter_editor.edit_time"))
                    // "NOW", not a progress bar: this says which boundary the listener is inside,
                    // which is the row worth aiming at, and nothing about how far through it.
                    if isPlaying {
                        Text(String(localized: "chapter_editor.now_playing"))
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(Color.listenUpOrange)
                    }
                    if row.isLocked {
                        Image(systemName: "lock.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(String(localized: "chapter_editor.lock"))
                    }
                }
            }

            Spacer(minLength: 0)

            // The two nudges live in the row because they are the gesture the reader repeats;
            // everything rarer is one swipe or one long-press away, which is the iOS shape for a
            // list this long.
            HStack(spacing: 4) {
                nudge(by: -Self.nudgeMs, label: String(localized: "chapter_editor.nudge_back"), symbol: "minus")
                nudge(by: Self.nudgeMs, label: String(localized: "chapter_editor.nudge_forward"), symbol: "plus")
            }
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onSelect)
        .listRowBackground(isSelected ? Color.listenUpOrange.opacity(0.12) : nil)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        // The row's children combine into one element, so its controls are named as actions too.
        .accessibilityAction(named: Text(String(localized: "chapter_editor.edit_time")), onEditTime)
        .accessibilityAction(named: Text(String(localized: "chapter_editor.insert_below")), onInsertBelow)
        .accessibilityActions {
            ForEach(row.startableTiers, id: \.self) { tier in
                Button(tier.startActionName(headings)) {
                    if headings.isAvailable { onStartMarker(tier) } else { onExplainHeadings() }
                }
            }
            if let label = row.turnTrackBelowLabel(partOpenings) { Button(label, action: onTurnTrackBelow) }
        }
        .contextMenu { rowMenu }
        // swipe-actions-host: ChapterEditorView.swift (its `chapterList` is the `List`).
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive, action: onDelete) {
                Label(String(localized: "common.delete"), systemImage: "trash")
            }
            Button(action: onRename) {
                Label(String(localized: "chapter_editor.rename_title"), systemImage: "pencil")
            }
            .tint(.indigo)
            Button(action: onInsertBelow) {
                Label(String(localized: "chapter_editor.insert_below"), systemImage: "scissors")
            }
            .tint(.teal)
            ForEach(row.swipeTiers(headings), id: \.self) { tier in
                Button { onStartMarker(tier) } label: {
                    Label(tier.startLabel, systemImage: tier.startSymbol)
                }
                .tint(.orange)
            }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: false) {
            Button(action: onToggleLock) {
                Label(
                    row.isLocked
                        ? String(localized: "chapter_editor.unlock")
                        : String(localized: "chapter_editor.lock"),
                    systemImage: row.isLocked ? "lock.open" : "lock"
                )
            }
            .tint(.gray)
            // ⛔ Absent, not disabled, when there is no playhead for THIS book. A position borrowed
            // from a different book would write a number from somewhere else entirely.
            if let at = playheadMs {
                Button { onSnapToPlayhead(at) } label: {
                    Label(String(localized: "chapter_editor.snap_to_playhead"), systemImage: "scope")
                }
                .tint(Color.listenUpOrange)
                // Same rule: playing from here while another book is loaded would replace it unasked.
                Button(action: onPlayFrom) {
                    Label(String(localized: "chapter_editor.play_from_here"), systemImage: "play.fill")
                }
                .tint(.green)
            }
        }
    }

    /// The long-press menu: the row's rarer actions, in one place a reader can browse.
    @ViewBuilder
    private var rowMenu: some View {
        Button(action: onRename) {
            Label(String(localized: "chapter_editor.rename_ios"), systemImage: "pencil")
        }
        if let label = row.turnTrackBelowLabel(partOpenings) {
            Button(action: onTurnTrackBelow) { Label(label, systemImage: "arrow.triangle.merge") }
        }
        ForEach(row.startableTiers, id: \.self) { tier in
            Button { onStartMarker(tier) } label: {
                Label(tier.startLabel, systemImage: tier.startSymbol)
            }
            .disabled(!headings.isAvailable)
        }
        if !row.startableTiers.isEmpty {
            UnavailableReasonMenuItem(availability: headings, explain: onExplainHeadings)
        }
        Button(action: onInsertBelow) {
            Label(String(localized: "chapter_editor.insert_below_ios"), systemImage: "scissors")
        }
        Button(role: .destructive, action: onDelete) {
            Label(String(localized: "chapter_editor.delete_chapter_ios"), systemImage: "trash")
        }
    }

    private func nudge(by deltaMs: Int64, label: String, symbol: String) -> some View {
        Button { onNudge(deltaMs) } label: {
            Image(systemName: symbol)
                .font(.caption.weight(.semibold))
                .frame(width: 30, height: 30)
                .minimumTapTarget(visualSize: 30)
        }
        .buttonStyle(.bordered)
        .buttonBorderShape(.circle)
        // ⛔ A row this dense needs its controls out of the row's own tap target, or selecting a
        // boundary and nudging it become the same gesture.
        .buttonRepeatBehavior(.enabled)
        .accessibilityLabel(label)
    }
}

/// A chapter's number, or the merge mark of one shown as its part's heading, which has none.
struct ChapterNumberLabel: View {
    let number: Int?

    var body: some View {
        Group {
            if let number {
                Text(verbatim: String(number))
            } else {
                Image(systemName: "arrow.triangle.merge")
                    .accessibilityLabel(String(localized: "chapter_editor.merged_mark"))
            }
        }
        .font(.caption.weight(.semibold).monospacedDigit())
        .foregroundStyle(.secondary)
        .frame(minWidth: 32, alignment: .trailing)
    }
}
