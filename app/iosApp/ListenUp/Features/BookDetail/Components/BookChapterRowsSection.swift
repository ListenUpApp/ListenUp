import SwiftUI

/// Chapters that play from the chapter they name. Collapsed to the 5-row window around the current
/// chapter (`preview`); "All N Chapters" expands in place and "Fewer Chapters" collapses it. Each row is a button named
/// "Play from chapter N: title". Rows are disabled whenever the book can't play.
///
/// A marked book draws one inset card per part: the gap between cards is the break, and the part's heading above its
/// card names it ("Part IV: Landfall", "13 chapters · 5 hr, 16 min"). A part whose opening chapter goes by its name has no
/// row for it: the heading is a button that plays it, and holds its readers.
/// A rule inside one card would read as just another row separator. An omnibus puts each book's heading above its
/// parts. The collapsed window shows a heading wherever it starts inside a part or crosses into another.
///
/// Everyone reading the book shows as a stack of avatars on the row of the chapter they are on, you included: your
/// chapter is marked by your avatar alone, exactly as anyone else's is. The collapsed list's "All N Chapters" carries
/// everyone else on a row it hides. VoiceOver hears them as the row's value, so each row
/// stays one element whose label is still its action.
///
/// Pure/presentational: it takes the projected rows and reports a tap with the chapter's start.
struct BookChapterRowsSection: View {
    let chapters: [BookChapterRow]
    let preview: [BookChapterRow]
    /// A marked book's outline. Nil for a flat book, which draws exactly what it always has.
    let grouped: BookGroupedChapters?
    let canPlay: Bool
    /// Where everyone is in the book, you included on your own chapter.
    let readers: ChapterReadersLookup
    let onPlayFromChapter: (Int64) -> Void

    @State private var expanded: Bool

    init(chapters: [BookChapterRow], preview: [BookChapterRow], grouped: BookGroupedChapters? = nil, canPlay: Bool,
         currentChapter: BookCurrentChapter? = nil, readers: ChapterReadersLookup = .none,
         initiallyExpanded: Bool = false, onPlayFromChapter: @escaping (Int64) -> Void) {
        self.chapters = chapters
        self.preview = preview
        self.grouped = grouped
        self.canPlay = canPlay
        self.readers = readers.withYou(currentChapter)
        self.onPlayFromChapter = onPlayFromChapter
        _expanded = State(initialValue: initiallyExpanded)
    }

    private var shown: [BookChapterRow] { expanded ? chapters : preview }

    /// A chapter's number is its place in the whole book, not in the window.
    private var numbers: [String: Int] {
        Dictionary(chapters.enumerated().map { ($1.id, $0 + 1) }, uniquingKeysWith: { first, _ in first })
    }

    private var hasMore: Bool { grouped?.hasMore ?? (chapters.count > preview.count) }

    private var chapterCount: Int { grouped?.chapterCount ?? chapters.count }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            HStack(alignment: .firstTextBaseline) {
                Text(String(localized: "book.detail_chapters"))
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                if chapterCount > 0 {
                    Text(chapterCount, format: .number)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, Spacing.xxs)

            if let grouped {
                outline(grouped)
            } else {
                let numbers = numbers
                VStack(spacing: 0) {
                    ForEach(shown) { chapter in
                        row(chapter, number: numbers[chapter.id] ?? 0)
                        if chapter.id != shown.last?.id {
                            Divider().padding(.leading, 52)
                        }
                    }
                    allChaptersButton(shownChapterIds: preview.map(\.id))
                }
                .chapterCard()
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// The window, or with `expanded` the whole outline, as one card per part under its heading.
    private func outline(_ grouped: BookGroupedChapters) -> some View {
        let sections = BookGroupedChapters.sections(expanded ? grouped.rows : grouped.previewRows)
        let shownChapterIds = grouped.previewIndexes.filter(chapters.indices.contains).map { chapters[$0].id }
        return VStack(alignment: .leading, spacing: 0) {
            ForEach(sections) { section in
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    if let book = section.book {
                        bookHeading(book)
                    }
                    if let part = section.part {
                        partHeading(part)
                    }
                    let isLast = section.id == sections.last?.id
                    // A part that is only its merged track has no card, unless "All N Chapters" needs one.
                    if !section.chapters.isEmpty || (isLast && hasMore) {
                        card(of: section, isLast: isLast, shownChapterIds: shownChapterIds)
                    }
                }
                .padding(.top, topSpace(section, isFirst: section.id == sections.first?.id))
            }
        }
    }

    /// A section's chapters in one card. "All N Chapters" closes the last card, as a flat book's closes its only one.
    private func card(of section: BookOutlineSection, isLast: Bool, shownChapterIds: [String]) -> some View {
        VStack(spacing: 0) {
            ForEach(section.chapters, id: \.index) { chapter in
                if chapters.indices.contains(chapter.index) {
                    row(chapters[chapter.index], number: chapter.number)
                    if chapter != section.chapters.last {
                        Divider().padding(.leading, 52)
                    }
                }
            }
            if isLast {
                allChaptersButton(shownChapterIds: shownChapterIds, isAlone: section.chapters.isEmpty)
            }
        }
        .chapterCard()
    }

    /// Generous space above a part, more above a book: the break has to read at a fling. The first heading sits
    /// just under "Chapters".
    private func topSpace(_ section: BookOutlineSection, isFirst: Bool) -> CGFloat {
        if isFirst { return Spacing.xxs }
        return section.book == nil ? Spacing.xxl : Spacing.xxl + Spacing.xs
    }

    /// An omnibus book's heading, a level above its parts'.
    private func bookHeading(_ title: String) -> some View {
        Text(title)
            .font(.title.bold())
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Spacing.xxs)
            .accessibilityAddTraits(.isHeader)
    }

