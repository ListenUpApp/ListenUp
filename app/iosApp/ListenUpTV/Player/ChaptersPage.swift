import SwiftUI

/// One line of a list of chapters.
struct ChapterLineValue: Identifiable, Equatable {
    let id: String
    /// The number it is shown with, or nil for one that has none.
    let number: Int?
    let title: String
    let durationMs: Int64
    let startMs: Int64
    /// What begins with it: a book, and a part of one. A part with a merged track is this line.
    var book: String?
    var part: BookPartHeader?
    /// What stands over it because of the reading order that plays: its story's name, or that the rest is before or after.
    var note: String?
    var isInPart = false
    /// The part that playing it leaves, for VoiceOver to say.
    var leaves: String?

    var name: String { number.map { "\($0). \(title)" } ?? title }

    /// The part whose own track this line plays.
    var ownPart: BookPartHeader? { part?.mergedIndex == nil ? nil : part }
}

/// Where a chapter is: in which book and part, and which of the book's it is.
struct ChapterPlace: Equatable {
    var book: String?
    var part: String?
    let number: Int?
    /// How many numbered chapters its book has, as the numbers start again with each.
    let total: Int

    init?(of id: String, in lines: [ChapterLineValue]) {
        guard let here = lines.firstIndex(where: { $0.id == id }) else { return nil }
        let first = lines[...here].lastIndex { $0.book != nil } ?? 0
        let next = lines[(here + 1)...].firstIndex { $0.book != nil } ?? lines.endIndex
        book = lines[first].book
        part = lines[first...here].last { $0.part != nil }?.part?.title
        number = lines[here].number
        total = lines[first..<next].count { $0.number != nil }
    }
}

struct ChapterPlaceView: View {
    let place: ChapterPlace

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            ForEach([place.book, place.part].compactMap { $0 }, id: \.self) { Text($0).lineLimit(2) }
            if let number = place.number {
                Text(String(localized: .tvPlaceOfAll(Int32(number), Int32(place.total)))).foregroundStyle(.secondary)
            }
        }
    }
}

/// Every chapter, open on the one they are in, with the two before it in sight.
struct ChapterList: View {
    let lines: [ChapterLineValue]
    let currentId: String?
    /// What is left of the current one, while it plays.
    let left: String?
    let isPlaying: Bool
    /// The book or its part has ended: the one they are in is where it stopped, and plays no more.
    var isOver = false
    var onFocus: (ChapterLineValue?) -> Void = { _ in }
    let onChoose: (ChapterLineValue) -> Void

    @FocusState private var focused: String?

    var body: some View {
        ScrollViewReader { list in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    ForEach(lines) { line in
                        headings(over: line)
                        row(line)
                    }
                }
                .padding(.vertical, Spacing.xxl)
                .padding(.horizontal, Spacing.xxl)
            }
            .scrollClipDisabled()
            .defaultFocus($focused, currentId)
            .onAppear {
                guard let currentId, let index = lines.firstIndex(where: { $0.id == currentId }) else { return }
                list.scrollTo(lines[max(0, index - 2)].id, anchor: .top)
                focused = currentId
            }
        }
        .onChange(of: focused) { onFocus(lines.first { $0.id == focused }) }
    }

    /// The remote passes over them: only a part's own track can be chosen, and that is a row.
    @ViewBuilder
    private func headings(over line: ChapterLineValue) -> some View {
        let isFirst = line.id == lines.first?.id
        if let note = line.note {
            Text(note)
                .font(.headline)
                .foregroundStyle(.secondary)
                .padding(.top, Spacing.xl)
                .padding(.leading, Self.textInset)
                .accessibilityAddTraits(.isHeader)
        }
        if let book = line.book {
            Text(book)
                .font(.title2.bold())
                .lineLimit(2)
                .padding(.top, isFirst ? 0 : Spacing.xxl)
                .padding(.bottom, Spacing.xs)
                .padding(.leading, Self.textInset)
                .accessibilityAddTraits(.isHeader)
        }
        if let part = line.part, line.ownPart == nil {
            PartWords(part: part)
                .padding(.top, isFirst || line.book != nil ? 0 : Spacing.xl)
                .padding(.bottom, Spacing.xs)
                .padding(.leading, Self.textInset)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(part.spokenName)
                .accessibilityAddTraits(.isHeader)
        }
    }

    /// Level with the names in the rows.
    private static let textInset = Spacing.m

    private func row(_ line: ChapterLineValue) -> some View {
        let isCurrent = line.id == currentId
        return Button { onChoose(line) } label: {
            HStack(spacing: Spacing.m) {
                if isCurrent, left != nil {
                    PlayingBars(isPlaying: isPlaying)
                        .foregroundStyle(focused == line.id ? .black : Color(.brandCoral))
                }
                if let part = line.ownPart {
                    PartWords(part: part, plays: !isCurrent || left == nil)
                } else {
                    // Never cut: two long titles may differ in their last words alone.
                    Text(line.name).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 40)
                if let words = time(of: line, isCurrent: isCurrent) {
                    Text(words).monospacedDigit().opacity(0.7)
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.s)
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
        .focused($focused, equals: line.id)
        .overlay(alignment: .leading) {
            if line.isInPart {
                Rectangle().fill(Color(.brandCoral)).frame(width: 5).offset(x: -Spacing.m)
            }
        }
        .accessibilityLabel(spokenName(of: line, isCurrent: isCurrent))
        .accessibilityAddTraits(isCurrent && !isOver ? .isSelected : [])
        .accessibilityAddTraits(line.ownPart == nil ? [] : .isHeader)
        .id(line.id)
    }

    /// What is left of the one that plays, or how long it is. A part says its own length under its name.
    private func time(of line: ChapterLineValue, isCurrent: Bool) -> String? {
        if isCurrent, let left { return left }
        return line.ownPart == nil ? DurationFormatting.clock(ms: line.durationMs) : nil
    }

    private func spokenName(of line: ChapterLineValue, isCurrent: Bool) -> String {
        let plays = [line.ownPart?.spokenName ?? line.name, time(of: line, isCurrent: isCurrent)]
            .compactMap { $0 }.joined(separator: ", ")
        return PartLine.leaving(line.leaves, plays: plays)
    }
}

/// A part's name, with a mark when choosing it plays the part's own track, and how much is in it.
private struct PartWords: View {
    let part: BookPartHeader
    var plays = false

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: Spacing.s) {
                Text(part.title).font(.headline.bold()).lineLimit(2).multilineTextAlignment(.leading)
                if plays { Image(systemName: "play.fill").font(.caption).accessibilityHidden(true) }
            }
            Text(part.summary).font(.caption).opacity(0.7)
        }
    }
}

