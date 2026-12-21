import SwiftUI

/// The people a collection can be shared with. Choosing one shares it and closes the sheet.
///
/// When the people couldn't be loaded it makes no claim about them and offers Try Again; the shared alert has
/// already said why.
struct AddMemberSheet: View {
    let ready: AdminCollectionDetailReadyModel
    let hasLoadFailed: Bool
    let onReload: () -> Void
    let onSelect: (String) -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            content
                .background(Color.luSurface)
                .navigationTitle(String(localized: "admin.add_members_to_share_this"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(String(localized: "common.cancel"), action: onCancel)
                    }
                }
        }
    }

    @ViewBuilder
    private var content: some View {
        if ready.isLoadingUsers {
            LoadingStateView()
        } else if !ready.availableUsers.isEmpty {
            people
        } else if hasLoadFailed {
            Button(String(localized: "common.try_again"), action: onReload)
                .buttonStyle(.bordered)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            everyoneIsAMember
        }
    }

    private var everyoneIsAMember: some View {
        VStack(spacing: 12) {
            Image(systemName: "person.2.slash")
                .scaledFont(size: 40, relativeTo: .largeTitle)
                .foregroundStyle(.secondary)
            Text(String(localized: "admin.all_users_are_already_members"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var people: some View {
        List(ready.availableUsers) { user in
            Button {
                onSelect(user.id)
            } label: {
                HStack(spacing: 12) {
                    InitialsAvatar(initials: UserAvatarView.initials(from: user.displayName), size: 36)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(user.displayName)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                        Text(user.email)
                            .font(.caption)
                            .foregroundStyle(Color.secondary)
                    }
                    Spacer()
                    if ready.isSharing {
                        ProgressView()
                    }
                }
            }
            .buttonStyle(.plain)
        }
        .listStyle(.plain)
    }
}
