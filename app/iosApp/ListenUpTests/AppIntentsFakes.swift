import Foundation
import ListenupContract
import Shared
@testable import ListenUp
@testable import ListenUpActivityKit

// The App Intents suite's fakes. They install nothing themselves: every test that installs one lives in
// `AppIntentsTests` (see its note on the process-wide dependency slot).

/// Records which control method the intent invoked.
final class FakePlaybackController: PlaybackControlling {
    var toggled = false
    var skippedForward = false
    var skippedBackward = false
    var playedBookId: String?
    var sleepTimerMinutes: Int?
    var sleepTimerUntilEndOfChapter: Bool?
    var sleepTimerResumedBookId: String?
    /// When set, the shared rules refused the timer: thrown, and nothing is set.
    var sleepTimerRefusal: IntentRefusal?
    /// What `resume()` resumes: nil when there is nothing to resume.
    var resumableBookId: String?
    /// When set, the shared starter refused the play or resume: thrown, and nothing plays.
    var startRefusal: IntentRefusal?
    /// Whether a play or resume is answered while its book is still loading.
    var startsSlowly = false
    /// Every control call in the order it happened, so a sequence ("resume, then set the timer") is assertable.
    private(set) var calls: [String] = []
    var hasLoadedBook = false

    func togglePlayPause() { toggled = true }
    func skipForward() { skippedForward = true }
    func skipBackward() { skippedBackward = true }
    func playBook(id: String) {
        playedBookId = id
        hasLoadedBook = true
        calls.append("playBook")
    }
    func play(bookId: String) async throws -> StartedBook {
        if let startRefusal { throw startRefusal }
        playedBookId = bookId
        hasLoadedBook = true
        calls.append("play")
        return StartedBook(bookId: bookId, spokenTitle: "Dune", isStillStarting: startsSlowly)
    }
    func resume() async throws -> StartedBook? {
        if let startRefusal { throw startRefusal }
        guard let resumableBookId else { return nil }
        playedBookId = resumableBookId
        hasLoadedBook = true
        calls.append("resume")
        return StartedBook(bookId: resumableBookId, spokenTitle: "Dune", isStillStarting: startsSlowly)
    }
    func playInPlace(bookId: String) async throws {
        if let startRefusal { throw startRefusal }
        playedBookId = bookId
        calls.append("playInPlace")
    }
    func pauseInPlace() async { calls.append("pauseInPlace") }
    func openLibrary() { calls.append("openLibrary") }
    func setSleepTimer(minutes: Int?, untilEndOfChapter: Bool, resumedBookId: String?) async throws -> String {
        if let sleepTimerRefusal { throw sleepTimerRefusal }
        sleepTimerMinutes = minutes
        sleepTimerUntilEndOfChapter = untilEndOfChapter
        sleepTimerResumedBookId = resumedBookId
        calls.append("setSleepTimer")
        return "Dune"
    }
}

/// The assistant's requests, answered from canned values (or `refusal`, thrown by every request), with each
/// request recorded so a test can assert what the intent asked for.
final class FakeListeningAssistant: ListeningAssistant {
    var books: [BookEntity] = []
    /// What the books in progress go by; their titles when nil.
    var names: [String]?
    var week = ListeningStatsEntity()
    var shelves: [ShelfEntity] = []
    var wasAlreadyOnShelf = false
    var chapterMove = ChapterMove(number: 1, title: "Chapter", count: 1, bookTitle: "Dune")
    var refusal: IntentRefusal?
    private(set) var requests: [String] = []

    func searchBooks(matching query: String) async throws -> [BookEntity] {
        try answer("search \(query)", books)
    }

    func booksInProgress(limit: Int?) async throws -> BooksInProgress {
        let inProgress = BooksInProgress(books: books, names: names ?? books.compactMap(\.title))
        return try answer("inProgress \(limit.map(String.init) ?? "nil")", inProgress)
    }

    func playableBooks(ids: [String]) async throws -> [BookEntity] {
        try answer("playable \(ids.joined(separator: ","))", books)
    }

    func listeningWeek() async throws -> ListeningStatsEntity {
        try answer("week", week)
    }

    func ownShelves() async throws -> [ShelfEntity] {
        try answer("shelves", shelves)
    }

    func shelve(bookId: String, onShelf shelfId: String) async throws -> ShelfAddition {
        let shelf = shelves.first { $0.id == shelfId }
            ?? ShelfEntity(id: shelfId, name: "", bookCount: 0, isPrivate: false)
        let addition = ShelfAddition(shelf: shelf, wasAlreadyOnShelf: wasAlreadyOnShelf)
        return try answer("shelve \(bookId) \(shelfId)", addition)
    }

