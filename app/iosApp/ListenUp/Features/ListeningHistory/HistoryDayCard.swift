import SwiftUI

/// One day's card: its sittings, then its plays of under a minute folded into one line.
struct HistoryDayCard: View {
    let day: ListenedDay
    let clock: HistoryClock
    let isOneBook: Bool
    let openId: String?
    @Binding var isUnfolded: Bool
    let onPress: (Sitting) -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(day.sittings) { sitting in
                if sitting.id != day.sittings.first?.id { separator }
                SittingRow(
                    sitting: sitting,
                    clock: clock,
                    isOneBook: isOneBook,
                    isOpen: sitting.id == openId,
                    onPress: { onPress(sitting) }
                )
            }
            if !day.brief.isEmpty {
                if !day.sittings.isEmpty { separator }
                BriefPlaysLine(count: day.brief.count, isUnfolded: $isUnfolded)
                if isUnfolded {
                    ForEach(day.brief) { sitting in
                        BriefPlayRow(
                            sitting: sitting,
                            clock: clock,
                            isOneBook: isOneBook,
                            isOpen: sitting.id == openId,
                            onPress: { onPress(sitting) }
                        )
                    }
                }
            }
        }
        .background(Color.luSurface2)
        .clipShape(RoundedRectangle(cornerRadius: Radius.xxl))
    }

    /// Under the text, past the cover, as a list draws it.
    private var separator: some View {
        Divider().padding(.leading, isOneBook ? Spacing.m : HistoryRowMetrics.textInset)
    }
}

extension ListenedDay {
    /// Any sitting of the day: a day always holds one, if only a brief play.
    var anySitting: Sitting? { sittings.first ?? brief.first }
}

enum HistoryRowMetrics {
    static let cover: CGFloat = 54
    static let briefCover: CGFloat = 34
    /// Where a row's text begins: the margin, the cover, and the gap after it.
    static let textInset: CGFloat = Spacing.m + cover + Spacing.s
}

/// One sitting: the book and how long, when and how, and from where to where. A book that is gone has only its time,
/// and nothing to open.
struct SittingRow: View {
    let sitting: Sitting
    let clock: HistoryClock
    let isOneBook: Bool
    let isOpen: Bool
    let onPress: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if sitting.book.library == nil {
            layout.accessibilityElement(children: .combine)
        } else {
            Button(action: onPress) { layout }
                .buttonStyle(HistoryRowButtonStyle(isOpen: isOpen))
                .accessibilityLabel(SpokenHistory.open(sitting, clock: clock))
                .accessibilityValue(HistoryText.circumstances(sitting).joined(separator: ", "))
                .accessibilityAddTraits(isOpen ? .isSelected : [])
        }
    }

    private var isLargeText: Bool { dynamicTypeSize.isAccessibilitySize }

    private var layout: some View {
        // Beside the cover, or everything under it once the text needs the width.
        let arrangement = isLargeText
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.xs))
            : AnyLayout(HStackLayout(alignment: .center, spacing: Spacing.s))
        return arrangement {
            if !isOneBook { HistoryCover(book: sitting.book, size: HistoryRowMetrics.cover) }
            facts
        }
        .padding(.horizontal, Spacing.m)
        .padding(.vertical, Spacing.s)
        .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
        .contentShape(Rectangle())
    }

    private var facts: some View {
        VStack(alignment: .leading, spacing: 2) {
            headline
            if let when { Text(when).font(.subheadline).foregroundStyle(.secondary) }
            if let places { Text(places).font(.subheadline).foregroundStyle(.secondary) }
            if isOneBook, let how { Text(how).font(.subheadline).foregroundStyle(.secondary) }
        }
        .monospacedDigit()
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private var headline: some View {
        let title = Text(isOneBook ? time : HistoryText.title(sitting.book))
            .foregroundStyle(sitting.book.library == nil ? Color.secondary : Color.primary)
        let length = Text(HistoryText.length(sitting.listenedMs)).foregroundStyle(.secondary)
        if isLargeText {
            title
            length
        } else {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                title.lineLimit(2)
                Spacer(minLength: 0)
                length.layoutPriority(1)
            }
        }
    }

    // MARK: - Words

    private var time: String { keptWhole(clock.range(sitting.startedAtMs, sitting.endedAtMs)) }

    /// "9:41–10:38 PM · 1.5× · on iPad"; one book's list gives the time its title instead.
    private var when: String? {
        guard !isOneBook else { return nil }
        return ([time] + (sitting.book.library == nil ? [] : HistoryText.circumstances(sitting)))
            .joined(separator: HistoryText.separator)
    }

    private var how: String? {
        let circumstances = HistoryText.circumstances(sitting)
        return circumstances.isEmpty ? nil : circumstances.joined(separator: HistoryText.separator)
    }

    /// "Ch 12 · 4:02 → Ch 14 · 0:31", which breaks only after the arrow.
    private var places: String? {
        guard sitting.book.library != nil else { return nil }
        guard !isLargeText else { return HistoryText.places(sitting) }
        return HistoryText.unbroken(HistoryText.places(sitting))
            .replacingOccurrences(of: "→\u{00A0}", with: "→ ")
    }

    /// In one piece, except at the accessibility sizes, where one piece can be wider than the screen.
    private func keptWhole(_ text: String) -> String { isLargeText ? text : HistoryText.unbroken(text) }
}

