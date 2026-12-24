import SwiftUI

/// The places in a sitting, in the order they were heard, each with a button to play from it.
struct SittingTimeline: View {
    let moments: [SittingMoment]
    let clock: HistoryClock
    /// Nil for a book that can't be played, whose places have no button.
    let onPlay: ((HistorySpot) -> Void)?

    var body: some View {
        VStack(spacing: 0) {
            ForEach(moments) { moment in
                SittingMomentRow(
                    moment: moment,
                    clock: clock,
                    isFirst: moment.id == moments.first?.id,
                    isLast: moment.id == moments.last?.id,
                    onPlay: onPlay.map { play in { play(moment.spot) } }
                )
            }
        }
        .padding(.leading, Spacing.m)
        .padding(.trailing, Spacing.xs)
        .padding(.vertical, Spacing.xxs)
        .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.xxl))
        .accessibilityElement(children: .contain)
        .accessibilityLabel(String(localized: "history.timeline_a11y"))
    }
}

private struct SittingMomentRow: View {
    let moment: SittingMoment
    let clock: HistoryClock
    let isFirst: Bool
    let isLast: Bool
    let onPlay: (() -> Void)?

    var body: some View {
        HStack(spacing: Spacing.xs) {
            VStack(alignment: .leading, spacing: 1) {
                Text(HistoryText.heading(moment))
                Text(HistoryText.supporting(moment, clock: clock))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .monospacedDigit()
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            if let onPlay {
                Button(action: onPlay) {
                    Image(systemName: "play.fill")
                        .font(.system(size: 13)) // decorative fixed size
                        .foregroundStyle(Color.luTintInk)
                        .frame(width: 32, height: 32)
                        .background(Color.luFill, in: Circle())
                        .frame(width: TapTarget.minimum, height: TapTarget.minimum)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(SpokenHistory.playFrom(moment.spot))
            }
        }
        .padding(.vertical, Spacing.xs)
        .padding(.leading, TimelineRail.width + Spacing.s)
        // Behind the row, so the line takes the row's height, whatever the text needs.
        .background(alignment: .leading) { TimelineRail(isFirst: isFirst, isLast: isLast) }
    }
}

/// The line down the timeline and this moment's dot on it: filled at the two ends, a ring between.
private struct TimelineRail: View {
    static let width: CGFloat = 10

    let isFirst: Bool
    let isLast: Bool

    var body: some View {
        VStack(spacing: 0) {
            line(isHidden: isFirst)
            dot
            line(isHidden: isLast)
        }
        .frame(width: Self.width)
        .accessibilityHidden(true)
    }

    @ViewBuilder
    private var dot: some View {
        if isFirst || isLast {
            Circle().fill(Color.luTint).frame(width: Self.width, height: Self.width)
        } else {
            Circle().strokeBorder(Color.luTint, lineWidth: 2).frame(width: Self.width, height: Self.width)
        }
    }

    private func line(isHidden: Bool) -> some View {
        Rectangle()
            .fill(isHidden ? Color.clear : Color.luSeparator)
            .frame(width: 2)
            .frame(maxHeight: .infinity)
    }
}
