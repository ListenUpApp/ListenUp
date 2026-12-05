import SwiftUI

/// The quiet offline pill under the greeting: the device or the server is out of reach, and downloaded
/// books still play. It explains the dimmed cards below, so it is point-of-need, not an ambient offline state.
struct OfflinePill: View {
    var body: some View {
        Label(String(localized: "home.offline_pill"), systemImage: "icloud.slash")
            .font(.footnote)
            .foregroundStyle(.secondary)
            .padding(.horizontal, Spacing.s)
            .padding(.vertical, Spacing.xxs)
            .background(Color.secondary.opacity(0.12), in: Capsule())
            .accessibilityAddTraits(.updatesFrequently)
            .onAppear { VoiceOverAnnouncement.post(String(localized: "home.offline_pill")) }
    }
}

/// Home's notice under the greeting while something is out of reach. When the only thing in the way is Local
/// Network privacy, the connect screen's `LocalNetworkNotice` takes the pill's place: someone already signed in never
/// sees that screen again, and the pill alone would leave a LAN-only listener with no idea what to fix.
struct HomeOfflineNotice: View {
    let connectivity: HomeConnectivityState

    private var localNetworkMessage: String {
        String(localized: "error.server_connect_local_network_permission_denied")
    }

    var body: some View {
        if connectivity == .localNetworkBlocked {
            LocalNetworkNotice()
                .onAppear { VoiceOverAnnouncement.post(localNetworkMessage) }
        } else {
            OfflinePill()
        }
    }
}

/// Continue Listening could not load: one line with **Try again**, in the slot's position. Replaces the
/// banner; the wrapper's inline error still posts the VoiceOver announcement.
struct ContinueListeningFailedLine: View {
    let onRetry: () -> Void

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.xs) { contents }
            VStack(alignment: .leading, spacing: 4) { contents }
        }
    }

    @ViewBuilder
    private var contents: some View {
        Text(String(localized: "home.couldnt_load_listening"))
            .font(.subheadline)
            .foregroundStyle(.secondary)
        Button(String(localized: "common.try_again"), action: onRetry)
            .frame(minHeight: 44)
    }
}

/// Home could not load at all: the greeting stays in the subtitle, and the slot's place says so with
/// **Try again**.
struct HomeErrorCard: View {
    let onRetry: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(String(localized: "home.couldnt_load"))
                .font(.body)
            Button(action: onRetry) {
                Label(String(localized: "common.try_again"), systemImage: "arrow.clockwise")
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            BookDetailHeroTone.color(for: colorScheme),
            in: RoundedRectangle(cornerRadius: Radius.xl, style: .continuous)
        )
    }
}
