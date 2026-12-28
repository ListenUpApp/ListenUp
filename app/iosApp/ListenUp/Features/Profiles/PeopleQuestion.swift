import SwiftUI

extension View {
    /// Asks what the list of people wants to know before it goes on.
    func peopleQuestion(_ question: PeopleQuestionValue?, actions: PeopleActions) -> some View {
        modifier(PeopleQuestionAlert(question: question, actions: actions))
    }
}

private struct PeopleQuestionAlert: ViewModifier {
    let question: PeopleQuestionValue?
    let actions: PeopleActions

    /// The question on screen. An answer takes it down at once, before the shared state has moved on.
    @State private var asked: PeopleQuestionValue?

    func body(content: Content) -> some View {
        content
            .onChange(of: question, initial: true) { _, question in
                asked = question.flatMap { $0.isAsked ? $0 : nil }
            }
            .alert(askedTitle, isPresented: isAsking, presenting: asked) { question in
                buttons(for: question)
            } message: { question in
                Text(message(for: question))
            }
    }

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
        case .signInAgain(let face): againText(face)
        case .remove(let face, true, _): String(localized: .profilesRemoveUnsentText(face.questionName))
        case .remove(_, false, _): removeText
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

    // A television downloads nothing, so it has no downloads to lose.
    #if os(tvOS)
    private var removeText: String { String(localized: .profilesRemoveTextStreaming(DeviceNoun.current)) }

    private func againText(_ face: ProfileFaceValue) -> String {
        String(localized: .profilesAgainTextStreaming(face.questionName, DeviceNoun.current))
    }
    #else
    private var removeText: String { String(localized: .profilesRemoveText(DeviceNoun.current)) }

    private func againText(_ face: ProfileFaceValue) -> String {
        String(localized: .profilesAgainText(face.questionName, DeviceNoun.current))
    }
    #endif
}