/// The chapters of the book that plays. The sound goes on.
struct PlayingChaptersPage: View {
    let player: TelevisionPlayer
    let wash: Color

    @Environment(\.dismiss) private var dismiss
    @State private var inFocus: ChapterLineValue?

    private var observer: PlayerObserver { player.observer }

    var body: some View {
        SplitPage(book: observer.loadedBook, title: String(localized: "player.chapters"), wash: wash) {
            if let place = ChapterPlace(of: String(observer.chapterIndex), in: lines) {
                ChapterPlaceView(place: place)
            }
            if let note = leaving {
                Text(note).font(.callout)
            }
        } list: {
            ChapterList(
                lines: lines, currentId: String(observer.chapterIndex),
                // Nothing is left where the book or its part has ended.
                left: observer.snapshot.isFinished ? nil : String(localized: .bookTimeLeft(
                    DurationFormatting.clock(ms: observer.progress.chapterRemainingMs)
                )),
                isPlaying: observer.isPlaying, isOver: observer.snapshot.isFinished, onFocus: { inFocus = $0 }
            ) { line in
                Int(line.id).map(player.goToChapter)
                dismiss()
            }
        }
    }

    /// With the part that plays marked among the others.
    private var lines: [ChapterLineValue] {
        let part = player.part.part
        let places = part?.chapters(in: observer.chapterRows)
        let isPartOver = if case .playing = player.part { false } else { true }
        return observer.chapterRows.enumerated().map { place, row in
            ChapterLineValue(
                id: row.id, number: row.number, title: row.title, durationMs: row.durationMs, startMs: row.startMs,
                book: row.book, part: row.part, note: note(over: row, at: place, part: part, places: places),
                isInPart: places?.contains(place) ?? false,
                leaves: isPartOver || places?.contains(place) != false ? nil : part?.name
            )
        }
    }

    /// Nothing where the book's own headings already say it.
    private func note(
        over row: ChapterRowModel, at place: Int, part: PartValue?, places: ClosedRange<Int>?
    ) -> String? {
        guard let part, let places else { return nil }
        let opens = [row.book, row.part?.title].compactMap { $0 }
        return switch place {
        case places.lowerBound: opens.contains(part.name) ? nil : part.name
        case 0 where opens.isEmpty: String(localized: "part.before")
        case places.upperBound + 1 where opens.isEmpty: String(localized: "part.after")
        default: nil
        }
    }

    /// Said before a chapter outside the part is chosen: that plays the book, with a way back if there can be one.
    private var leaving: String? {
        guard case .playing(let part, let canComeBack) = player.part, let inFocus, !part.holds(inFocus.startMs)
        else { return nil }
        return String(localized: canComeBack ? .partLeaves(part.name) : .partLeavesForGood(part.name))
    }
}