/// "3 brief plays", which unfolds them.
private struct BriefPlaysLine: View {
    let count: Int
    @Binding var isUnfolded: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button {
            withAnimation(reduceMotion ? nil : .snappy) { isUnfolded.toggle() }
        } label: {
            HStack(spacing: Spacing.xs) {
                Text(HistoryText.briefPlays(count))
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                Image(systemName: "chevron.down")
                    .font(.footnote.weight(.semibold))
                    .rotationEffect(.degrees(isUnfolded ? 180 : 0))
                    .accessibilityHidden(true)
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.xs)
            .frame(maxWidth: .infinity, minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(HistoryRowButtonStyle(isOpen: false))
        .accessibilityValue(String(localized: isUnfolded ? "common.expanded" : "common.collapsed"))
    }
}

/// A play of under a minute: a small cover, the title, "8:58 PM · 14s".
private struct BriefPlayRow: View {
    let sitting: Sitting
    let clock: HistoryClock
    let isOneBook: Bool
    let isOpen: Bool
    let onPress: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if sitting.book.library == nil {
            layout.accessibilityElement(children: .combine)
        } else {
            Button(action: onPress) { layout }
                .buttonStyle(HistoryRowButtonStyle(isOpen: isOpen))
                .accessibilityLabel(SpokenHistory.openBrief(sitting, clock: clock))
                .accessibilityAddTraits(isOpen ? .isSelected : [])
        }
    }

    private var layout: some View {
        HStack(spacing: Spacing.s) {
            if !isOneBook, !dynamicTypeSize.isAccessibilitySize {
                HistoryCover(book: sitting.book, size: HistoryRowMetrics.briefCover)
                    .frame(width: HistoryRowMetrics.cover)
            }
            VStack(alignment: .leading, spacing: 1) {
                if !isOneBook { Text(HistoryText.title(sitting.book)).foregroundStyle(.primary) }
                Text([clock.time(sitting.startedAtMs), HistoryText.length(sitting.listenedMs)]
                    .joined(separator: HistoryText.separator))
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
            }
            .font(.subheadline)
            .multilineTextAlignment(.leading)
        }
        .padding(.horizontal, Spacing.m)
        .padding(.vertical, Spacing.xs)
        .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
        .contentShape(Rectangle())
    }
}

/// A row's cover, or a grey tile for a book that is gone. Decorative: the row says the title.
struct HistoryCover: View {
    let book: SittingBook
    let size: CGFloat

    var body: some View {
        Group {
            if let book = book.library {
                BookCoverImage(bookId: book.bookId, coverPath: book.coverPath, coverHash: book.coverHash)
            } else {
                Color.luFill.overlay {
                    Image(systemName: "book.closed")
                        .foregroundStyle(.secondary)
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: size > HistoryRowMetrics.briefCover ? Radius.m : Radius.s))
        .accessibilityHidden(true)
    }
}

/// A row in a card: filled while pressed or open, as a list fills its selection.
struct HistoryRowButtonStyle: ButtonStyle {
    let isOpen: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed || isOpen ? Color.luFill : Color.clear)
            .hoverEffect(.highlight)
    }
}
