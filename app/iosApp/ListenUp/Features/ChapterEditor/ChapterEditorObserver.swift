import Foundation
import ListenupContract
import Shared
import SwiftUI

/// One boundary as the EDITOR consumes it — a native Swift value.
///
/// Distinct from the player's `ChapterRowModel`, which is the read surface: this one carries the
/// number the reader edits against, whether the boundary is pinned against drift, and a half-open
/// end rather than a duration. Folding the two together would put editor concerns on every
/// now-playing surface and a duration where this needs a boundary.
///
/// ⛔ Not the bridged `Chapter`. Every SwiftUI diff re-reads a bridged object's properties across
/// the Kotlin boundary, and this list is routinely three hundred rows long — the same re-bridging
/// that froze the library grid. The observer maps once, in `apply`, and the view never sees Kotlin.
///
/// `number` is the one the chapter is shown with everywhere, nil for one shown as its part's heading. It comes from the
/// **full** set, before any filtering: numbering the visible rows would relabel chapter 213 as chapter 1 the moment
/// someone searched.
struct EditableChapterRow: Identifiable, Equatable {
    let id: String
    let number: Int?
    let title: String
    let startMs: Int64
    let endMs: Int64
    let isLocked: Bool
    /// The Part this chapter opens, if any.
    var partTitle: String?
    /// The Book this chapter opens, if any.
    var bookTitle: String?
    /// What becomes of it as the track below the part it opens; nil when it opens none.
    var trackBelow: TrackBelowState?

    /// Whether `positionMs` falls inside this chapter — which boundary the listener is inside.
    func holds(_ positionMs: Int64) -> Bool { positionMs >= startMs && positionMs < endMs }
}

/// The guided drift flow, flattened.
struct DriftModel: Equatable {
    var firstAnchor: String?
    var secondAnchor: String?
    /// The summary when the pinned anchors produce a correction, else nil.
    var summary: String?
    /// Why the anchors cannot be used, else nil. Never set at the same time as `summary`.
    var refusal: String?
    var canApply: Bool
}

/// What the editor is showing, flattened from `ChapterEditorUiState`.
enum ChapterEditorPhase: Equatable {
    case loading
    case editing
    case failed(String)
}

/// Observes `ChapterEditorViewModel`, flattening `ChapterEditorUiState` into `@Observable`
/// properties and dispatching edits as method calls.
///
/// The ViewModel takes methods rather than one sealed event, so this observer's API is the
/// ViewModel's vocabulary unchanged — wrapping it in an iOS-only event type would be a second
/// vocabulary for the same operations.
///
/// `Saved` flips `didFinish` so the presenter can dismiss. `Invalid` is different in kind: nothing
/// left the device and a specific row needs fixing, so it lands in `problem` — inline, staying put
/// — rather than in the alert a failed save would use.
@Observable
final class ChapterEditorObserver {
    private(set) var phase: ChapterEditorPhase = .loading
    private(set) var bookTitle: String = ""
    private(set) var bookDurationMs: Int64 = 0
    private(set) var chapters: [EditableChapterRow] = []
    /// `chapters` cut at their markers, for the list. One unmarked section for a book with none.
    private(set) var sections: [ChapterEditorSection] = []
    /// What the offer to mark chapters would mark; nil when there is nothing to offer.
    private(set) var partSuggestionTitles: [String]?
    /// Whether the server can keep part and book titles. While it can't, no marker can be started or changed.
    private(set) var headings = OptionAvailability.available
    /// Whether the server can keep what is chosen for the track below a part. While it can't, that stays Automatic.
    private(set) var partOpenings = OptionAvailability.available
    private(set) var selectedChapterId: String?
    private(set) var isDirty: Bool = false
    private(set) var canUndo: Bool = false
    private(set) var isSaving: Bool = false
    private(set) var changedElsewhere: Bool = false
    private(set) var drift: DriftModel?
    private(set) var didFinish: Bool = false

