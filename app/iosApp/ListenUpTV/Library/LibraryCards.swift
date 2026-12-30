import SwiftUI
@preconcurrency import Shared

/// A series among others.
struct SeriesCard: Identifiable, Equatable {
    let id: String
    let name: String
    let covers: [BookRow]
    let bookCount: Int
    let finishedCount: Int

    init(_ series: SeriesWithBooks, finishedCount: Int) {
        id = series.series.idString
        name = series.series.name
        covers = series.booksSortedBySequence().prefix(CoverMosaic.places).map { BookRow($0) }
        bookCount = series.books.count
        self.finishedCount = finishedCount
    }
}

/// An author or a narrator among others.
struct ContributorCard: Identifiable, Equatable {
    let id: String
    let name: String
    let imagePath: String?
    let imageFrame: ImageFrameValue?
    /// Nil where it isn't known.
    let bookCount: Int?

    init(id: String, name: String, imagePath: String? = nil, imageFrame: ImageFrameValue? = nil, bookCount: Int?) {
        self.id = id
        self.name = name
        self.imagePath = imagePath
        self.imageFrame = imageFrame
        self.bookCount = bookCount
    }

    init(_ person: ContributorWithBookCount) {
        self.init(person.contributor, bookCount: Int(person.bookCount))
    }

    init(_ person: Contributor, bookCount: Int?) {
        self.init(
            id: person.idString, name: person.name, imagePath: person.imagePath,
            imageFrame: ImageFrameValue(person.imageFrame), bookCount: bookCount
        )
    }
}

enum BookCountWords {
    /// "9 Books · 1 Finished", or only how many there are while none is finished.
    static func line(books: Int, finished: Int) -> String {
        let count = SeriesHierarchyText.books(books)
        guard finished > 0 else { return count.titleStyled }
        let done = String(format: String(localized: "series.finished_count"), Int32(finished))
        return String(localized: .tvCountAndFinished(count, done)).titleStyled
    }
}

/// Up to four covers in a square, for something that holds books.
struct CoverMosaic: View {
    static let places = 4

    let covers: [BookRow]

    var body: some View {
        // The square takes the size, for a grid of covers has none of its own to give.
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                Grid(horizontalSpacing: 6, verticalSpacing: 6) {
                    ForEach([0, 2], id: \.self) { first in
                        GridRow {
                            cover(first)
                            cover(first + 1)
                        }
                    }
                }
            }
            .clipShape(.rect(cornerRadius: Radius.l))
            .accessibilityHidden(true)
    }

    @ViewBuilder
    private func cover(_ place: Int) -> some View {
        if covers.indices.contains(place) {
            CoverSquare(book: covers[place], cornerRadius: 0, showsName: false)
        } else {
            Color(white: 0.17).aspectRatio(1, contentMode: .fit)
        }
    }
}

/// Somebody's photo, or their initials where there is none.
struct ContributorPhoto: View {
    let person: ContributorCard
    let size: CGFloat

    var body: some View {
        ContributorAvatar(
            name: person.name, imagePath: person.imagePath, id: person.id, fontSize: size * 0.38,
            streamsContributorPhoto: true, frame: person.imageFrame
        )
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// An author or a narrator in a grid. People are round, and books are square.
struct ContributorTile: View {
    static let size: CGFloat = 240

    let person: ContributorCard
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            ContributorPhoto(person: person, size: Self.size).hoverEffect(.highlight)
            Text(person.name).lineLimit(2)
            if let count = person.bookCount, count > 0 {
                Text(BookCountWords.line(books: count, finished: 0)).font(.caption).foregroundStyle(.secondary)
            }
        }
        .buttonStyle(.borderless)
        .buttonBorderShape(.circle)
        .multilineTextAlignment(.center)
    }
}
