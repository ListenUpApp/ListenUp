import SwiftUI

/// One chapter of the player's lists, under the headings of the book and the part that begin with it, as the book page
/// has them. The Chapters sheet and the iPad's panel share it. A part whose opening chapter goes by its name has no line
/// under its heading: the heading plays that chapter, and is the current row while it plays.
struct PlayerChapterItem: View {
    let chapter: ChapterRowModel
    /// What stands over it because of the part that plays.
    var note: PlayerChapterList.Note?
    /// The part that choosing it leaves, for VoiceOver to say.
    var leaves: String?
    let isCurrent: Bool
    let isPlaying: Bool
    /// As `ChapterRow`'s: read only by what shows them.
    var remainingMs: (() -> Int64)?
    var chapterFraction: (() -> Float)?
    let tint: Color
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            if let note { PartNote(note: note).padding(.horizontal, Spacing.m) }
            if let book = chapter.book {
                ChapterBookHeading(title: book).padding(.horizontal, Spacing.m)
            }
            if let part = chapter.ownPart {
                PlayerPartRow(
                    part: part, isCurrent: isCurrent, isPlaying: isPlaying, remainingMs: remainingMs,
                    chapterFraction: chapterFraction, tint: tint, leaves: leaves, onTap: onTap
                )
            } else {
                if let part = chapter.part {
                    ChapterPartHeading(part: part).padding(.horizontal, Spacing.m)
                }
                ChapterRow(
                    number: chapter.number, title: chapter.title, durationMs: chapter.durationMs, isCurrent: isCurrent,
                    isPlaying: isPlaying, remainingMs: remainingMs, chapterFraction: chapterFraction, tint: tint,
                    leaves: leaves, onTap: onTap
                )
            }
        }
        .padding(.top, topSpace)
    }

    /// The book page's: generous over a part, more over a book, little over the first, which the list's own title is over.
    private var topSpace: CGFloat {
        if chapter.book == nil && chapter.part == nil { return note == nil ? 0 : Spacing.m }
        if chapter.index == 0 { return Spacing.s }
        return chapter.book == nil ? Spacing.xl : Spacing.xxl
    }
}

private struct PartNote: View {
    let note: PlayerChapterList.Note

    var body: some View {
        switch note {
        case .leaving(let words):
            Text(words)
                .font(.footnote)
                .foregroundStyle(Color.luQuietInk)
                .fixedSize(horizontal: false, vertical: true)
        case .part(let name):
            Text(name)
                .font(.subheadline.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
        }
    }
}

/// A part's heading that is its opening chapter's row too, marked like any other while it plays.
private struct PlayerPartRow: View {
    let part: BookPartHeader
    let isCurrent: Bool
    let isPlaying: Bool
    let remainingMs: (() -> Int64)?
    let chapterFraction: (() -> Float)?
    let tint: Color
    let leaves: String?
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: Spacing.s) {
                VStack(alignment: .leading, spacing: 2) {
                    ChapterPartWords(part: part, plays: !isCurrent, quiet: .luQuietInk)
                    if isCurrent, let remainingMs {
                        ChapterRowTimeLeft(remainingMs: remainingMs)
                    }
                    if isCurrent, let chapterFraction {
                        ChapterRowBar(fraction: chapterFraction).padding(.top, Spacing.xxs)
                    }
                }
                if isCurrent {
                    EqualizerGlyph(color: tint, isAnimating: isPlaying)
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.xs)
            .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
            .contentShape(Rectangle())
            .background(
                RoundedRectangle(cornerRadius: Radius.m)
                    .fill(isCurrent ? tint.opacity(ChapterRow.currentTintOpacity) : .clear)
            )
        }
        .buttonStyle(.plain)
        .modifier(PartSpokenLabel(part: part, remainingMs: isCurrent ? remainingMs : nil, leaves: leaves))
        .accessibilityAddTraits(isCurrent ? [.isHeader, .isSelected] : .isHeader)
    }
}

/// "Play from Part Two, 10 chapters, 4 hours", or "Part Two, now playing, 8 minutes left". The time left is read here,
/// so a progress tick redraws the name alone.
private struct PartSpokenLabel: ViewModifier {
    let part: BookPartHeader
    let remainingMs: (() -> Int64)?
    let leaves: String?

    func body(content: Content) -> some View {
        let plays = remainingMs.map {
            ChapterRow.spokenLabel(number: nil, title: part.title, durationMs: part.durationMs, remainingMs: $0())
        }
        content.accessibilityLabel(PartLine.leaving(leaves, plays: plays ?? part.spokenName))
    }
}
