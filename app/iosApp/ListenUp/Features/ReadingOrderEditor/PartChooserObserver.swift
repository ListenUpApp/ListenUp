import Foundation
import Shared

/// The chapter chooser over the reading-order editor: where the reader says which chapters of a book are a part of it.
///
/// It belongs to `ReadingOrderEditorObserver`, whose ViewModel keeps its state and does what it asks.
@Observable
final class PartChooserObserver {
    /// The page is on screen.
    private(set) var isOpen = false
    /// The chapters to choose from; nil while they are read. They stay until the page has slid away.
    private(set) var chapters: PartChapters?
    private(set) var name = EchoedText()
    private(set) var query = EchoedText()
    /// How many chapters the whole book has, whatever the search leaves in the list.
    private(set) var chapterTotal = 0
    /// The chapter to bring into view: an end that was tapped, or one chosen from a search, which closes with that.
    private(set) var reveal: ChapterReveal?

    /// Closed here, and the shared code hasn't said so yet: a state sent before that must not open the page again.
    private var awaitsClosed = false
    /// The chapter to bring into view once the search has closed and the whole list is back.
    private var revealAfterSearch: Int?
    /// What was chosen before the last tap on a chapter, until the shared code has answered it.
    private var beforePick: Pick?
    /// The last name that wasn't too long, which a longer one falls back to.
    private var fittingName: String?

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

    // MARK: - Choosing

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
        case .stories: send(PartChooserEventChooseChapters.shared)
        case .chapters(let type): show(type.value)
        }
    }

    private func startAfresh() {
        chapters = nil
        name = EchoedText()
        query = EchoedText()
        reveal = nil
        revealAfterSearch = nil
        beforePick = nil
        fittingName = nil
    }

    private func show(_ state: PartChooserUiStateChapters) {
        let isFirst = chapters == nil
        let page = PartChapters(state)
        chapters = page
        query.hear(page.query)
        if page.query.isEmpty { chapterTotal = page.chapters.count }
        hearName(state.name, isTooLong: state.isNameTooLong)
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

    /// A name can only be so long: the field stops there, and keeps the last one that fits.
    private func hearName(_ known: String, isTooLong: Bool) {
        name.hear(known)
        if !isTooLong {
            fittingName = known
        } else if name.text == known, let fittingName {
            typeName(fittingName)
        }
    }

    private func show(_ chapterId: Int, takesFocus: Bool) {
        reveal = ChapterReveal(chapterId: chapterId, takesFocus: takesFocus, count: (reveal?.count ?? 0) + 1)
    }
}
