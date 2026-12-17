import Charts
import SwiftUI

/// A 7-day bar chart of daily listening time, drawn with native Swift Charts.
///
/// One coral bar per `DayBar`, ordered oldest-to-newest left-to-right so today sits on the right.
/// The y-axis scales to `maxDaySeconds`; when every day is zero the chart renders a flat baseline
/// rather than dividing by zero. Bar entry animates, gated under Reduce Motion. Each bar carries its
/// own accessibility label so VoiceOver reads the day and a human duration.
struct DailyListeningChart: View {
    let days: [DayBar]
    let maxDaySeconds: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Oldest day first so the chart reads left-to-right with today on the right.
    private var orderedDays: [DayBar] {
        days.sorted { $0.dayOffset > $1.dayOffset }
    }

    /// Upper bound for the y-scale. Derived from the tallest bar as well as `maxDaySeconds` so the
    /// domain can never under-report the data — if the two ever desync, a bar that exceeded the
    /// domain top would paint above the plot and into the streak pill above it. Never zero, so an
    /// all-empty week still draws a clean baseline.
    private var yMax: Int {
        max(maxDaySeconds, days.map(\.seconds).max() ?? 0, 1)
    }

    var body: some View {
        Chart(orderedDays) { day in
            // Plotted by offset, labelled by weekday: very short weekday symbols repeat ("T" for Tuesday and
            // Thursday), and two bars sharing an x value would stack into one.
            BarMark(
                x: .value("Day", String(day.dayOffset)),
                y: .value("Seconds", day.seconds)
            )
            .foregroundStyle(Color.listenUpOrange)
            .cornerRadius(Radius.s)
            .accessibilityLabel(Self.label(for: day))
            .accessibilityValue(DurationFormatting.accessibleHoursMinutes(seconds: day.seconds))
        }
        .chartYScale(domain: 0 ... yMax)
        .chartYAxis(.hidden)
        .chartXAxis {
            AxisMarks { value in
                AxisValueLabel {
                    if let day = value.as(String.self).flatMap(dayBar(id:)) {
                        Text(Self.label(for: day))
                    }
                }
                .font(.caption2)
                .foregroundStyle(.secondary)
            }
        }
        // Give the chart a deterministic footprint (plot + x-axis labels), then clip to it. The
        // frame alone bounds layout but not drawing — Swift Charts still paints marks outside their
        // frame — so a bar mapping above the plot top would bleed upward into the streak pill
        // sitting just above it in the stats card. `.clipped()` is the backstop; the self-derived
        // `yMax` is the primary guard so a bar never maps above the plot in the first place.
        .frame(height: 150)
        .clipped()
        .animation(reduceMotion ? nil : .easeOut(duration: 0.5), value: orderedDays)
    }

    // MARK: - Labels

    private func dayBar(id: String) -> DayBar? {
        days.first { String($0.dayOffset) == id }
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
