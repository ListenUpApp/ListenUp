import SwiftUI

/// What the list of people can do.
struct PeopleActions {
    var choose: (_ id: String) -> Void = { _ in }
    var add: (_ withNewAccount: Bool) -> Void = { _ in }
    var askToRemove: (_ id: String) -> Void = { _ in }
    var yes: () -> Void = {}
    var no: () -> Void = {}
    var noticeShown: () -> Void = {}
}

/// "Who's Listening?": everyone on this device, and a way to add one more. Anyone may remove anyone: it takes their
/// library off this device and nothing else.
struct PeopleView: View {
    /// How long a line about something that worked stays.
    static let noticeStays: Duration = .seconds(6)

    let people: PeopleValue
    let actions: PeopleActions

    @State private var isManaging = false
    /// The question on screen. An answer takes it down at once, before the shared state has moved on.
    @State private var asked: PeopleQuestionValue?
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if DeviceNoun.isPad, horizontalSizeClass == .regular { card } else { list }
        }
        .onChange(of: people.question, initial: true) { _, question in
            asked = question.flatMap { $0.isAsked ? $0 : nil }
        }
        .alert(askedTitle, isPresented: isAsking, presenting: asked) { question in
            buttons(for: question)
        } message: { question in
            Text(message(for: question))
        }
        .task(id: people.notice) {
            guard let notice = people.notice else { return }
            VoiceOverAnnouncement.post(notice.text)
            // A failure stays until they go on.
            guard !notice.isFailure else { return }
            try? await Task.sleep(for: Self.noticeStays)
            if !Task.isCancelled { actions.noticeShown() }
        }
        .animation(.smooth(duration: 0.25), value: people.notice)
    }

    private var title: String { String(localized: "profiles.list_title").titleStyled }

    // MARK: - iPhone

    private var list: some View {
        List {
            if let notice = people.notice {
                Section { PeopleNoticeView(notice: notice) }
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
            }
            Section { ForEach(people.faces) { row($0) } }
            if !isManaging {
                Section {
                    Button { actions.add(false) } label: {
                        HStack(spacing: Spacing.m) {
                            AddFace(size: 40)
                            Text(String(localized: "profiles.menu_add").titleStyled)
                                .foregroundStyle(Color.listenUpOrange)
                        }
                    }
                }
            }
            Section { quietActions.frame(maxWidth: .infinity) }
                .listRowBackground(Color.clear)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.large)
    }

    private func row(_ face: ProfileFaceValue) -> some View {
        Button { tap(face) } label: {
            HStack(spacing: Spacing.m) {
                ProfileFaceView(face: face, size: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(face.shownName).foregroundStyle(Color.primary)
                    details(face)
                }
                Spacer(minLength: 0)
                trailing(face)
            }
            .contentShape(.rect)
        }
        .disabled(isRemoving(face))
        .accessibilityLabel(spoken(face))
        .contextMenu { removeButton(face) }
    }

    @ViewBuilder
    private func trailing(_ face: ProfileFaceValue) -> some View {
        if isRemoving(face) {
            ProgressView()
        } else if isManaging {
            Image(systemName: "minus.circle.fill").foregroundStyle(.red).imageScale(.large)
        } else {
            Image(systemName: "chevron.forward").font(.footnote.weight(.semibold))
                .foregroundStyle(Color(.tertiaryLabel))
        }
    }

    // MARK: - iPad

    private var card: some View {
        AuroraBackdrop(deep: true, wide: true) {
            GeometryReader { room in
                ScrollView {
                    AuthCard(maxWidth: 640) {
                        VStack(spacing: Spacing.l) {
                            Text(title).font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                            if let notice = people.notice { PeopleNoticeView(notice: notice) }
                            tiles
                            quietActions
                        }
                    }
                    .padding(40)
                    .frame(maxWidth: .infinity, minHeight: room.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
    }

    private var tiles: some View {
        let count = people.faces.count + (isManaging ? 0 : 1)
        let columns = min(typeSize.isAccessibilitySize ? 2 : 3, max(count, 1))
        return LazyVGrid(
            columns: Array(repeating: GridItem(.flexible(), spacing: Spacing.s), count: columns), spacing: Spacing.s
        ) {
            ForEach(people.faces) { face in
                Tile { tap(face) } content: {
                    ProfileFaceView(face: face, size: 88)
                        .overlay(alignment: .topTrailing) { badge(face) }
                    Text(face.shownName).font(.headline).foregroundStyle(Color.primary)
                    details(face)
                }
                .disabled(isRemoving(face))
                .accessibilityLabel(spoken(face))
                .contextMenu { removeButton(face) }
            }
            if !isManaging {
                Tile { actions.add(false) } content: {
                    AddFace(size: 88)
                    Text(String(localized: "profiles.menu_add").titleStyled)
                        .font(.headline)
                        .foregroundStyle(Color.listenUpOrange)
                }
            }
        }
    }

    @ViewBuilder
    private func badge(_ face: ProfileFaceValue) -> some View {
        if isRemoving(face) {
            ProgressView()
        } else if isManaging {
            Image(systemName: "minus.circle.fill")
                .symbolRenderingMode(.palette)
                .foregroundStyle(.white, .red)
                .font(.title2)
        }
    }

    // MARK: - Both

    /// Which of two people with one name, and that someone's library won't open.
    @ViewBuilder
    private func details(_ face: ProfileFaceValue) -> some View {
        if let email = face.email {
            Text(email).font(.footnote).foregroundStyle(Color.secondary).lineLimit(1).truncationMode(.middle)
        }
        if face.needsSignIn {
            Label(String(localized: "profiles.list_sign_in_again"), systemImage: "exclamationmark.triangle.fill")
                .font(.footnote)
                .foregroundStyle(.red)
        }
    }

    @ViewBuilder
    private var quietActions: some View {
        VStack(spacing: Spacing.xs) {
            if people.offersNewAccount, !isManaging {
                ProfileQuietButton(title: String(localized: "profiles.list_new_account")) { actions.add(true) }
            }
            if !people.faces.isEmpty {
                ProfileQuietButton(
                    title: isManaging
                        ? String(localized: "profiles.list_manage_done") : String(localized: "profiles.list_manage")
                ) { isManaging.toggle() }
            }
        }
    }

    private func removeButton(_ face: ProfileFaceValue) -> some View {
        Button(String(localized: .profilesRemove(face.shownName)), systemImage: "trash", role: .destructive) {
            actions.askToRemove(face.id)
        }
    }

    private func tap(_ face: ProfileFaceValue) {
        if isManaging { actions.askToRemove(face.id) } else { actions.choose(face.id) }
    }

    private func isRemoving(_ face: ProfileFaceValue) -> Bool {
        if case .remove(let leaving, _, true) = people.question { leaving.id == face.id } else { false }
    }

    private func spoken(_ face: ProfileFaceValue) -> String {
        if isManaging { return String(localized: .profilesRemove(face.shownName)) }
        let more = face.needsSignIn ? String(localized: "profiles.list_sign_in_again") : nil
        return [face.shownName, face.email, more].compactMap(\.self).joined(separator: ", ")
    }

    // MARK: - Questions

    private var isAsking: Binding<Bool> {
        Binding(get: { asked != nil }, set: { if !$0 { asked = nil } })
    }

    private var askedTitle: String {
        switch asked {
        case .signInAgain(let face): String(localized: .profilesAgainTitle(face.questionName)).titleStyled
        case .remove(let face, true, _): String(localized: .profilesRemoveUnsentTitle(face.questionName)).titleStyled
        case .remove(let face, false, _):
            String(localized: .profilesRemoveTitle(face.questionName, DeviceNoun.current)).titleStyled
        case nil: ""
        }
    }

    private func message(for question: PeopleQuestionValue) -> String {
        switch question {
        case .signInAgain(let face): String(localized: .profilesAgainText(face.questionName, DeviceNoun.current))
        case .remove(let face, true, _): String(localized: .profilesRemoveUnsentText(face.questionName))
        case .remove(_, false, _): String(localized: .profilesRemoveText(DeviceNoun.current))
        }
    }

    @ViewBuilder
    private func buttons(for question: PeopleQuestionValue) -> some View {
        switch question {
        case .signInAgain:
            Button(String(localized: "profiles.not_now").titleStyled, role: .cancel, action: actions.no)
            Button(String(localized: "auth.sign_in").titleStyled, action: actions.yes)
        case .remove(_, let losesChanges, _):
            Button(
                (losesChanges
                    ? String(localized: "profiles.remove_anyway") : String(localized: "profiles.remove_confirm")
                ).titleStyled,
                role: .destructive, action: actions.yes
            )
            Button(String(localized: "common.cancel"), role: .cancel, action: actions.no)
        }
    }
}

/// A person who isn't here yet.
struct AddFace: View {
    var size: CGFloat = 40

    var body: some View {
        Image(systemName: "person.badge.plus")
            .font(.system(size: size * 0.42)) // decorative fixed size
            .foregroundStyle(Color.listenUpOrange)
            .frame(width: size, height: size)
            .background(Color.listenUpOrange.opacity(0.14), in: .circle)
            .accessibilityHidden(true)
    }
}

private struct Tile<Content: View>: View {
    let action: () -> Void
    @ViewBuilder var content: Content

    var body: some View {
        Button(action: action) {
            VStack(spacing: Spacing.xs) { content }
                .multilineTextAlignment(.center)
                .padding(Spacing.m)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: Radius.m))
                .contentShape(.rect(cornerRadius: Radius.m))
        }
        .buttonStyle(.plain)
        .hoverEffect()
    }
}

/// One line over the list about what has just happened.
private struct PeopleNoticeView: View {
    let notice: PeopleNoticeValue

    var body: some View {
        if notice.isFailure {
            ErrorBanner(message: notice.text)
        } else {
            Text(notice.text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .padding(Spacing.s)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(.tertiarySystemFill), in: .rect(cornerRadius: Radius.s))
        }
    }
}
