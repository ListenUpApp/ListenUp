import SwiftUI

/// Someone's photo as this device keeps it, or their initials on their colour.
struct ProfileFaceView: View {
    let face: ProfileFaceValue
    var size: CGFloat = 64

    var body: some View {
        Group {
            if let photo = face.photo {
                KeptPhoto(photo: photo, size: size) { initials }
            } else {
                initials
            }
        }
        .accessibilityHidden(true)
    }

    private var initials: some View {
        InitialsAvatar(
            initials: UserAvatarView.initials(from: face.name), size: size, tint: avatarColorForUserId(face.userId)
        )
    }
}

/// The frame of everything about a PIN: plain on an iPhone, a solid card over the warm backdrop where an iPad has room.
struct ProfileStage<Content: View>: View {
    @ViewBuilder var content: Content
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        if DeviceNoun.isPad, horizontalSizeClass == .regular {
            AuroraBackdrop(deep: true, wide: true) {
                centred { AuthCard { content }.padding(40) }
            }
        } else {
            centred { content.padding(.horizontal, AuthMetrics.contentHorizontalPadding).padding(.vertical, Spacing.s) }
                .background(Color(.systemGroupedBackground).ignoresSafeArea())
        }
    }

    /// In the middle while it fits, and scrolling when large text or a phone on its side leaves too little room.
    private func centred(@ViewBuilder _ content: @escaping () -> some View) -> some View {
        GeometryReader { room in
            ScrollView {
                content()
                    .frame(maxWidth: .infinity, minHeight: room.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }
}

/// A title, some words and what to do: for every step that is neither a list nor a keypad.
struct ProfileMessage<Accessory: View, Extra: View, Actions: View>: View {
    let title: String
    var texts: [String] = []
    @ViewBuilder var accessory: Accessory
    @ViewBuilder var extra: Extra
    @ViewBuilder var actions: Actions

    var body: some View {
        AuthScaffold(deep: true, titleDisplay: .inline) {
            accessory
            Text(title)
                .font(.largeTitle.bold())
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            ForEach(texts, id: \.self) { text in
                Text(text)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            extra
        } footer: {
            actions
        }
    }
}

extension ProfileMessage where Extra == EmptyView {
    init(
        title: String, texts: [String], @ViewBuilder accessory: () -> Accessory, @ViewBuilder actions: () -> Actions
    ) {
        self.init(title: title, texts: texts, accessory: accessory, extra: { EmptyView() }, actions: actions)
    }
}

/// A password only the server can check, with Continue under it.
struct ProfilePasswordStep<Accessory: View>: View {
    let title: String
    let texts: [String]
    let label: String
    var problem: PasswordProblemValue?
    var isBusy = false
    let onPassword: (String) -> Void
    let onForgotPassword: () -> Void
    @ViewBuilder var accessory: Accessory

    @State private var password = ""
    @FocusState private var isFocused: Bool

    var body: some View {
        ProfileMessage(title: title, texts: texts) {
            accessory
        } extra: {
            AuthFieldGroup {
                AppTextField(
                    placeholder: label,
                    text: $password,
                    entry: .password,
                    kind: .secure,
                    error: problem?.text,
                    submitLabel: .continue,
                    onSubmit: submit
                )
                .focused($isFocused)
            }
            .disabled(isBusy)
        } actions: {
            Button(action: submit) {
                ActionLabel(title: String(localized: "common.continue"), isBusy: isBusy)
            }
            .prominentAction()
            .disabled(isBusy || password.isEmpty)
            ProfileQuietButton(title: String(localized: "auth.forgot_password"), action: onForgotPassword)
                .disabled(isBusy)
        }
        .onAppear { isFocused = true }
        .onChange(of: problem) { _, problem in
            if let problem { VoiceOverAnnouncement.post(problem.text) }
        }
    }

    private func submit() {
        if !isBusy, !password.isEmpty { onPassword(password) }
    }
}

/// A full-width button that does what the main one doesn't.
struct ProfileQuietButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(title.titleStyled, action: action)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.listenUpOrange)
            .buttonStyle(.plain)
            .frame(minHeight: 44)
    }
}

extension View {
    /// The way back from a step that isn't pushed: an arrow on an iPhone, the word on an iPad. Escape does the same.
    func profileBack(isDisabled: Bool = false, action: @escaping () -> Void) -> some View {
        toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button(action: action) {
                    if DeviceNoun.isPad {
                        Text(String(localized: "common.back"))
                    } else {
                        Image(systemName: "chevron.backward")
                    }
                }
                .accessibilityLabel(String(localized: "common.back"))
                .keyboardShortcut(.cancelAction)
                .disabled(isDisabled)
            }
        }
    }
}
