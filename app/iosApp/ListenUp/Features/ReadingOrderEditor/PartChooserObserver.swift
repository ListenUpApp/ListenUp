import Foundation
import Shared

/// The chapter chooser over the reading-order editor: where the reader says which chapters of a book are a part of it.
/// A book that looks like a collection opens on its stories, to take whole ones; the chapters are one tap on.
///
/// It belongs to `ReadingOrderEditorObserver`, whose ViewModel keeps its state and does what it asks.
@Observable
final class PartChooserObserver {
    /// The page is on screen.
    private(set) var isOpen = false
    /// The stories to choose from; nil until they show. Both pages keep their content until they have slid away.
    private(set) var stories: PartStories?
    /// The chapters to choose from; nil until they show.
    private(set) var chapters: PartChapters?
    /// The chapters show, over the stories where there are any.
    private(set) var showsChapters = false
    private(set) var name = EchoedText()
    private(set) var query = EchoedText()
    /// The number of the book's last numbered chapter, whatever the search leaves in the list.
    private(set) var chapterTotal = 0
    /// The chapter to bring into view: an end that was tapped, or one chosen from a search, which closes with that.
    private(set) var reveal: ChapterReveal?

    /// Whether leaving loses something: other chapters or another name than it opened with, or other stories ticked.
    var hasChanges: Bool {
        guard isOpen else { return false }
        if let openedTicked, let stories, stories.ticked != openedTicked { return true }
        guard let openedChapters, let chapters else { return false }
        return ChosenEnds(chapters.chosen) != openedChapters.ends || name.text != openedChapters.name
    }

    /// What was chosen as each page first showed.
    private var openedTicked: Set<Int>?
    private var openedChapters: (ends: ChosenEnds, name: String)?

    private struct ChosenEnds: Equatable {
        let first: Int?
        let last: Int?

        init(_ chosen: ChosenChapters?) {
            first = chosen?.first.id
            last = chosen?.last?.id
        }
    }

    /// Closed here, and the shared code hasn't said so yet: a state sent before that must not open the page again.
    private var awaitsClosed = false
    /// Back from the chapters to the stories, and the shared code hasn't said so yet.
    private var awaitsStories = false
    /// The chapter to bring into view once the search has closed and the whole list is back.
    private var revealAfterSearch: Int?
    /// What was chosen before the last tap on a chapter, until the shared code has answered it.
    private var beforePick: Pick?

    private struct Pick {
        let chosen: ChosenChapters?
    }

    private let editing: any ReadingOrderEditing
    private let announce: @MainActor (String) -> Void

    init(editing: any ReadingOrderEditing, announce: @escaping @MainActor (String) -> Void) {
        self.editing = editing
        self.announce = announce
    }

    // MARK: - Opening and closing

    /// For a row of the order: a part of its book, or the name and chapters of the part it is.
    func openForRow(_ entryId: String) {
        awaitsClosed = false
        send(PartChooserEventOpenForRow(entryId: entryId))
    }

    /// For a book in the list of books to add, which gets the part back.
    func openForBook(_ bookId: String) {
        awaitsClosed = false
        send(PartChooserEventOpenForBook(bookId: bookId))
    }

    /// The reader went back without a part.
    func close() {
        guard isOpen else { return }
        isOpen = false
        awaitsClosed = true
        send(PartChooserEventClose.shared)
    }

    // MARK: - The stories

    /// Chooses a story, or takes it back.
    func toggle(_ story: StoryToChoose) { send(PartChooserEventToggleStory(index: Int32(story.id))) }

    /// Select All, or Select None once all are.
    func toggleAll() {
        guard let stories else { return }
        send(PartChooserEventSelectAllStories(isChosen: !stories.areAllChosen))
    }

    /// Whether the whole book leaves the order as its parts come in.
    func takeBookOut(_ leaves: Bool) {
        stories?.bookLeaves = leaves
        send(PartChooserEventTakeBookOut(leaves: leaves))
    }

