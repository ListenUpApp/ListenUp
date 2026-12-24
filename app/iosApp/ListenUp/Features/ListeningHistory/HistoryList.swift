import SwiftUI

/// The days, newest first, each month but the current one under its name, which stays in view as its days scroll by.
///
/// A lazy stack rather than an inset-grouped `List`: a list has one level of section, so it could not keep the month
/// pinned above the days' own headings.
struct HistoryList: View {
    let history: HistoryContent
    let isOneBook: Bool
    /// The sitting that is open, or nil.
    let openId: String?
    let onPress: (Sitting) -> Void

    /// The days whose brief plays are shown. Kept here: a lazy row's own state is lost once it scrolls away.
    @State private var unfolded: Set<String> = []
    @State private var hasLanded = false
    @AccessibilityFocusState private var focusedDay: String?

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0, pinnedViews: [.sectionHeaders]) {
                    if isOneBook { summary }
                    ForEach(history.months) { month in
                        Section {
                            ForEach(month.rows) { row($0) }
                        } header: {
                            if month.isHeaded { HistoryMonthHeader(title: history.clock.month("\(month.id)-01")) }
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.bottom, Spacing.xl)
                .readableWidth(HistoryLayout.maximumListWidth)
            }
            .task { await land(proxy) }
        }
    }

    /// "The Long Orbit · 14 sittings · 7h 55m".
    private var summary: some View {
        let title = history.months.isEmpty ? nil : history.days[0].anySitting?.book.library?.title
        let facts = [title, HistoryText.totals(history.totals)].compactMap { $0 }
        return Text(facts.joined(separator: HistoryText.separator))
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .padding(.top, Spacing.xxs)
    }

    @ViewBuilder
    private func row(_ row: HistoryListRow) -> some View {
        switch row {
        case .heading(let slot):
            HistoryDayHeading(title: history.clock.day(slot.date), listenedMs: history.days[slot.index].listenedMs)
                .accessibilityFocused($focusedDay, equals: slot.date)
        case .card(let slot):
            HistoryDayCard(
                day: history.days[slot.index],
                clock: history.clock,
                isOneBook: isOneBook,
                openId: openId,
                isUnfolded: Binding(
                    get: { unfolded.contains(slot.date) },
                    set: { setUnfolded(slot.date, $0) }
                ),
                onPress: onPress
            )
        }
    }

    private func setUnfolded(_ date: String, _ isUnfolded: Bool) {
        if isUnfolded {
            unfolded.insert(date)
        } else {
            unfolded.remove(date)
        }
    }

    /// Brings the day that was asked for to the top, once, with VoiceOver on its heading. It jumps: an animated scroll
    /// would lay out every day on the way.
    private func land(_ proxy: ScrollViewProxy) async {
        guard !hasLanded, let day = history.openDay else { return }
        hasLanded = true
        // Clear of the month's pinned name, which only the current month goes without.
        let isUnderMonth = day.prefix(7) != history.clock.today.prefix(7)
        let anchor = UnitPoint(x: 0.5, y: isUnderMonth ? 0.1 : 0)
        proxy.scrollTo(HistoryListRow.headingID(day), anchor: anchor)
        // The first jump lands by estimated heights; the days around the target are real now.
        try? await Task.sleep(for: .milliseconds(100))
        proxy.scrollTo(HistoryListRow.headingID(day), anchor: anchor)
        focusedDay = day
    }
}

/// "November 2026", opaque so the days pass under it.
private struct HistoryMonthHeader: View {
    let title: String

    var body: some View {
        Text(title)
            .font(.title2.bold())
            .accessibilityAddTraits(.isHeader)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, Spacing.m)
            .padding(.bottom, Spacing.xxs)
            .background(Color.luSurface)
    }
}

/// "Today", and what the day adds up to: beside it, or below where the text is too large for one line.
private struct HistoryDayHeading: View {
    let title: String
    let listenedMs: Int64

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                name
                Spacer(minLength: 0)
                total
            }
            VStack(alignment: .leading, spacing: 2) {
                name
                total
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .font(.subheadline)
        .foregroundStyle(.secondary)
        .padding(.horizontal, Spacing.m)
        .padding(.top, Spacing.l)
        .padding(.bottom, Spacing.xs)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(title), \(SpokenHistory.length(listenedMs))")
        .accessibilityAddTraits(.isHeader)
    }

    private var name: some View { Text(title).fontWeight(.semibold) }

    private var total: some View { Text(HistoryText.length(listenedMs)).monospacedDigit() }
}
