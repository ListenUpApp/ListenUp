import Foundation

/// A book on the page of its series, or of whoever wrote or read it.
struct PlacedBook: Identifiable, Equatable {
    let book: BookRow
    /// "Book 2", or "Book 2 · Sherlock Holmes" where the page doesn't name the series.
    let line: String?
    var state: LibraryCardState?

    var id: String { book.id }

    static func line(number: String?, series: String?) -> String? {
        switch (number, series) {
        case (let number?, let series?): String(localized: .tvBookAndSeries(number, series))
        case (let number?, nil): String(localized: .seriesBookNumber(number))
        case (nil, let series): series
        }
    }
}

/// A page of books that belong together.
struct BooksPage: Equatable {
    let title: String
    let person: ContributorCard?
    let books: [PlacedBook]
    let finishedCount: Int
    /// What to do about a page without books.
    let emptyText: String?
    /// The one that the page begins on.
    let startId: String?

    /// - Parameter next: The book to hear next. Where nothing knows it, the first that isn't finished.
    init(
        title: String, person: ContributorCard? = nil, books: [PlacedBook], next: String? = nil,
        emptyText: String? = nil
    ) {
        self.title = title
        self.person = person
        self.emptyText = emptyText
        // An order may hold a book twice, and somebody's book may be in two series.
        var seen: Set<String> = []
        let listed = books.filter { seen.insert($0.id).inserted }
        self.books = listed
        finishedCount = listed.count { $0.state?.isFinished == true }
        let start = listed.first { $0.id == next } ?? listed.first { $0.state?.isFinished != true } ?? listed.first
        startId = start?.id
    }

    /// Few enough to be shown large.
    var isShort: Bool { books.count <= 4 }
}

enum BooksPageState: Equatable {
    case loading
    case ready(BooksPage)
    /// It left the library while they were looking, or never was in it.
    case gone
    case failed(String)

    var page: BooksPage? { if case .ready(let page) = self { page } else { nil } }

    /// Somebody's page, from what is known of it so far.
    ///
    /// - Parameter hasRole: Whether it is known what they did. Without that there are no books to ask for, so none
    ///   would ever arrive.
    static func ofPerson(_ person: ContributorCard?, hasRole: Bool, books: BooksPage?, failure: String?) -> Self {
        if let person, let page = books ?? (hasRole ? nil : BooksPage(title: person.name, person: person, books: [])) {
            .ready(page)
        } else if let failure {
            .failed(failure)
        } else {
            .loading
        }
    }
}
