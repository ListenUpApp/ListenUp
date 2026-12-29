import ListenupContract
import SwiftUI
@preconcurrency import Shared

/// Every book, ten covers at a time.
struct BooksView: View {
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer = LibraryListObserver(
        showsStatus: true, list: { $0.books.map { BookRow($0) } }, letters: { $0.bookLetters }
    )

    var body: some View {
        LibraryListView(columns: 5, isSignedOut: isSignedOut, observer: observer, cover: { $0 }, tile: { book in
            BookTile(book: book, line: book.authorNames, status: observer.status[book.id]) {
                places.open(.book(book.id))
            }
        }, tools: {
            ShowMenu(choice: observer.choice) { observer.show($0) }
            SortMenu(choice: observer.choice) { observer.sort(by: $0) }
        })
    }
}

/// Every series, by its first four covers.
struct AllSeriesView: View {
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var observer = LibraryListObserver(list: { loaded in
        let finished = loaded.seriesProgress.reduce(into: [String: Int]()) { result, entry in
            result[entry.key.value] = Int(entry.value.finishedCount)
        }
        return loaded.series.map { SeriesCard($0, finishedCount: finished[$0.series.idString] ?? 0) }
    }, letters: { $0.seriesLetters })

    var body: some View {
        LibraryListView(
            columns: 4, isSignedOut: isSignedOut, observer: observer, cover: { $0.covers.first },
            tile: { series in
                Button { places.open(.series(series.id)) } label: {
                    CoverMosaic(covers: series.covers).hoverEffect(.highlight)
                    Text(series.name).lineLimit(1)
                    Text(BookCountWords.line(books: series.bookCount, finished: series.finishedCount))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .buttonStyle(.borderless)
            }, tools: {}
        )
    }
}

/// Every author, or every narrator.
struct ContributorsView: View {
    enum Role: String { case author, narrator }

    let role: Role
    let isSignedOut: Bool

    @Environment(LibraryPlaces.self) private var places
    @State private var slot = ObserverSlot<Role, LibraryListObserver<ContributorCard>>()
    private var observer: LibraryListObserver<ContributorCard> {
        slot.resolve(id: role) { [role] in
            LibraryListObserver(
                list: { loaded in (role == .author ? loaded.authors : loaded.narrators).map { ContributorCard($0) } },
                letters: { role == .author ? $0.authorLetters : $0.narratorLetters }
            )
        }
    }

    var body: some View {
        LibraryListView(columns: 6, isSignedOut: isSignedOut, observer: observer, cover: { _ in nil }, tile: { person in
            ContributorTile(person: person) { places.open(.contributor(person.id, role: role.rawValue)) }
        }, tools: {})
    }
}
