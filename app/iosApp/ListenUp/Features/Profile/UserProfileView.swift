import SwiftUI
import Shared

/// The current user's profile screen.
///
/// Identity (avatar, name, email, tagline) comes from the live `CurrentUserObserver`;
/// the real listening stats (hours listened, books finished, streaks) come from
/// `UserProfileViewModel` via `UserProfileObserver`, as does the "Recently listened" cover strip.
/// An Edit Profile affordance presents the edit sheet; Settings and Downloads are action rows.
struct UserProfileView: View {
    @Environment(CurrentUserObserver.self) private var userObserver
    @Environment(\.dependencies) private var deps

    @State private var statsObserver: UserProfileObserver?
    @Environment(\.presentShellSheet) private var presentShellSheet

    private var user: User? { userObserver.user }

    var body: some View {
        DetailColumnsReader { columns in
            ScrollView {
                content(columns)
                    .padding(.horizontal, DetailColumns.margin)
                    .padding(.top, Spacing.xs)
                    .padding(.bottom, Spacing.xl)
                    .readableWidth(columns == .stacked ? 640 : 1100)
            }
        }
        .background(Color.luSurface)
        .navigationTitle(String(localized: "common.profile"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { presentShellSheet(.editProfile) } label: {
                    Image(systemName: "pencil")
                }
                .accessibilityLabel(Text("profile.edit_profile"))
            }
        }
        .task {
            let observer = statsObserver ?? makeObserver()
            statsObserver = observer
            if let userId = user?.idString { observer.loadProfile(userId: userId) }
        }
        .onChange(of: user?.idString) { _, newId in
            if let newId { statsObserver?.loadProfile(userId: newId) }
        }
    }

    private func makeObserver() -> UserProfileObserver {
        UserProfileObserver(viewModel: deps.createUserProfileViewModel())
    }

    // MARK: - Layout

    /// A wide window places the identity column (sized from the width) beside the actions; a
    /// narrow one stacks them vertically, matching `ProfilePad` / `ProfilePhone`.
    @ViewBuilder private func content(_ columns: DetailColumns) -> some View {
        if case .split(let railWidth) = columns {
            HStack(alignment: .top, spacing: DetailColumns.gutter) {
                VStack(spacing: 22) { header; statStrip; editButton }
                    .frame(width: railWidth)
                VStack(spacing: 22) { recentlyListened; actionsSection }
                    .frame(maxWidth: .infinity, alignment: .top)
            }
        } else {
            VStack(spacing: 22) {
                header
                statStrip
                editButton
                recentlyListened
                actionsSection
                    .padding(.top, Spacing.xs)
            }
        }
    }

    // MARK: - Header

    private var header: some View {
        VStack(spacing: 12) {
            UserAvatarView(user: user, size: 104)

            VStack(spacing: 3) {
                Text(user?.displayName ?? String(localized: "common.loading"))
                    .font(.title.bold())
                    .multilineTextAlignment(.center)

                if let detail = subtitle {
                    Text(detail)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
            }
        }
        .frame(maxWidth: .infinity)
    }

    /// "email · tagline" when both exist, otherwise whichever is present.
    private var subtitle: String? {
        let tagline = user?.tagline.flatMap { $0.isEmpty ? nil : $0 }
        switch (user?.email, tagline) {
        case let (email?, line?): return "\(email) · \(line)"
        case let (email?, nil): return email
        case let (nil, line?): return line
        default: return nil
        }
    }

    // MARK: - Stats

    @ViewBuilder private var statStrip: some View {
        if let stats = statsObserver, stats.phase == .ready {
            StatStrip(stats: [
                .init(value: ProfileStatFormat.listened(totalMs: stats.totalListenTimeMs),
                      label: String(localized: "profile.stat_listened")),
                .init(value: "\(stats.booksFinished)",
                      label: String(localized: "profile.stat_finished")),
                .init(value: "\(stats.currentStreak)",
                      label: String(localized: "profile.stat_day_streak")),
                .init(value: "\(stats.longestStreak)",
                      label: String(localized: "profile.stat_best"))
            ])
            .padding(.vertical, Spacing.m)
            .frame(maxWidth: .infinity)
            .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.l, style: .continuous))
        } else if case .error(let message) = statsObserver?.phase {
            VStack(spacing: Spacing.s) {
                Text(message)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button(String(localized: "common.try_again")) { statsObserver?.refresh() }
            }
            .padding(Spacing.m)
            .frame(maxWidth: .infinity, minHeight: 72)
            .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.l, style: .continuous))
        } else {
            ProgressView()
                .frame(maxWidth: .infinity, minHeight: 72)
                .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.l, style: .continuous))
        }
    }

    // MARK: - Recently listened

    /// The books you recently listened to, each opening its detail; absent until there are any.
    @ViewBuilder private var recentlyListened: some View {
        if let stats = statsObserver, stats.phase == .ready {
            RecentlyListenedStrip(books: stats.recentBooks, isOwnProfile: true)
        }
    }

    // MARK: - Edit button

    private var editButton: some View {
        Button { presentShellSheet(.editProfile) } label: {
            HStack(spacing: 8) {
                Image(systemName: "pencil")
                Text(String(localized: "profile.edit_profile"))
                    .fontWeight(.semibold)
            }
            .foregroundStyle(Color.luTint)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(Color.luFill, in: RoundedRectangle(cornerRadius: Radius.l, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    // MARK: - Actions

    private var actionsSection: some View {
        ProfileActions(isAdmin: userObserver.user?.isAdmin == true)
    }
}

/// The profile's way onward: Settings, Administration for an admin, and Downloads — the same storage
/// screen Settings › Manage storage opens.
struct ProfileActions: View {
    let isAdmin: Bool

    var body: some View {
        VStack(spacing: 0) {
            NavigationLink(value: ListeningHistoryDestination()) {
                actionRow(icon: "clock.arrow.circlepath", title: String(localized: "history.title_ios"))
            }
            .buttonStyle(.plain)

            Divider().padding(.leading, 54)

            NavigationLink(value: SettingsDestination()) {
                actionRow(icon: "gearshape", title: String(localized: "common.settings"))
            }
            .buttonStyle(.plain)

            // Direct entry for admins — Administration is otherwise buried three layers deep
            // (Profile → Settings → Administration).
            if isAdmin {
                Divider().padding(.leading, 54)
                NavigationLink(value: AdminDestination()) {
                    actionRow(
                        icon: "shield.lefthalf.filled",
                        title: String(localized: "common.administration")
                    )
                }
                .buttonStyle(.plain)
            }

            Divider().padding(.leading, 54)

            NavigationLink(value: StorageDestination()) {
                actionRow(icon: "arrow.down.circle", title: String(localized: "common.downloads"))
            }
            .buttonStyle(.plain)
        }
        .background(Color.luSurface2, in: RoundedRectangle(cornerRadius: Radius.l, style: .continuous))
    }

    private func actionRow(icon: String, title: String) -> some View {
        HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.body)
                .foregroundStyle(Color.luTint)
                .frame(width: 24)

            Text(title)
                .foregroundStyle(.primary)

            Spacer()

            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, Spacing.m)
        .frame(minHeight: 52)
        .contentShape(Rectangle())
    }
}

// MARK: - Preview

#Preview {
    NavigationStack {
        UserProfileView()
    }
    .environment(CurrentUserObserver())
}