    /// A set refused before anything was sent, named by the row responsible. Cleared on the next
    /// save attempt, never on a timer: it names a row the reader still has to go and fix.
    private(set) var problem: String?

    /// The timeline over the shared lane; a released drag lands back here as one `retime`.
    let timeline = ChapterTimelineModel()

    /// How many chapters the book is said to have: those with a number.
    var chapterCount: Int { chapters.count { $0.number != nil } }

    /// True when the book has chapters to interpolate between — the drift flow's precondition.
    var canFixDrift: Bool { chapters.count > 1 && drift == nil }

    private let viewModel: ChapterEditorViewModel
    private let bridge = FlowBridge()

    /// The state last applied, for the one question asked of it on demand: a new marker's default
    /// name. Not observed, because every value a view draws is flattened out of it in `apply`.
    @ObservationIgnored private var editing: ChapterEditorUiStateEditing?

    init(viewModel: ChapterEditorViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        timeline.onRetime = { [weak self] chapterId, startMs in self?.retime(chapterId, toMs: startMs) }
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.events) { [weak self] in self?.applyEvent($0) }
    }

    /// ⛔ Releases the bridge, which clears the ViewModel — not just a cancelled bridge. Without the
    /// clear the `viewModelScope` outlives the screen and an in-flight save orphans.
    func close() {
        bridge.release()
    }

    func select(_ chapterId: String?) { viewModel.select(chapterId: chapterId) }
    func nudge(_ chapterId: String, byMs deltaMs: Int64) { viewModel.nudge(chapterId: chapterId, deltaMs: deltaMs) }
    func snapToPlayhead(_ chapterId: String, atMs playheadMs: Int64) {
        viewModel.snapToPlayhead(chapterId: chapterId, playheadMs: playheadMs)
    }
    func retitle(_ chapterId: String, to title: String) { viewModel.retitle(chapterId: chapterId, title: title) }
    func remove(_ chapterId: String) { viewModel.remove(chapterId: chapterId) }
    func addAt(_ atMs: Int64, title: String) { viewModel.addAt(atMs: atMs, title: title) }
    func toggleLock(_ chapterId: String) { viewModel.toggleLock(chapterId: chapterId) }
    func retime(_ chapterId: String, toMs startMs: Int64) {
        viewModel.retime(chapterId: chapterId, newStartMs: startMs)
    }
    func insertBelow(_ chapterId: String, title: String) { viewModel.insertBelow(chapterId: chapterId, title: title) }
    func playFrom(_ chapterId: String) { viewModel.playFrom(chapterId: chapterId) }
    func startMarker(_ chapterId: String, tier: MarkerTier, title: String) {
        viewModel.startMarker(chapterId: chapterId, tier: tier.shared, title: title)
    }
    /// `trackBelow` is what was chosen for the track below a part, nil to leave it as it is.
    func saveMarker(
        _ chapterId: String, tier: MarkerTier, title: String, toChapterId: String, trackBelow: TrackBelowChoice?
    ) {
        viewModel.saveMarker(
            chapterId: chapterId, tier: tier.shared, title: title, toChapterId: toChapterId,
            trackBelow: trackBelow?.shared
        )
    }
    func turnTrackBelow(_ chapterId: String) { viewModel.turnTrackBelow(chapterId: chapterId) }
    func removeMarker(_ chapterId: String, tier: MarkerTier) {
        viewModel.removeMarker(chapterId: chapterId, tier: tier.shared)
    }
    func defaultMarkerTitle(_ chapterId: String, tier: MarkerTier, tierWord: String) -> String {
        editing?.defaultMarkerTitle(chapterId: chapterId, tier: tier.shared, tierWord: tierWord) ?? tierWord
    }
    func acceptPartSuggestion() { viewModel.acceptPartSuggestion() }
    func dismissPartSuggestion() { viewModel.dismissPartSuggestion() }
    func beginDrift() { viewModel.beginDrift() }
    func pinAnchor(_ chapterId: String, atMs trueStartMs: Int64) {
        viewModel.pinAnchor(chapterId: chapterId, trueStartMs: trueStartMs)
    }
    func applyDrift() { viewModel.applyDrift() }
    func cancelDrift() { viewModel.cancelDrift() }
    func undo() { viewModel.undo() }
    func resetToSource() { viewModel.resetToSource() }

    func save() {
        problem = nil
        viewModel.save()
    }

    func apply(_ state: ChapterEditorUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading

        case .error(let type):
            phase = .failed(type.value.message)

        case .editing(let type):
            let editing = type.value
            self.editing = editing
            phase = .editing
            bookTitle = editing.bookTitle
            bookDurationMs = editing.bookDurationMs
            selectedChapterId = editing.selectedChapterId
            isDirty = editing.isDirty
            canUndo = editing.canUndo
            isSaving = editing.isSaving
            changedElsewhere = editing.changedElsewhere
            chapters = rowModels(editing)
            sections = ChapterEditorSection.sections(
                from: ChapterOutlineEntry.entries(editing.outline, rows: chapters)
            )
            partSuggestionTitles = editing.partSuggestion?.titles
            headings = OptionAvailability(editing.headings)
            partOpenings = OptionAvailability(editing.partOpenings)
            drift = driftModel(editing)
            timeline.update(TimelineInput(
                chapters: editing.chapters,
                bookDurationMs: editing.bookDurationMs,
                selectedId: editing.selectedChapterId,
                lockedIds: editing.lockedChapterIds,
                ghostStarts: ghostStarts(editing),
                fileStarts: editing.fileBoundaries.map(\.startMs)
            ))
        }
    }

    private func rowModels(_ editing: ChapterEditorUiStateEditing) -> [EditableChapterRow] {
        let locked = editing.lockedChapterIds
        let numbers = ChapterNumbers.shared.of(chapters: editing.chapters)
        return editing.chapters.enumerated().map { index, chapter in
            EditableChapterRow(
                id: chapter.id,
                number: numbers.numberAt(index: Int32(index)).map { Int($0) },
                title: chapter.title,
                startMs: chapter.startTime,
                endMs: chapter.startTime + chapter.duration,
                isLocked: locked.contains(chapter.id),
                partTitle: chapter.partTitle,
                bookTitle: chapter.bookTitle,
                trackBelow: chapter.partTitle == nil
                    ? nil : editing.trackBelow(chapterId: chapter.id).map { TrackBelowState($0) }
            )
        }
    }

    /// ⛔ Takes the whole `Editing` state, not its `drift`. Swift Export nests `DriftState` inside
    /// `ChapterEditorUiState` and the only alias for it is `internal`, so the type cannot be named
    /// from app code at all — reading it off `editing` lets inference supply what cannot be written.
    private func driftModel(_ editing: ChapterEditorUiStateEditing) -> DriftModel? {
        guard let drift = editing.drift else { return nil }
        var model = DriftModel(
            firstAnchor: nil,
            secondAnchor: nil,
            summary: nil,
            refusal: nil,
            canApply: false
        )
        if let proposal = drift.proposal {
            model.firstAnchor = anchorLabel(proposal.first)
            model.secondAnchor = proposal.second.map(anchorLabel)
        }
        guard let preview = drift.preview else { return model }
        switch preview.sealedType() {
        case .ready(let type):
            let ready = type.value
            // A single anchor is the degenerate case — a constant shift — and quoting a spread of
            // zero would read as "this changes nothing" for a correction that moves every boundary.
            model.summary = ready.spreadMs == 0
                ? String(
                    format: String(localized: "chapter_editor.drift_summary_single"),
                    ready.affectedCount,
                    ChapterTimeFormat.shared.offset(ms: ready.firstOffsetMs)
                )
                : String(
                    format: String(localized: "chapter_editor.drift_summary"),
                    ready.affectedCount,
                    ChapterTimeFormat.shared.offset(ms: ready.spreadMs)
                )
            model.canApply = true

        case .refused(let type):
            model.refusal = switch type.value.reason {
            case .UnusableAnchors: String(localized: "chapter_editor.drift_refused_anchors")
            case .InvertedAnchors: String(localized: "chapter_editor.drift_refused_inverted")
            }
        }
        return model
    }

    /// The drift preview's corrected starts, drawn as ghosts on the lane; none without a ready preview.
    /// Read off `editing` for the same reason as `driftModel`: the nested types cannot be named.
    private func ghostStarts(_ editing: ChapterEditorUiStateEditing) -> [Int64] {
        guard let preview = editing.drift?.preview else { return [] }
        switch preview.sealedType() {
        case .ready(let type): return type.value.corrected.map(\.startTime)
        case .refused: return []
        }
    }

    /// Names an anchor by the number the reader can see, or its title when it has none, and the time they pinned it at.
    private func anchorLabel(_ anchor: ChapterAnchor) -> String {
        let row = chapters.first { $0.id == anchor.chapterId }
        let time = ChapterTimeFormat.shared.precise(ms: anchor.trueStartMs)
        if let row, row.number == nil {
            return String(format: String(localized: "chapter_editor.drift_anchor_at_named"), row.title, time)
        }
        return String(format: String(localized: "chapter_editor.drift_anchor_at"), row?.number ?? 0, time)
    }

    private func applyEvent(_ event: ChapterEditorEvent) {
        switch event.sealedType() {
        case .saved:
            didFinish = true

        // SaveFailed already reaches the reader through the shared error surface; repeating it
        // here would show the same failure twice.
        case .saveFailed:
            break

        case .invalid(let type):
            problem = ChapterProblemText.message(for: type.value.problems, chapters: chapters)
        }
    }
}

