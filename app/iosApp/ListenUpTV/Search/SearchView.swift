import SwiftUI

/// Apple's own search page, with its letters and dictation, and what was found underneath.
struct SearchView: View {
    @State private var observer = SearchPageObserver()
    @State private var words = ""

    @Environment(LibraryPlaces.self) private var places
    /// What was found and has the focus, by its id.
    @FocusState private var focused: String?

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .searchable(text: $words, prompt: Text(String(localized: "tv.search_hint")))
            .keepsFocus($focused, in: found)
            .onChange(of: words) { observer.search(words) }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.page {
        case .before:
            Text(String(localized: "tv.search_before_no_mic")).foregroundStyle(.secondary)
        case .tooShort:
            MessageView(
                title: String(localized: "search.keep_typing").titleStyled,
                text: String(format: String(localized: "search.keep_typing_description"), minSearchQueryLength)
            ) {}
        case .searching: ProgressView()
        case .failed:
            MessageView(title: String(localized: "search.unavailable").titleStyled, text: nil) {
                Button(String(localized: "common.try_again").titleStyled) { observer.tryAgain() }
            }
        case .nothing(let query):
            MessageView(
                title: String(localized: .searchNoResultsForQuery(query)),
                text: String(localized: "search.try_a_different_search_term")
            ) {}
        case .found(let findings): results(findings)
        }
    }

    private var found: [[String]] {
        guard case .found(let findings) = observer.page else { return [] }
        return [findings.books.map(\.id), findings.series.map(\.id), findings.people.map(\.id)]
    }

    private func results(_ findings: SearchFindings) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 60) {
                if !findings.books.isEmpty {
                    section(String(localized: "library.books")) {
                        ForEach(findings.books) { book in
                            BookTile(book: book, line: book.authorNames, status: nil) { places.open(.book(book.id)) }
                                .frame(width: 320)
                                .focused($focused, equals: book.id)
                        }
                    }
                }
                if !findings.series.isEmpty {
                    section(String(localized: "common.series")) {
                        ForEach(findings.series) { series in
                            Button(series.line) { places.open(.series(series.id)) }
                                .focused($focused, equals: series.id)
                        }
                    }
                }
                if !findings.people.isEmpty {
                    section(String(localized: "search.people")) {
                        ForEach(findings.people) { person in
                            ContributorTile(person: person) { places.open(.contributor(person.id)) }
                                .frame(width: 260)
                                .focused($focused, equals: person.id)
                        }
                    }
                }
                if !observer.canPlay {
                    Label(String(localized: "tv.look_not_play"), systemImage: "wifi.slash")
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollClipDisabled()
    }

    private func section(_ title: String, @ViewBuilder things: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 28) {
            Text(title).font(.title3.bold()).accessibilityAddTraits(.isHeader)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 40, content: things)
            }
            .scrollClipDisabled()
        }
        .focusSection()
    }
}
