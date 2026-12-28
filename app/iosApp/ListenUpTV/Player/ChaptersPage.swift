import SwiftUI

/// One line of a list of chapters.
struct ChapterLineValue: Identifiable, Equatable {
    let id: String
    /// The number it is shown with, or nil for one that has none.
    let number: Int?
    let title: String
    let durationMs: Int64
    let startMs: Int64
    /// What begins over it: a book, or a part of one.
    var headings: [String] = []
    var isInPart = false

    var name: String { number.map { "\($0). \(title)" } ?? title }
}

/// Every chapter, open on the one they are in, with the two before it in sight.
struct ChapterList: View {
    let lines: [ChapterLineValue]
    let currentId: String?
    /// What is left of the current one, while it plays.
    let left: String?
    let isPlaying: Bool
    var onFocus: (ChapterLineValue?) -> Void = { _ in }
    let onChoose: (ChapterLineValue) -> Void

    @FocusState private var focused: String?

    var body: some View {
        ScrollViewReader { list in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    ForEach(lines) { line in
                        ForEach(line.headings, id: \.self) { heading in
                            Text(heading)
                                .font(.headline)
                                .foregroundStyle(.secondary)
                                .padding(.top, Spacing.xl)
                                .padding(.leading, Spacing.xxl)
                                .accessibilityAddTraits(.isHeader)
                        }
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

    private func row(_ line: ChapterLineValue) -> some View {
        let isCurrent = line.id == currentId
        return Button { onChoose(line) } label: {
            HStack(spacing: Spacing.m) {
                if isCurrent, left != nil {
                    PlayingBars(isPlaying: isPlaying)
                        .foregroundStyle(focused == line.id ? .black : Color(.brandCoral))
                }
                Text(line.name).lineLimit(2).multilineTextAlignment(.leading)
                Spacer(minLength: 40)
                Text((isCurrent ? left : nil) ?? DurationFormatting.clock(ms: line.durationMs))
                    .monospacedDigit()
                    .opacity(0.7)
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
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
        .id(line.id)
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
            if let number = observer.chapterNumber {
                Text(String(localized: .tvPlaceOfAll(Int32(number), Int32(observer.totalChapters))))
                    .foregroundStyle(.secondary)
            }
            if let note = leaving {
                Text(note).font(.callout)
            }
        } list: {
            ChapterList(
                lines: lines, currentId: String(observer.chapterIndex),
                left: String(localized: .bookTimeLeft(
                    DurationFormatting.clock(ms: observer.progress.chapterRemainingMs)
                )),
                isPlaying: observer.isPlaying, onFocus: { inFocus = $0 }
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
        return observer.chapterRows.map { row in
            ChapterLineValue(
                id: row.id, number: row.number, title: row.title, durationMs: row.durationMs, startMs: row.startMs,
                headings: heading(at: row.index, part: part, places: places),
                isInPart: places?.contains(row.index) ?? false
            )
        }
    }

    private func heading(at index: Int, part: PartValue?, places: ClosedRange<Int>?) -> [String] {
        guard let part, let places else { return [] }
        return switch index {
        case places.lowerBound: [part.name]
        case 0: [String(localized: "part.before")]
        case places.upperBound + 1: [String(localized: "part.after")]
        default: []
        }
    }

    /// Said before a chapter outside the part is chosen: that plays the book, with a way back if there can be one.
    private var leaving: String? {
        guard case .playing(let part, let canComeBack) = player.part, let inFocus, !part.holds(inFocus.startMs)
        else { return nil }
        return String(localized: canComeBack ? .partLeaves(part.name) : .partLeavesForGood(part.name))
    }
}