    func changeSpeed(to speed: Double) async throws -> String {
        try answer("speed \(speed)", "Dune")
    }

    func moveToChapter(_ number: Int) async throws -> ChapterMove {
        try answer("chapter \(number)", chapterMove)
    }

    private func answer<T>(_ request: String, _ value: T) throws -> T {
        requests.append(request)
        if let refusal { throw refusal }
        return value
    }
}

/// The shared facade's answers, canned: what `KotlinListeningAssistant` and `PlaybackController` turn into
/// native values, or into a thrown `IntentRefusal` when an answer carries a refusal.
final class FakeAssistantAnswers: AssistantAnswering {
    var bookList = AssistantBookList(books: [], refusal: nil)
    var inProgress = AssistantBooksInProgress(books: [], names: [], refusal: nil)
    var playable: [BookListItem] = []
    var week = AssistantWeek(stats: nil, refusal: nil)
    var shelfList = AssistantShelfList(shelves: [], refusal: nil)
    var addition = AssistantShelfAddition(shelf: nil, wasAlreadyOnShelf: false, refusal: nil)
    var change = AssistantPlayerChange(bookId: nil, bookTitle: nil, refusal: nil)
    var chapterMove = AssistantChapterMove(chapter: nil, bookTitle: nil, refusal: nil)
    var started = AssistantStart(bookId: "b1", bookTitle: "Dune", isStillStarting: false, refusal: nil)
    var resumption = AssistantStart(bookId: nil, bookTitle: nil, isStillStarting: false, refusal: nil)
    private(set) var requests: [String] = []

    func searchBooks(query: String) async throws -> AssistantBookList {
        requests.append("search \(query)")
        return bookList
    }
    func continueListening(limit: Int32?) async throws -> AssistantBooksInProgress {
        requests.append("inProgress \(limit.map(String.init) ?? "nil")")
        return inProgress
    }
    func playableBooks(bookIds: [String]) async throws -> [BookListItem] {
        requests.append("playable \(bookIds.joined(separator: ","))")
        return playable
    }
    func listeningStats() async throws -> AssistantWeek { week }
    func myShelves() async throws -> AssistantShelfList { shelfList }
    func addToShelf(bookId: String, shelfId: String) async throws -> AssistantShelfAddition {
        requests.append("shelve \(bookId) \(shelfId)")
        return addition
    }
    func setPlaybackSpeed(speed: Float) async throws -> AssistantPlayerChange {
        requests.append("speed \(speed)")
        return change
    }
    func goToChapter(chapterNumber: Int32) async throws -> AssistantChapterMove {
        requests.append("chapter \(chapterNumber)")
        return chapterMove
    }
    func setSleepTimer(
        minutes: Int32?, untilEndOfChapter: Bool, resumedBookId: String?
    ) async throws -> AssistantPlayerChange {
        requests.append("sleep \(minutes.map(String.init) ?? "nil") \(untilEndOfChapter) \(resumedBookId ?? "nil")")
        return change
    }
    func playBook(bookId: String) async throws -> AssistantStart {
        requests.append("play \(bookId)")
        return started
    }
    func resume() async throws -> AssistantStart {
        requests.append("resume")
        return resumption
    }
}

/// A refusal the shared rules could give, in its own words.
let sharedRefusal = UnexpectedClientError(correlationId: nil, debugInfo: nil)

/// A library book as the shared facade answers it.
func libraryBook(_ id: String, title: String) -> BookListItem {
    BookListItem(
        id: BookId(value: id),
        libraryId: LibraryId(value: "lib"),
        folderId: FolderId(value: "folder"),
        title: title,
        sortTitle: nil,
        subtitle: nil,
        authors: [],
        narrators: [],
        duration: 0,
        coverPath: nil,
        coverHash: nil,
        addedAt: Timestamp(epochMillis: 0),
        updatedAt: Timestamp(epochMillis: 0),
        description: nil,
        series: [],
        publishYear: nil,
        releaseDate: nil,
        publisher: nil,
        language: nil,
        isbn: nil,
        asin: nil,
        abridged: false,
        narratedByAi: false,
        hasDocuments: false
    )
}

func validatedChapter(number: Int32, title: String, of count: Int32) -> ValidatedChapter {
    ValidatedChapter(
        bookId: BookId(value: "b1"),
        number: number,
        chapter: Chapter(id: "c\(number)", title: title, duration: 1_000, startTime: 0, partTitle: nil,
                         bookTitle: nil, partOpening: .automatic),
        chapterCount: count
    )
}
