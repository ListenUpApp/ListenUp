import SwiftUI

extension View {
    /// "Play Low Water?", before playing it loses the listener's place in the book.
    func asksBeforeLosingPlace(_ starter: PartStarterObserver) -> some View {
        alert(
            starter.question.map(PartText.title) ?? "",
            isPresented: Binding(get: { starter.question != nil }, set: { if !$0 { starter.dismissQuestion() } }),
            presenting: starter.question
        ) { question in
            Button(String(localized: "common.play")) { starter.playAnyway(question) }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: { question in
            Text(PartText.message(question))
        }
    }
}
