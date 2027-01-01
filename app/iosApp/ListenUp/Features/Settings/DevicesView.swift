import SwiftUI
@preconcurrency import Shared

/// The Devices screen — lists the user's active sessions, lets them sign out individual devices
/// (swipe or context menu, confirmed), and offers a single "Sign Out All Other Devices" action.
///
/// Backed by the shared `DevicesViewModel` (via `DevicesObserver`), rendered as a system
/// inset-grouped `List`.
struct DevicesView: View {
    /// The search result that opened the page.
    var arrival: SettingArrival?

    @Environment(\.typeDeviceCode) private var typeDeviceCode
    @Environment(\.approvedDevices) private var approvedDevices
    @State private var showSignOutAllConfirmation = false
    /// The device whose sign-out is waiting on confirmation — ending another device's session also
    /// removes its downloads, which it can't get back without signing in again.
    @State private var pendingRevoke: RevokeTarget?

    var body: some View {
        WithObserver {
            DevicesObserver(viewModel: $0.createDevicesViewModel())
        } content: { observer in
            content(observer: observer)
                .landsOnSetting(arrival, content: observer.phase.settingContent)
                .onChange(of: approvedDevices) { observer.deviceApproved() }
                .background(Color.luSurface)
                .navigationTitle(String(localized: "devices.title"))
                .navigationBarTitleDisplayMode(.large)
                .confirmationDialog(
                    String(localized: "devices.sign_out_all_others").titleStyled,
                    isPresented: $showSignOutAllConfirmation,
                    titleVisibility: .visible
                ) {
                    // This device stays signed in, so there is nothing to tear down here — the list
                    // re-fetches and only this device's row remains.
                    Button(String(localized: "devices.sign_out_all_others").titleStyled, role: .destructive) {
                        observer.signOutOtherDevices()
                    }
                    Button(String(localized: "common.cancel"), role: .cancel) {}
                } message: {
                    Text(String(localized: "devices.sign_out_all_others_confirm"))
                }
        }
    }

    // MARK: - Phase routing

    @ViewBuilder
    private func content(observer: DevicesObserver) -> some View {
        switch observer.phase {
        case .loading:
            LoadingStateView()
        case .error(let message):
            ContentUnavailableView {
                Label(String(localized: "common.something_went_wrong"), systemImage: "exclamationmark.triangle")
            } description: {
                Text(message)
            } actions: {
                Button(String(localized: "common.retry")) { observer.retry() }
            }
        case .ready(let devices, let signingOut, let signingOutOthers):
            readyBody(
                observer: observer,
                devices: devices,
                signingOut: signingOut,
                signingOutOthers: signingOutOthers
            )
        }
    }

    /// A real inset-grouped `List`, not hand-drawn cards: `.swipeActions` only fires inside a `List`,
    /// and signing out a single device used to live on a swipe that could never trigger. The swipe
    /// is a shortcut; the row's context menu is the path everyone can find. HIG, Lists and tables;
    /// Gestures ("Use shortcut gestures to supplement standard gestures, not replace them").
    /// On a wide iPad the list keeps a readable column (`readableListWidth`) rather than the old
    /// two-pane HStack, which went with the cards.
    func readyBody(
        observer: DevicesObserver,
        devices: [DeviceRowModel],
        signingOut: Set<String>,
        signingOutOthers: Bool
    ) -> some View {
        let currentDevice = devices.first { $0.isCurrent }
        let otherDevices = devices.filter { !$0.isCurrent }

        return List {
            if let current = currentDevice {
                Section(String(localized: "devices.this_device")) {
                    thisDeviceRow(current)
                }
            }

            Section {
                SignInDeviceRow(availability: observer.signIn, onTap: typeDeviceCode)
            }

            if !otherDevices.isEmpty {
                Section {
                    ForEach(otherDevices) { device in
                        otherDeviceRow(device, signingOut: signingOut)
                    }
                } header: {
                    Text(String(localized: "devices.other_devices"))
                } footer: {
                    Text(String(localized: "devices.note_sign_out_effect"))
                }

                signOutOthers(signingOutOthers)
            } else if currentDevice != nil {
                Section(String(localized: "devices.other_devices")) {
                    Text(String(localized: "devices.empty"))
                        .foregroundStyle(.secondary)
                }
            }
        }
        .listStyle(.insetGrouped)
        .readableListWidth()
        .confirmationDialog(
            String(localized: "devices.sign_out_device").titleStyled,
            isPresented: revokeConfirmationPresented,
            titleVisibility: .visible,
            presenting: pendingRevoke
        ) { target in
            Button(String(localized: "devices.sign_out").titleStyled, role: .destructive) {
                observer.revokeDevice(target.sessionId)
                pendingRevoke = nil
            }
            Button(String(localized: "common.cancel"), role: .cancel) { pendingRevoke = nil }
        } message: { target in
            Text(target.displayName)
        }
    }

