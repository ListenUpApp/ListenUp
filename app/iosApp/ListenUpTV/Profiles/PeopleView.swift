import SwiftUI

/// "Who's Listening?": always the first screen. Black, with nothing from anybody's library.
struct PeopleView: View {
    let people: PeopleValue
    let actions: PeopleActions
    let onForgot: (_ id: String) -> Void
    /// Whether Add Profile was the last thing they chose here, which is where Back returns them to.
    @Binding var isAdding: Bool

    @State private var asksWhoForgot = false
    @FocusState private var focused: String?
    @Environment(\.scenePhase) private var scenePhase

    /// Add Profile among the faces, which go by their ids.
    private static let add = "add"
    private static let noticeStays: Duration = .seconds(6)

    var body: some View {
        VStack(spacing: 70) {
            VStack(spacing: 24) {
                Text(String(localized: "profiles.list_title").titleStyled)
                    .font(.title.bold())
                    .accessibilityAddTraits(.isHeader)
                // The line keeps its place, so nothing jumps when it comes and goes.
                Text(people.notice?.text ?? " ")
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(people.notice == nil)
            }
            faces
            buttons
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .defaultFocus($focused, start)
        // The default is passed over when the page arrives while the app is coming back.
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            try? await Task.sleep(for: .milliseconds(100))
            guard !Task.isCancelled else { return }
            focused = start
            isAdding = false
        }
        .peopleQuestion(people.question, actions: actions)
        .confirmationDialog(
            String(localized: "profiles.pin_forgot"), isPresented: $asksWhoForgot, titleVisibility: .visible
        ) {
            ForEach(people.faces) { face in
                Button(face.questionName) { onForgot(face.id) }
            }
        }
        .task(id: people.notice) {
            guard let notice = people.notice else { return }
            VoiceOverAnnouncement.post(notice.text)
            // A failure stays until they go on.
            guard !notice.isFailure else { return }
            try? await Task.sleep(for: Self.noticeStays)
            if !Task.isCancelled { actions.noticeShown() }
        }
    }

    private var start: String? { isAdding ? Self.add : people.lastId ?? people.faces.first?.id }

    private var faces: some View {
        ScrollView(.horizontal) { row }
            .defaultScrollAnchor(.center, for: .alignment)
            .scrollClipDisabled()
            .focusSection()
    }

    private var row: some View {
        HStack(alignment: .top, spacing: 60) {
            ForEach(people.faces) { face in
                Button { actions.choose(face.id) } label: {
                    FaceView(face: face, size: 260)
                        .hoverEffect(.highlight)
                    Text(face.firstName.isEmpty ? face.shownName : face.firstName).lineLimit(2)
                    if let detail = detail(of: face) {
                        Text(detail).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
                .buttonStyle(.borderless)
                .buttonBorderShape(.circle)
                .frame(width: 260)
                .focused($focused, equals: face.id)
                .accessibilityLabel(spoken(face))
                .contextMenu {
                    let title = String(localized: .profilesRemove(face.questionName))
                    Button(title, systemImage: "trash", role: .destructive) { actions.askToRemove(face.id) }
                }
            }
        }
        .multilineTextAlignment(.center)
    }

    private func detail(of face: ProfileFaceValue) -> String? {
        face.needsSignIn ? String(localized: "profiles.list_sign_in_again") : face.email
    }

    private func spoken(_ face: ProfileFaceValue) -> String {
        let signIn = face.needsSignIn ? String(localized: "profiles.list_sign_in_again") : nil
        return [face.shownName, face.email, signIn].compactMap(\.self).joined(separator: ", ")
    }

    private var buttons: some View {
        HStack(spacing: 40) {
            Button {
                isAdding = true
                actions.add(false)
            } label: {
                Label(String(localized: "profiles.menu_add").titleStyled, systemImage: "plus")
            }
            .focused($focused, equals: Self.add)
            if people.asksForPins {
                Button(String(localized: "profiles.pin_forgot")) {
                    if let only = people.faces.first, people.faces.count == 1 {
                        onForgot(only.id)
                    } else {
                        asksWhoForgot = true
                    }
                }
            }
        }
        .focusSection()
    }
}
