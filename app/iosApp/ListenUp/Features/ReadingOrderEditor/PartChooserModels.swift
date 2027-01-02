import Foundation
import Shared

// Native, value-typed projections of the chapter chooser, snapshotted once in `PartChooserObserver.apply` (iosApp
// rule 8): a Swift Export-bridged object never reaches a `ForEach`.

/// One end of a part.
enum PartChooserEnd: Hashable {
    case first
    case last

    var kotlinEnd: PartEnd { self == .first ? PartEnd.First : PartEnd.Last }
}

/// What the chooser's button does with the chapters.
enum PartChooserTask: Hashable {
    /// Adds the part to the order.
    case add
    /// Hands it back to the list of books to add.
    case use
    /// Changes a part that is in the order.
    case change

    init(_ purpose: PartChooserPurpose) {
        self = switch purpose {
        case .Add: .add
        case .Use: .use
        case .Change: .change
        }
    }
}

/// The numbers a book shows a run of its chapters with, both ends the same for one chapter.
struct ChapterRange: Hashable {
    let first: Int
    let last: Int
    /// "73–89", or "62".
    let label: String
}

extension ChapterRange {
    init(_ chapters: ShownChapters) {
        self.init(first: Int(chapters.first), last: Int(chapters.last), label: chapters.label)
    }
}

/// One chapter to choose from, by its place in the book.
struct ChapterToChoose: Identifiable, Hashable {
    let id: Int
    /// The number it is shown with; nil for a chapter that has none.
    let number: Int?
    let title: String
    let durationMs: Int64
    /// One of the chosen chapters, the two ends included.
    let isInPart: Bool
}

extension ChapterToChoose {
    init(_ chapter: ChooserChapterUi) {
        self.init(
            id: Int(chapter.index),
            number: chapter.number.map { Int($0) },
            title: chapter.title,
            durationMs: chapter.durationMs,
            isInPart: chapter.isInPart
        )
    }
}

/// The chapters chosen so far: a first one, and a last one once there is one.
struct ChosenChapters: Hashable {
    let first: ChapterToChoose
    let last: ChapterToChoose?
    let count: Int
    let durationMs: Int64
}

/// A part of this book the order has already, and the chapters it shares with the one being chosen.
struct PartOverlap: Hashable {
    let partName: String
    /// Nil when they have no numbers to name them by.
    let chapters: ChapterRange?
}

/// One story of the book, to take whole as a part.
struct StoryToChoose: Identifiable, Hashable {
    /// Its place in the list.
    let id: Int
    let name: String
    let chapters: ChapterRange?
    let durationMs: Int64
    let isChosen: Bool
}

/// The page that takes whole stories of a collection as parts.
struct PartStories: Equatable {
    let task: PartChooserTask
    let stories: [StoryToChoose]
    let chosenCount: Int
    /// Whether the whole book leaves the order as its parts come in; nil when it isn't in the order.
    var bookLeaves: Bool?
    let canFinish: Bool
    let isSaving: Bool

    var areAllChosen: Bool { chosenCount == stories.count }
    var ticked: Set<Int> { Set(stories.filter(\.isChosen).map(\.id)) }
}

extension PartStories {
    init(_ state: PartChooserUiStateStories) {
        self.init(
            task: PartChooserTask(state.purpose),
            stories: state.stories.map { story in
                StoryToChoose(
                    id: Int(story.index), name: story.name, chapters: story.chapters.map { ChapterRange($0) },
                    durationMs: story.durationMs, isChosen: story.isChosen
                )
            },
            chosenCount: Int(state.chosenCount),
            bookLeaves: state.bookLeaves,
            canFinish: state.canFinish,
            isSaving: state.isSaving
        )
    }
}

/// The page that chooses a part by its first and last chapter.
struct PartChapters: Equatable {
    let task: PartChooserTask
    /// Whether the book has whole stories to take instead.
    let hasStories: Bool
    let query: String
    /// All of them, or those the search finds.
    let chapters: [ChapterToChoose]
    let chosen: ChosenChapters?
    /// The end the next tap on a chapter sets.
    let marker: PartChooserEnd
    let overlaps: [PartOverlap]
    /// A rescan took the chapters of the part being changed.
    let hasLostChapters: Bool
    let isNameTooLong: Bool
    let canFinish: Bool
    let isSaving: Bool

    /// The ends that are at `chapter`: both for a part that starts and ends with it.
    func ends(at chapter: ChapterToChoose) -> [PartChooserEnd] {
        var ends: [PartChooserEnd] = []
        if chosen?.first.id == chapter.id { ends.append(.first) }
        if chosen?.last?.id == chapter.id { ends.append(.last) }
        return ends
    }

    func chapter(at end: PartChooserEnd) -> ChapterToChoose? { end == .first ? chosen?.first : chosen?.last }
}

extension PartChapters {
    init(_ state: PartChooserUiStateChapters) {
        self.init(
            task: PartChooserTask(state.purpose),
            hasStories: state.hasStories,
            query: state.query,
            chapters: state.chapters.map { ChapterToChoose($0) },
            chosen: state.first.map { first in
                ChosenChapters(
                    first: ChapterToChoose(first),
                    last: state.last.map { ChapterToChoose($0) },
                    count: Int(state.chapterCount),
                    durationMs: state.durationMs
                )
            },
            marker: state.marker == PartEnd.First ? .first : .last,
            overlaps: state.overlaps.map { overlap in
                PartOverlap(partName: overlap.partName, chapters: overlap.chapters.map { ChapterRange($0) })
            },
            hasLostChapters: state.hasLostChapters,
            isNameTooLong: state.isNameTooLong,
            canFinish: state.canFinish,
            isSaving: state.isSaving
        )
    }
}

/// A chapter to bring into view. Counted, because the same one may be asked for twice running.
struct ChapterReveal: Equatable {
    let chapterId: Int
    /// Whether VoiceOver goes there too.
    let takesFocus: Bool
    let count: Int
}

/// A field's text, which the shared code keeps too and sometimes sets. What is typed shows at once; until the shared
/// code has it, an older text on its way back doesn't undo the typing.
struct EchoedText: Equatable {
    private(set) var text = ""
    private var awaited: String?

    /// The reader typed `new`. False when nothing changed, and there is nothing to pass on.
    mutating func type(_ new: String) -> Bool {
        guard new != text else { return false }
        text = new
        awaited = new
        return true
    }

    /// The shared code has `known`.
    mutating func hear(_ known: String) {
        if known == awaited { awaited = nil }
        if awaited == nil { text = known }
    }
}
