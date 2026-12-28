import ListenupContract
import SwiftUI
@preconcurrency import Shared

/// Every book, ten covers at a time.
struct BooksView: View {
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer = LibraryListObserver(showsStatus: true) { $0.books.map { BookRow($0) } }

    var body: some View {
        LibraryListView(
            title: String(localized: "library.books"), columns: 5, isSignedOut: isSignedOut, observer: observer
        ) { book in
            BookTile(book: book, line: book.authorNames, status: observer.status[book.id]) {
                places.open(.book(book.id))
            }
        }
    }
}

/// Every series, by its first four covers.
struct AllSeriesView: View {
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer = LibraryListObserver { loaded in
        let finished = loaded.seriesProgress.reduce(into: [String: Int]()) { result, entry in
            result[entry.key.value] = Int(entry.value.finishedCount)
        }
        return loaded.series.map { SeriesCard($0, finishedCount: finished[$0.series.idString] ?? 0) }
    }

    var body: some View {
        LibraryListView(
            title: String(localized: "library.series"), columns: 4, isSignedOut: isSignedOut, observer: observer
        ) { series in
            Button { places.open(.series(series.id)) } label: {
                CoverMosaic(covers: series.covers).hoverEffect(.highlight)
                Text(series.name).lineLimit(1)
                Text(BookCountWords.line(books: series.bookCount, finished: series.finishedCount))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .buttonStyle(.borderless)
        }
    }
}

/// Every author, or every narrator.
struct ContributorsView: View {
    enum Role: String {
        case author, narrator

        var title: String {
            switch self {
            case .author: String(localized: "library.authors")
            case .narrator: String(localized: "library.narrators")
            }
        }
    }

    let role: Role
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer: LibraryListObserver<ContributorCard>

    init(role: Role, isSignedOut: Bool) {
        self.role = role
        self.isSignedOut = isSignedOut
        _observer = State(initialValue: LibraryListObserver { loaded in
            (role == .author ? loaded.authors : loaded.narrators).map { ContributorCard($0) }
        })
    }

    var body: some View {
        LibraryListView(title: role.title, columns: 6, isSignedOut: isSignedOut, observer: observer) { person in
            ContributorTile(person: person) { places.open(.contributor(person.id, role: role.rawValue)) }
        }
    }
}
