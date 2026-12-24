import SwiftUI

/// The last seven days of listening as bars, today on the right. A day with listening is a link to that day in the
/// listening history; a day without is a short grey stub that opens nothing.
///
/// Built from views rather than Swift Charts, whose marks can't be links: each day takes a full-height column of the
/// card, so the target is the column and not a bar a few points tall (HIG, Accessibility: 44 by 44 points).
struct DailyListeningChart: View {
    let days: [DayBar]
    let maxDaySeconds: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// The tallest bar's height.
    private static let plotHeight: CGFloat = 120

    /// Oldest day first so the chart reads left-to-right with today on the right.
    private var orderedDays: [DayBar] {
        days.sorted { $0.dayOffset > $1.dayOffset }
    }

    /// The top of the scale. Taken from the tallest bar as well as `maxDaySeconds`, so no bar can outgrow the plot if
    /// the two ever disagree. Never zero, so an all-empty week still draws a clean baseline.
    private var topSeconds: Int {
        max(maxDaySeconds, days.map(\.seconds).max() ?? 0, 1)
    }

    var body: some View {
        // No gap between the columns: together they fill the card, and each stays wide enough to press.
        HStack(alignment: .bottom, spacing: 0) {
            ForEach(orderedDays) { day in
                if day.seconds > 0 {
                    NavigationLink(value: ListeningHistoryDestination(openAt: day.date)) { column(day) }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Self.spokenLabel(for: day))
                } else {
                    column(day)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(Self.spokenLabel(for: day))
                }
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.5), value: orderedDays)
    }

    private func column(_ day: DayBar) -> some View {
        let isToday = day.dayOffset == 0
        return VStack(spacing: Spacing.xs) {
            bar(day, isToday: isToday)
                .frame(height: Self.plotHeight, alignment: .bottom)
            Text(Self.label(for: day))
                .font(.caption2)
                .fontWeight(isToday ? .bold : .regular)
                .foregroundStyle(isToday ? Color.primary : Color.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                // A seventh of the card holds no larger word; VoiceOver has the day in full.
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        }
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
    }

    @ViewBuilder
    private func bar(_ day: DayBar, isToday: Bool) -> some View {
        if day.seconds > 0 {
            RoundedRectangle(cornerRadius: Radius.xs)
                .fill(Color.listenUpOrange.opacity(isToday ? 1 : 0.32))
                .frame(height: Self.barHeight(seconds: day.seconds, topSeconds: topSeconds))
                .frame(maxWidth: 40)
                .padding(.horizontal, Spacing.xxs)
        } else {
            Capsule()
                .fill(Color.luLabel3)
                .frame(width: 16, height: 4)
        }
    }

    // MARK: - Measures

    /// A bar's height: its share of the plot, and never so little that a day with listening looks empty.
    static func barHeight(seconds: Int, topSeconds: Int) -> CGFloat {
        max(6, plotHeight * CGFloat(seconds) / CGFloat(max(topSeconds, 1)))
    }

    // MARK: - Labels

    /// "Tuesday, 1 hour 46 minutes. Open this day", or "Friday, nothing".
    static func spokenLabel(for day: DayBar) -> String {
        let symbols = Calendar.autoupdatingCurrent.standaloneWeekdaySymbols
        let name = day.dayOffset == 0 ? String(localized: "home.today") : symbols[day.isoDayOfWeek % 7]
        return SpokenHistory.bar(day: name, seconds: day.seconds)
    }

    /// "Today" for the current day, which reads clearest; otherwise the bar's own weekday.
    static func label(for day: DayBar) -> String {
        day.dayOffset == 0 ? String(localized: "home.today") : label(isoDayOfWeek: day.isoDayOfWeek)
    }

    /// ISO weekday (1 = Monday … 7 = Sunday) → the calendar's very short standalone symbol. Foundation's symbols
    /// start at Sunday, so ISO 7 is index 0 and ISO 1 is index 1.
    static func label(isoDayOfWeek: Int) -> String {
        let symbols = Calendar.autoupdatingCurrent.veryShortStandaloneWeekdaySymbols
        return symbols.indices.contains(isoDayOfWeek % 7) ? symbols[isoDayOfWeek % 7] : ""
    }
}

// MARK: - Preview

#Preview("Daily Chart") {
    NavigationStack {
        DailyListeningChart(
            days: [
                DayBar(dayOffset: 6, isoDayOfWeek: 4, seconds: 1_800),
                DayBar(dayOffset: 5, isoDayOfWeek: 5, seconds: 3_600),
                DayBar(dayOffset: 4, isoDayOfWeek: 6, seconds: 0),
                DayBar(dayOffset: 3, isoDayOfWeek: 7, seconds: 5_400),
                DayBar(dayOffset: 2, isoDayOfWeek: 1, seconds: 2_700),
                DayBar(dayOffset: 1, isoDayOfWeek: 2, seconds: 900),
                DayBar(dayOffset: 0, isoDayOfWeek: 3, seconds: 4_200)
            ],
            maxDaySeconds: 5_400
        )
        .padding()
    }
}