private extension MarkerTier {
    /// The one place the views' tier becomes Kotlin's.
    var shared: ChapterMarkerTier {
        switch self {
        case .part: .Part
        case .book: .Book
        }
    }
}

private extension TrackBelowChoice {
    init(_ opening: PartOpening) {
        switch opening {
        case .automatic: self = .automatic
        case .merged: self = .merged
        case .separate: self = .separate
        }
    }

    var shared: PartOpening {
        switch self {
        case .automatic: .automatic
        case .merged: .merged
        case .separate: .separate
        }
    }
}

private extension TrackBelowState {
    init(_ track: TrackBelow) {
        self.init(choice: TrackBelowChoice(track.choice), isMerged: track.isMerged)
    }
}

extension ChapterOutlineEntry {
    /// The shared outline as native values, every chapter a row: the editor also lists the one a part's heading stands
    /// for, since each track can be edited. Each chapter row's `index` is its place in the chapters `rows` was built
    /// from, so it indexes `rows` directly. Its `number` would not: it starts again at each book of an omnibus.
    static func entries(_ outline: [ChapterOutlineRow], rows: [EditableChapterRow]) -> [ChapterOutlineEntry] {
        outline.flatMap { row -> [ChapterOutlineEntry] in
            switch row.sealedType() {
            case .bookHeader(let type):
                return [.marker(EditorMarker(chapterId: type.value.chapterId, tier: .book, title: type.value.title))]
            case .partHeader(let type):
                let opener = rows.first { $0.id == type.value.chapterId }
                let marker = EditorMarker(
                    chapterId: type.value.chapterId, tier: .part, title: type.value.title,
                    trackBelow: opener?.trackBelow
                )
                guard let merged = type.value.mergedTrack else { return [.marker(marker)] }
                return [.marker(marker), .chapter(rows[Int(merged.index)])]
            case .chapterRow(let type):
                return [.chapter(rows[Int(type.value.index)])]
            }
        }
    }
}