    /// Choose Chapters Yourself.
    func chooseChapters() {
        awaitsStories = false
        // The page is a new one each time: it opens at the chosen chapters, not at the last chapter jumped to.
        if let first = chapters?.chosen?.first { show(first.id, takesFocus: false) }
        send(PartChooserEventChooseChapters.shared)
    }

    /// From the chapters to the stories: back to them, or to them for the first time.
    func chooseStories() {
        guard isOpen else { return }
        if stories != nil {
            showsChapters = false
            awaitsStories = true
        }
        send(PartChooserEventChooseStories.shared)
    }

    // MARK: - Choosing chapters

    /// A tap on a chapter: it becomes the end being chosen.
    func pick(_ chapter: ChapterToChoose) {
        beforePick = Pick(chosen: chapters?.chosen)
        // The shared code ends the search with it.
        if query.type("") { revealAfterSearch = chapter.id }
        send(PartChooserEventPickChapter(index: Int32(chapter.id)))
    }

    /// First Chapter or Last Chapter: that end is chosen next, and the list goes to the chapter it has now.
    func choose(_ end: PartChooserEnd) {
        send(PartChooserEventMoveMarker(end: end.kotlinEnd))
        guard let chapter = chapters?.chapter(at: end) else { return }
        if query.type("") {
            revealAfterSearch = chapter.id
            send(PartChooserEventChangeQuery(query: ""))
        } else {
            show(chapter.id, takesFocus: true)
        }
    }

    func typeName(_ text: String) {
        if name.type(text) { send(PartChooserEventRename(name: text)) }
    }

    func search(_ words: String) {
        if query.type(words) { send(PartChooserEventChangeQuery(query: words)) }
    }

    /// Add, Use or Save. The shared code closes the chooser once it is saved.
    func finish() { send(PartChooserEventDone.shared) }

    private func send(_ event: any PartChooserEvent) { editing.onPartChooserEvent(event: event) }

    // MARK: - State mapping

    func apply(_ state: any PartChooserUiState) {
        if case .closed = state.sealedType() {
            isOpen = false
            awaitsClosed = false
            return
        }
        guard !awaitsClosed else { return }
        if !isOpen { startAfresh() }
        isOpen = true
        switch state.sealedType() {
        case .closed, .loading: break
        case .stories(let type):
            let page = PartStories(type.value)
            if stories == nil { openedTicked = page.ticked }
            stories = page
            showsChapters = false
            awaitsStories = false
        case .chapters(let type):
            guard !awaitsStories else { return }
            showsChapters = true
            show(type.value)
        }
    }

    private func startAfresh() {
        stories = nil
        openedTicked = nil
        openedChapters = nil
        showsChapters = false
        awaitsStories = false
        chapters = nil
        name = EchoedText()
        query = EchoedText()
        reveal = nil
        revealAfterSearch = nil
        beforePick = nil
    }

    private func show(_ state: PartChooserUiStateChapters) {
        let isFirst = chapters == nil
        let wasTooLong = chapters?.isNameTooLong == true
        let page = PartChapters(state)
        chapters = page
        query.hear(page.query)
        if page.query.isEmpty { chapterTotal = page.chapters.compactMap(\.number).max() ?? 0 }
        name.hear(state.name)
        if isFirst { openedChapters = (ChosenEnds(page.chosen), state.name) }
        if page.isNameTooLong, !wasTooLong { announce(PartChooserText.nameTooLong) }
        if let beforePick, let chosen = page.chosen, chosen != beforePick.chosen {
            self.beforePick = nil
            announce(PartChooserText.chosen(chosen))
        }
        if let id = revealAfterSearch, page.query.isEmpty {
            revealAfterSearch = nil
            show(id, takesFocus: true)
        } else if isFirst, let chosen = page.chosen {
            show(chosen.first.id, takesFocus: false)
        }
    }

    private func show(_ chapterId: Int, takesFocus: Bool) {
        reveal = ChapterReveal(chapterId: chapterId, takesFocus: takesFocus, count: (reveal?.count ?? 0) + 1)
    }
}
