import SwiftUI

/// Where in the library they are.
@Observable
final class LibraryPlaces {
    enum Place: Hashable {
        case person, search, home, nowPlaying, books, series, authors, narrators, shelves

        /// Whether pages open on top of it. The others lead there by way of Home.
        var holdsPages: Bool { self != .person && self != .nowPlaying }
    }

    enum Route: Hashable {
        case book(String)
        case series(String)
        /// Somebody's books in one role, or in the one they have most books in.
        case contributor(String, role: String? = nil)
        case shelf(String)
    }

    var place = Place.home
    /// The pages opened on the way, for each place that leads to them.
    var paths: [Place: [Route]] = [:]

    func open(_ route: Route) {
        if !place.holdsPages { place = .home }
        if paths[place]?.last != route { paths[place, default: []].append(route) }
    }

    /// Whether `page` is what is open at a place, which has no other on top of it. Nil is the place itself.
    func isInFront(_ page: Route?, at place: Place) -> Bool { self.place == place && paths[place]?.last == page }

    func openBooks() {
        paths = [:]
        place = .books
    }
}

/// A place in the library, with whatever is opened from it on top.
struct PlaceStack<Root: View>: View {
    let place: LibraryPlaces.Place
    @ViewBuilder let root: Root

    @Environment(LibraryPlaces.self) private var places

    var body: some View {
        NavigationStack(path: Binding { places.paths[place] ?? [] } set: { places.paths[place] = $0 }) {
            root
                .environment(\.isInFront, isInFront(nil))
                .navigationDestination(for: LibraryPlaces.Route.self) { route in
                    Group {
                        switch route {
                        case .book(let id): BookView(bookId: id)
                        case .series(let id): SeriesPageView(seriesId: id)
                        case .contributor(let id, let role): ContributorPageView(contributorId: id, role: role)
                        case .shelf(let id): ShelfPageView(shelfId: id)
                        }
                    }
                    .environment(\.isInFront, isInFront(route))
                    .id(route)
                }
        }
    }

    private func isInFront(_ page: LibraryPlaces.Route?) -> Bool {
        places.isInFront(page, at: place) && !TelevisionPlayer.current.isOpen
    }
}
