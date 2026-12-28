import Foundation
@preconcurrency import Shared

/// What the search page says under the letters.
enum SearchPage: Equatable {
    /// Nothing was asked yet.
    case before
    /// Too few letters to search with.
    case tooShort
    case searching
    case failed
    case nothing(query: String)
    case found(SearchFindings)

    /// What was found stays until the next answer, so that nothing flickers with each letter.
    func whileSearching() -> SearchPage {
        switch self {
        case .found, .nothing: self
        case .before, .tooShort, .searching, .failed: .searching
        }
    }

    init(_ findings: SearchFindings, query: String) {
        self = findings.isEmpty ? .nothing(query: query) : .found(findings)
    }
}

struct SearchFindings: Equatable {
    struct Series: Identifiable, Equatable {
        let id: String
        let name: String
        /// Nil where it isn't known, or says nothing.
        let bookCount: Int?

        /// "Sherlock Holmes · 9 Books"
        var line: String {
            bookCount.map { "\(name) · \(BookCountWords.line(books: $0, finished: 0))" } ?? name
        }
    }

    var books: [BookRow] = []
    var series: [Series] = []
    var people: [ContributorCard] = []

    var isEmpty: Bool { books.isEmpty && series.isEmpty && people.isEmpty }
}

/// Search as the shared `SearchViewModel` runs it, over the library this television keeps.
@Observable
final class SearchPageObserver {
    private(set) var page: SearchPage = .before
    /// Whether the server can be reached. Without it there is still everything to look at.
    private(set) var canPlay = true

    private let viewModel: SearchViewModel
    private let bridge = FlowBridge()

    init(
        viewModel: SearchViewModel = KoinHelper.shared.getSearchViewModel(),
        reachability: ServerReachability = KoinHelper.shared.getServerReachability()
    ) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(reachability.state) { [weak self] state in
            if case .unreachable = state.sealedType() { self?.canPlay = false } else { self?.canPlay = true }
        }
    }

    func search(_ words: String) { viewModel.onQueryChanged(query: words) }

    func tryAgain() { viewModel.retry() }

    private func apply(_ state: any SearchUiState) {
        let next: SearchPage = switch state.sealedType() {
        case .idle: .before
        case .tooShort: .tooShort
        case .searching: page.whileSearching()
        case .error: .failed
        case .results(let results): SearchPage(SearchFindings(results.value.result.hits), query: results.value.query)
        }
        if next != page { page = next }
    }
}

// MARK: - From the shared types

private extension SearchFindings {
    /// A tag has no page on a television, so what is only a tag's name counts as nothing found.
    init(_ hits: [SearchHit]) {
        for hit in hits {
            // A series that only holds other series counts no books of its own, which would read as an empty one.
            let count = hit.bookCount.map { Int($0) }.flatMap { $0 > 0 ? $0 : nil }
            switch hit.type {
            case .book:
                books.append(BookRow(
                    id: hit.id, title: hit.name, authorNames: hit.author ?? "", hasDocuments: false,
                    coverPath: hit.coverPath, coverHash: hit.coverHash
                ))
            case .series: series.append(Series(id: hit.id, name: hit.name, bookCount: count))
            case .contributor:
                people.append(ContributorCard(
                    id: hit.id, name: hit.name, imagePath: hit.imagePath,
                    imageFrame: ImageFrameValue(hit.imageFrame), bookCount: count
                ))
            case .tag: break
            }
        }
        let caps = SearchResultCaps.shared
        books = Array(books.prefix(Int(caps.BOOK)))
        series = Array(series.prefix(Int(caps.SERIES)))
        people = Array(people.prefix(Int(caps.CONTRIBUTOR)))
    }
}