    private func signOutOthers(_ signingOutOthers: Bool) -> some View {
        Section {
            Button(role: .destructive) {
                showSignOutAllConfirmation = true
            } label: {
                if signingOutOthers {
                    HStack {
                        ProgressView()
                        Text(String(localized: "devices.signing_out_others"))
                    }
                } else {
                    Label(String(localized: "devices.sign_out_all_others").titleStyled, systemImage: "iphone.slash")
                        .destructiveInkWhileHighlighted()
                }
            }
            .disabled(signingOutOthers)
            .settingRow(.signOutOtherDevices)
        }
    }

    // MARK: - This Device

    @ViewBuilder
    private func thisDeviceRow(_ device: DeviceRowModel) -> some View {
        HStack(spacing: 14) {
            IconTile(systemImage: device.symbolName, size: 50)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 8) {
                    Text(device.displayName)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(.primary)
                    // "THIS DEVICE" badge
                    Text(String(localized: "devices.this_device").uppercased())
                        .font(.caption2.bold())
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, Spacing.xs)
                        .padding(.vertical, 3)
                        .background(Color.luFill, in: Capsule())
                }
                if !device.secondary.isEmpty {
                    Text(device.secondary)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 8)
            // Active indicator
            HStack(spacing: 5) {
                Circle()
                    .fill(Color.green)
                    .frame(width: 7, height: 7)
                Text(String(localized: "devices.active"))
                    .font(.footnote.weight(.semibold))
                    // The green dot carries the status; the word stays in secondary text, which
                    // reads at 4.5:1 where a green label would not (HIG, Color: "Avoid relying
                    // solely on color").
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, Spacing.xs)
    }

    // MARK: - Other Devices

    @ViewBuilder
    private func otherDeviceRow(_ device: DeviceRowModel, signingOut: Set<String>) -> some View {
        let target = RevokeTarget(sessionId: device.sessionId, displayName: device.displayName)
        HStack(spacing: 13) {
            IconTile(systemImage: device.symbolName, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(device.displayName)
                    .font(.callout.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                if !device.secondary.isEmpty {
                    Text(device.secondary)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            if signingOut.contains(device.sessionId) {
                ProgressView()
                    .controlSize(.small)
            } else {
                Text(relativeDate(epochMs: device.lastUsedAtMs))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.vertical, 3)
        .swipeActions(edge: .trailing) {
            Button(role: .destructive) {
                pendingRevoke = target
            } label: {
                Label(String(localized: "devices.sign_out").titleStyled, systemImage: "iphone.slash")
            }
        }
        .contextMenu {
            Button(role: .destructive) {
                pendingRevoke = target
            } label: {
                Label(String(localized: "devices.sign_out").titleStyled, systemImage: "iphone.slash")
            }
        }
    }

    private var revokeConfirmationPresented: Binding<Bool> {
        Binding(get: { pendingRevoke != nil }, set: { if !$0 { pendingRevoke = nil } })
    }

    // MARK: - Helpers

    /// Formats `epochMs` as a relative date string ("2 hours ago", "Yesterday", etc.).
    private func relativeDate(epochMs: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(epochMs) / 1_000)
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .full
        return formatter.localizedString(for: date, relativeTo: Date())
    }
}

/// Opens the sheet for typing another device's code. On a server too old for that it stays, faded, and says why.
struct SignInDeviceRow: View {
    let availability: OptionAvailability
    let onTap: () -> Void

    private var title: String { String(localized: "device_sign_in.row_title").titleStyled }

    var body: some View {
        ExplainedOption(.signingInDevices, availability) { explain in
            if let explain {
                Button(action: explain) {
                    label(iconOpacity: UnavailableStyle.opacity) { UnavailableReason(availability: availability) }
                }
                .buttonStyle(.plain)
                .speaksReason(title, availability: availability)
            } else {
                Button(action: onTap) {
                    label(iconOpacity: 1) {
                        Text(String(localized: "device_sign_in.row_text")).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                .buttonStyle(.plain)
            }
        }
        .settingRow(.signInDevice)
    }

    private func label(iconOpacity: Double, @ViewBuilder detail: () -> some View) -> some View {
        Label {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).foregroundStyle(Color.primary)
                detail()
            }
        } icon: {
            SettingsIconTile(systemImage: "keyboard", tint: .blue).opacity(iconOpacity)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(.rect)
    }
}

/// A native snapshot of the device awaiting sign-out, so the confirmation never holds a bridged row.
private struct RevokeTarget: Equatable {
    let sessionId: String
    let displayName: String
}

// MARK: - Preview

#Preview {
    NavigationStack {
        DevicesView()
    }
}
