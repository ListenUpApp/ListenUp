import SwiftUI

/// Everything a book says about itself, on black. A long text scrolls.
struct AboutPage: View {
    /// What is left of it, where that has no room of its own.
    let timeLeft: String?

    @State private var observer: BookPageObserver

    init(bookId: String, timeLeft: String? = nil) {
        self.timeLeft = timeLeft
        _observer = State(initialValue: BookPageObserver(bookId: bookId))
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let page = observer.state.page {
                ScrollView {
                    VStack(alignment: .leading, spacing: 32) {
                        Text(page.book.title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                        // Each paragraph takes the focus in turn, which is what scrolls on a television.
                        ForEach(Array(paragraphs(page).enumerated()), id: \.offset) { _, words in
                            Text(words).focusable()
                        }
                        VStack(alignment: .leading, spacing: Spacing.xs) {
                            if let timeLeft { Text(timeLeft) }
                            Text(page.voiceAndLength)
                            if let year = page.year { Text(String(localized: .tvPublished(String(year)))) }
                        }
                        .foregroundStyle(.secondary)
                        .focusable()
                    }
                    .frame(width: 1100, alignment: .leading)
                    .padding(.vertical, 100)
                    .frame(maxWidth: .infinity)
                }
            } else {
                ProgressView().focusable()
            }
        }
    }

    private func paragraphs(_ page: BookPage) -> [String] {
        PlainWords.of(page.about ?? "").split(separator: "\n").map(String.init).filter {
            !$0.trimmingCharacters(in: .whitespaces).isEmpty
        }
    }
}

/// A description without its Markdown signs.
enum PlainWords {
    static func of(_ markdown: String) -> String {
        let options = AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        return (try? AttributedString(markdown: markdown, options: options)).map { String($0.characters) } ?? markdown
    }
}
