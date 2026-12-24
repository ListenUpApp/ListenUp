import SwiftUI

/// Home's "Your Last 7 Days" card: the week's total, the gold streak chip when a streak is live, the chart whose
/// bars open their day in the listening history, the top genres with their share, and a footer with the best streak and
/// the History and Leaderboard links. The card is pure — it renders whatever `StatsPhase` it's handed. Loading is a
/// shimmer the size of the data, a new listener gets a one-line dashed invitation (never a zero chart), and an error
/// offers Try Again.
struct HomeStatsCard: View {
    let statsPhase: StatsPhase
    /// The footer's Leaderboard link: Discover's board, on Week.
    var onOpenLeaderboard: () -> Void = {}
    /// Try Again after an error: `HomeStatsViewModel.refresh()`.
    var onRetry: () -> Void = {}

    var body: some View {
        if case .empty = statsPhase {
            emptyNote
                .padding(Spacing.m)
                .frame(maxWidth: .infinity, alignment: .leading)
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.xl)
                        .strokeBorder(Color.luSeparator, style: StrokeStyle(lineWidth: 1, dash: [4]))
                }
        } else {
            VStack(alignment: .leading, spacing: 16) {
                content
            }
            .padding(Spacing.m)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.xl))
            .overlay {
                RoundedRectangle(cornerRadius: Radius.xl)
                    .strokeBorder(Color.luSeparator, lineWidth: 0.5)
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        switch statsPhase {
        case .loading:
            placeholder
        case .empty:
            emptyNote
        case .data(let data):
            dataContent(data)
        case .error:
            errorNote
        }
    }

    // MARK: - Data

    private func dataContent(_ data: HomeStatsData) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "home.your_last_7_days_ios"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityAddTraits(.isHeader)
                    Text(data.listenTimeLabel)
                        .font(.largeTitle.bold())
                        .lineLimit(1)
                }
                Spacer(minLength: Spacing.xs)
                if let days = data.streakChipDays { StreakChip(days: days) }
            }
            DailyListeningChart(days: data.days, maxDaySeconds: data.maxDaySeconds)
            if data.hasGenreData {
                Divider()
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    Text(String(localized: "home.top_genres"))
                        .font(.subheadline.weight(.semibold))
                    GenreBreakdownBars(genres: data.genres)
                }
            }
            Divider()
            footer(bestStreakDays: data.bestStreakDays)
        }
    }

    /// On one line where it fits; the streak above the links, then everything stacked, as the text grows.
    private func footer(bestStreakDays: Int?) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.m) {
                bestStreak(days: bestStreakDays)
                Spacer(minLength: 0)
                historyLink
                leaderboardLink
            }
            VStack(alignment: .leading, spacing: 0) {
                bestStreak(days: bestStreakDays)
                HStack(spacing: Spacing.xl) {
                    historyLink
                    leaderboardLink
                }
            }
            VStack(alignment: .leading, spacing: 0) {
                bestStreak(days: bestStreakDays)
                historyLink
                leaderboardLink
            }
        }
    }

    @ViewBuilder
    private func bestStreak(days: Int?) -> some View {
        if let days {
            Text(HomeStatsText.bestStreak(days: days))
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private var historyLink: some View {
        NavigationLink(value: ListeningHistoryDestination()) {
            footerLabel(String(localized: "history.link"))
        }
        .foregroundStyle(Color.luTintInk)
    }

    private var leaderboardLink: some View {
        Button(action: onOpenLeaderboard) { footerLabel(String(localized: "home.leaderboard")) }
            .foregroundStyle(Color.luTintInk)
    }

    private func footerLabel(_ title: String) -> some View {
        HStack(spacing: 4) {
            Text(title)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .accessibilityHidden(true)
        }
        .frame(minHeight: TapTarget.minimum)
        .contentShape(Rectangle())
    }

    // MARK: - Other phases

    private var placeholder: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            heading
            RoundedRectangle(cornerRadius: Radius.m, style: .continuous)
                .fill(Color.gray.opacity(0.2))
                .frame(height: 160)
                .shimmer()
                .accessibilityLabel(String(localized: "common.loading"))
        }
    }

    private var heading: some View {
        Text(String(localized: "home.your_last_7_days_ios"))
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .accessibilityAddTraits(.isHeader)
    }

    private var emptyNote: some View {
        VStack(alignment: .leading, spacing: 4) {
            heading
            Text(String(localized: "home.stats_invitation_body"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var errorNote: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            heading
            Text(String(localized: "home.couldnt_load_stats"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            Button(action: onRetry) {
                Label(String(localized: "common.try_again"), systemImage: "arrow.clockwise")
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The gold streak chip, read as its words.
private struct StreakChip: View {
    let days: Int

    var body: some View {
        Label(HomeStatsText.streakChip(days: days), systemImage: "flame.fill")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.luStreakInk)
            .padding(.horizontal, Spacing.s)
            .frame(minHeight: 32)
            .background(Color.luStreakFill, in: Capsule())
    }
}

// MARK: - Preview

extension HomeStatsData {
    /// Memberwise initializer for previews — `HomeStatsObserver` defines only `init(from:)`,
    /// which suppresses the synthesized one, so previews need an explicit way to build samples.
    init(
        listenTimeLabel: String,
        days: [DayBar],
        maxDaySeconds: Int,
        genres: [GenreBar],
        hasGenreData: Bool,
        streakChipDays: Int? = nil,
        bestStreakDays: Int? = nil
    ) {
        self.listenTimeLabel = listenTimeLabel
        self.days = days
        self.maxDaySeconds = maxDaySeconds
        self.genres = genres
        self.hasGenreData = hasGenreData
        self.streakChipDays = streakChipDays
        self.bestStreakDays = bestStreakDays
    }
}

#Preview("Stats Card") {
    let sample = HomeStatsData(
        listenTimeLabel: "8h 12m",
        days: [
            DayBar(dayOffset: 6, isoDayOfWeek: 4, seconds: 1_800),
            DayBar(dayOffset: 5, isoDayOfWeek: 5, seconds: 3_600),
            DayBar(dayOffset: 4, isoDayOfWeek: 6, seconds: 0),
            DayBar(dayOffset: 3, isoDayOfWeek: 7, seconds: 5_400),
            DayBar(dayOffset: 2, isoDayOfWeek: 1, seconds: 2_700),
            DayBar(dayOffset: 1, isoDayOfWeek: 2, seconds: 900),
            DayBar(dayOffset: 0, isoDayOfWeek: 3, seconds: 4_200)
        ],
        maxDaySeconds: 5_400,
        genres: [
            GenreBar(name: "Fantasy", seconds: 18_000, percent: 58),
            GenreBar(name: "Science Fiction", seconds: 9_000, percent: 29),
            GenreBar(name: "History", seconds: 3_600, percent: 11)
        ],
        hasGenreData: true,
        streakChipDays: 7,
        bestStreakDays: 14
    )

    return NavigationStack {
        ScrollView {
            VStack(spacing: 16) {
                HomeStatsCard(statsPhase: .data(sample))
                HomeStatsCard(statsPhase: .loading)
                HomeStatsCard(statsPhase: .empty)
                HomeStatsCard(statsPhase: .error)
            }
            .padding()
        }
    }
}
