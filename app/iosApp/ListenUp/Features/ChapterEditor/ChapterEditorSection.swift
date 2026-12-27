import Foundation
import ListenupContract
import Shared

/// The two levels a marker can open, as the views speak of them. The observer is the only place that
/// turns this into Kotlin's `ChapterMarkerTier`.
enum MarkerTier: Equatable {
    case part
    case book
}

/// A marker the list shows, flattened from the shared outline.
struct EditorMarker: Equatable {
    /// The chapter carrying the marker, which is also where it starts.
    let chapterId: String
    let tier: MarkerTier
    let title: String
    /// What became of the track below, when this is a part.
    var trackBelow: TrackBelowState?
}

/// What can be set for the track below a part. The observer is the only place that turns this into Kotlin's
/// `PartOpening`.
enum TrackBelowChoice: CaseIterable {
    case automatic
    case merged
    case separate

    var label: String {
        switch self {
        case .automatic: String(localized: "chapter_editor.track_below_automatic")
        case .merged: String(localized: "chapter_editor.track_below_merge_ios")
        case .separate: String(localized: "chapter_editor.track_below_keep_ios")
        }
    }
}

/// The track below a part as it stands: what is set, and whether it is shown as the part's heading.
struct TrackBelowState: Equatable {
    let choice: TrackBelowChoice
    let isMerged: Bool

    /// What became of the track and who decided it; nil where nothing did, because Automatic found no matching name.
    var outcome: String? {
        switch choice {
        case .automatic: isMerged ? String(localized: "chapter_editor.part_merged_automatic") : nil
        case .merged: String(localized: "chapter_editor.part_merged_by_hand")
        case .separate: String(localized: "chapter_editor.part_separate_by_hand")
        }
    }
}

/// One line of the shared outline as a native value, so sectioning needs no bridged object.
enum ChapterOutlineEntry: Equatable {
    case marker(EditorMarker)
    case chapter(EditableChapterRow)
}

/// A run of chapters under the markers that open it — a `Section` in the editor's list, because that
/// is the HIG's shape for a grouped list.
///
/// `markers` holds more than one only when a single chapter opens both tiers, Book before Part. It is
/// empty for chapters before the first marker, and for every chapter of a book with no markers: one
/// section, drawn exactly as the list was before markers existed.
struct ChapterEditorSection: Identifiable, Equatable {
    var markers: [EditorMarker] = []
    var rows: [EditableChapterRow] = []

    var id: String { markers.first?.chapterId ?? rows.first?.id ?? "" }

    /// Cuts the outline into sections. The grouping itself is the outline's: this only starts a new
    /// section at each marker, and keeps a book and part opened by the same chapter together.
    static func sections(from entries: [ChapterOutlineEntry]) -> [ChapterEditorSection] {
        var sections: [ChapterEditorSection] = []
        var current = ChapterEditorSection()
        for entry in entries {
            switch entry {
            case .marker(let marker):
                if !current.rows.isEmpty {
                    sections.append(current)
                    current = ChapterEditorSection()
                }
                current.markers.append(marker)
            case .chapter(let row):
                current.rows.append(row)
            }
        }
        if !current.rows.isEmpty || !current.markers.isEmpty { sections.append(current) }
        return sections
    }
}

/// The marker sheet's subject.
struct MarkerEdit: Identifiable, Equatable {
    /// The chapter carrying the marker, or about to.
    let chapterId: String
    let tier: MarkerTier
    /// What the field opens on: the marker's name, or a default for a new one.
    let name: String
    /// Nothing is written until Save, so there is nothing yet to move or remove.
    let isNew: Bool

    var id: String { "\(chapterId)-\(tier)" }

    /// The wire's ceiling for a marker's name, in the UTF-16 units Kotlin counts.
    static var maxNameLength: Int { Int(ChapterInput.Companion.shared.MAX_SECTION_TITLE) }

    /// Whether `name`, already trimmed, is one the ViewModel will take. It refuses anything else
    /// without a word, so a sheet that closed on one would drop the name silently.
    static func accepts(_ name: String) -> Bool {
        !name.isEmpty && name.utf16.count <= maxNameLength
    }
}

extension MarkerTier {
    /// The action that starts this tier, wherever a row offers it.
    var startLabel: String {
        switch self {
        case .part: String(localized: "chapter_editor.start_part_ios")
        case .book: String(localized: "chapter_editor.start_book_ios")
        }
    }

    /// `startLabel` as VoiceOver's Actions name it, where nothing can be grayed: it carries the reason itself.
    func startActionName(_ headings: OptionAvailability) -> String {
        [startLabel, headings.reason].compactMap(\.self).joined(separator: ", ")
    }

    var startSymbol: String {
        switch self {
        case .part: "bookmark"
        case .book: "books.vertical"
        }
    }
}

extension EditableChapterRow {
    /// The tiers this chapter can still start: every surface offering the action reads this, so
    /// VoiceOver cannot list one the menu has dropped.
    var startableTiers: [MarkerTier] { [.part, .book].filter { !opens($0) } }

    /// The tiers to offer as a swipe: none while the server can't keep them. A swipe action has no room for a reason,
    /// so it stays away; the row's menu shows it grayed instead.
    func swipeTiers(_ headings: OptionAvailability) -> [MarkerTier] {
        headings.isAvailable ? startableTiers.filter { $0 == .part } : []
    }

    /// The one step that merges this chapter into the heading of the part it opens, or takes it out again. Nil when it
    /// opens none, and while the server can't keep the choice. HIG, Context menus: "Hide unavailable menu items, don't
    /// dim them."
    func turnTrackBelowLabel(_ partOpenings: OptionAvailability) -> String? {
        guard partOpenings.isAvailable, let trackBelow else { return nil }
        return trackBelow.isMerged
            ? String(localized: "chapter_editor.keep_as_chapter_ios")
            : String(localized: "chapter_editor.merge_into_part_ios")
    }

    /// Whether this chapter already opens `tier`, which is what rules it out as a place to move to.
    func opens(_ tier: MarkerTier) -> Bool {
        switch tier {
        case .part: partTitle != nil
        case .book: bookTitle != nil
        }
    }
}