    /// A part's heading: its title, and under it the quiet count and length. VoiceOver reads it as one heading, so the
    /// headings rotor walks the parts.
    @ViewBuilder
    private func partHeading(_ part: BookPartHeader) -> some View {
        if let index = part.mergedIndex, chapters.indices.contains(index) {
            playableHeading(part, track: chapters[index])
        } else {
            partWords(Text(verbatim: part.title), part)
                .padding(.horizontal, Spacing.xxs)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(part.spokenName)
                .accessibilityAddTraits(.isHeader)
        }
    }

    /// The heading of a part whose opening chapter goes by its name: a heading and a button at once, which plays that
    /// chapter. Its readers sit at the trailing edge, where a row's do.
    private func playableHeading(_ part: BookPartHeader, track: BookChapterRow) -> some View {
        let onTrack = readers.onChapter(track.id)
        return Button {
            onPlayFromChapter(track.startMs)
        } label: {
            HStack(spacing: 12) {
                partWords(Self.nameWithPlayMark(part.title), part)
                if let onTrack {
                    ChapterReadersStackView(stack: onTrack)
                }
            }
            .frame(minHeight: TapTarget.minimum)
            .padding(.horizontal, Spacing.xxs)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScaleRow)
        .disabled(!canPlay)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(part.spokenName)
        .accessibilityValue(onTrack?.sentence ?? "")
        .accessibilityAddTraits([.isHeader, .isButton])
    }

    private func partWords(_ name: Text, _ part: BookPartHeader) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            name
                .font(.title2.bold())
                .fixedSize(horizontal: false, vertical: true)
            Text(part.summary)
                .font(.subheadline)
                .foregroundStyle(.secondary)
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

    /// Expands in place, and collapses again. Collapsed, it carries everyone on a chapter whose row it hides.
    @ViewBuilder
    private func allChaptersButton(shownChapterIds: [String], isAlone: Bool = false) -> some View {
        if hasMore {
            if !isAlone { Divider() }
            let hidden = expanded ? nil : readers.beyond(shownChapterIds)
            Button {
                withAnimation(.easeInOut(duration: 0.2)) { expanded.toggle() }
            } label: {
                HStack(spacing: 12) {
                    Text(expanded
                         ? String(localized: "book.detail_fewer_chapters_ios")
                         : String(format: String(localized: "book.detail_all_chapters_ios"), chapterCount))
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if let hidden {
                        ChapterReadersStackView(stack: hidden)
                    }
                }
                .frame(minHeight: 50)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(Color.listenUpOrange)
            .padding(.horizontal, Spacing.m)
            .accessibilityValue(hidden?.sentence ?? "")
        }
    }

    private func row(_ chapter: BookChapterRow, number: Int) -> some View {
        let onChapter = readers.onChapter(chapter.id)
        return Button {
            onPlayFromChapter(chapter.startMs)
        } label: {
            HStack(spacing: 12) {
                Text(number, format: .number)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 24, alignment: .leading)
                Text(chapter.title)
                    .font(.body)
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let stack = onChapter {
                    ChapterReadersStackView(stack: stack)
                }
                Text(chapter.duration)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
                Image(systemName: "play.fill")
                    .font(.footnote)
                    .foregroundStyle(Color.listenUpOrange)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 50)
            .padding(.horizontal, Spacing.m)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScaleRow)
        .disabled(!canPlay)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            String(format: String(localized: "book.detail_play_from_chapter_a11y"), number, chapter.title)
        )
        // Who is here, you included, is the row's state; its label stays the action (HIG, Accessibility).
        .accessibilityValue(onChapter?.sentence ?? "")
        .accessibilityAddTraits(.isButton)
    }
}

private extension View {
    /// The inset card a run of chapter rows sits in.
    func chapterCard() -> some View {
        background(
            Color(.secondarySystemGroupedBackground),
            in: RoundedRectangle(cornerRadius: Radius.xxl, style: .continuous)
        )
    }
}

// MARK: - Preview

#Preview("Chapters") {
    let rows = (0..<12).map {
        BookChapterRow(id: "c\($0)", title: "Chapter \($0 + 1)", duration: "10:00", isCurrent: $0 == 5,
                       startMs: Int64($0) * 600_000)
    }
    ScrollView {
        BookChapterRowsSection(chapters: rows, preview: Array(rows[3..<8]), canPlay: true, onPlayFromChapter: { _ in })
            .padding()
    }
}

#Preview("Parts") {
    let rows = (0..<8).map {
        BookChapterRow(id: "c\($0)", title: $0 == 1 ? "Part I" : "Chapter \($0)", duration: "10:00",
                       isCurrent: $0 == 3, startMs: Int64($0) * 600_000)
    }
    let partOne = BookPartHeader(title: "Part I", chapterId: "c1", chapterCount: 3, durationMs: 2_400_000,
                                 mergedIndex: 1)
    let partTwo = BookPartHeader(title: "Part II", chapterId: "c5", chapterCount: 3, durationMs: 1_800_000)
    let outline: [BookOutlineRow] = [.chapter(index: 0, number: 1), .part(partOne)]
        + (2...4).map { .chapter(index: $0, number: $0) }
        + [.part(partTwo)] + (5...7).map { .chapter(index: $0, number: $0) }
    ScrollView {
        BookChapterRowsSection(chapters: rows, preview: Array(rows[1..<6]),
                               grouped: BookGroupedChapters(rows: outline, previewRows: Array(outline[1...6])),
                               canPlay: true, initiallyExpanded: true, onPlayFromChapter: { _ in })
            .padding()
    }
}
