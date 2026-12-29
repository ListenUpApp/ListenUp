import SwiftUI

/// The heading of one book in an omnibus, a level above its parts'. The book page and the player's lists share it.
struct ChapterBookHeading: View {
    let title: String

    var body: some View {
        Text(title)
            .font(.title.bold())
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A part's name, and under it the quiet count and length.
struct ChapterPartWords: View {
    let part: BookPartHeader
    /// Whether pressing it plays the part's own track, which a mark after the name shows.
    var plays = false
    var quiet = Color.secondary

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            (plays ? Self.nameWithPlayMark(part.title) : Text(verbatim: part.title))
                .font(.title2.bold())
                .fixedSize(horizontal: false, vertical: true)
            Text(part.summary)
                .font(.subheadline)
                .foregroundStyle(quiet)
        }
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// The name with its play mark set in the text, after a no-break space: the mark never stands on a line without the
    /// last word, and grows with the reader's text size.
    private static func nameWithPlayMark(_ name: String) -> Text {
        let mark = Text(Image(systemName: "play.fill"))
            .font(.title3)
            .foregroundStyle(Color.listenUpOrange)
        return Text("\(Text(verbatim: name + "\u{00A0}"))\(mark)")
    }
}

/// A part's heading that only names it. VoiceOver reads it as one heading, so the headings rotor walks the parts.
struct ChapterPartHeading: View {
    let part: BookPartHeader

    var body: some View {
        ChapterPartWords(part: part)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(part.spokenName)
            .accessibilityAddTraits(.isHeader)
    }
}
