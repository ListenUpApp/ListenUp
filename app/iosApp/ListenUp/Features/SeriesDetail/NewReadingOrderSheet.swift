import SwiftUI

/// "New Reading Order": asks for the name, then makes the order and opens its editor. A small sheet rather than an
/// alert, because a refused name is explained beside the field.
struct NewReadingOrderSheet: View {
    let form: NewOrderForm
    let seriesName: String
    let hasSubSeries: Bool
    let onCreate: (String) -> Void
    /// The name is being typed again after a refusal.
    let onType: () -> Void
    let onCancel: () -> Void

    @State private var name = ""
    @FocusState private var isNameFocused: Bool

    private var canCreate: Bool {
        !form.isCreating && !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    AppTextField(
                        placeholder: String(localized: "series.order_name_label"),
                        text: $name,
                        entry: .words,
                        error: form.nameError,
                        submitLabel: .done,
                        onSubmit: { if canCreate { onCreate(name) } }
                    )
                    .focused($isNameFocused)
                    .disabled(form.isCreating)
                } header: {
                    Text(String(localized: "series.order_name_label"))
                } footer: {
                    Text(ReadingOrderEditorText.newOrderNote(seriesName: seriesName, hasSubSeries: hasSubSeries))
                }
            }
            .navigationTitle(String(localized: "series.order_new_ios"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Between two buttons on the narrowest iPhone the system's own title would be cut short.
                ToolbarItem(placement: .principal) {
                    Text(String(localized: "series.order_new_ios"))
                        .font(.headline)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .accessibilityAddTraits(.isHeader)
                }
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "common.cancel"), action: onCancel)
                        .disabled(form.isCreating)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if form.isCreating {
                        ProgressView()
                    } else {
                        Button(String(localized: "common.create")) { onCreate(name) }
                            .disabled(!canCreate)
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(form.isCreating)
        .onAppear { isNameFocused = true }
        .onChange(of: name) { if form.nameError != nil { onType() } }
        .onChange(of: form.nameError) { _, refusal in
            if let refusal { VoiceOverAnnouncement.post(refusal) }
        }
    }
}
