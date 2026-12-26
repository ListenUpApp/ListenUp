import SwiftUI
import Shared

/// Typing the code another device is showing. The eighth letter sends it.
struct DeviceCodeEntryView: View {
    let isChecking: Bool
    let problem: DeviceCodeProblem?
    let onCode: (String) -> Void
    let onCancel: () -> Void

    @State private var code = ""
    /// A wrong code is marked until it is changed.
    @State private var isEdited = false
    /// A scanned code that ran out: another scan would do as well as typing.
    @State private var cameFromScan = false
    @FocusState private var isFocused: Bool
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var shownProblem: DeviceCodeProblem? { isEdited ? nil : problem }
    /// A problem that isn't the code's: the same one can be sent again.
    private var canRetry: Bool { shownProblem.map { !$0.isTheCode } ?? false }

    private var isLarge: Bool { dynamicTypeSize.isAccessibilitySize }

    var body: some View {
        ScrollView {
            VStack(alignment: isLarge ? .leading : .center, spacing: Spacing.m) {
                Text(intro).foregroundStyle(.secondary)
                ReadableCodeField(
                    code: typed, label: String(localized: "device_sign_in.code_field"),
                    isError: shownProblem == .notValid, focus: $isFocused
                )
                .disabled(isChecking || shownProblem == .tooManyTries)
                status
                if canRetry { tryAgain }
            }
            .multilineTextAlignment(isLarge ? .leading : .center)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.xs)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color.luSurface.ignoresSafeArea())
        .navigationTitle(String(localized: "device_sign_in.type_title").titleStyled)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(String(localized: "common.cancel"), action: onCancel).keyboardShortcut(.cancelAction)
            }
        }
        .onAppear {
            cameFromScan = problem == .expired
            isFocused = true
        }
        .onChange(of: isChecking) { _, isChecking in
            guard !isChecking, let problem else { return }
            isEdited = false
            isFocused = problem.isTheCode
            VoiceOverAnnouncement.post(problem.text)
        }
        .haptic(.reject, trigger: rejection)
    }

    /// Felt when a check ends in a problem.
    private var rejection: DeviceCodeProblem? { isChecking ? nil : problem }

    private var intro: String {
        if cameFromScan { return String(localized: "device_sign_in.type_new_text") }
        return isLarge
            ? String(localized: "device_sign_in.type_text_short") : String(localized: "device_sign_in.type_text")
    }

    private var typed: Binding<String> {
        Binding(
            get: { code },
            set: { typed in
                let folded = ReadableCodeField.folded(typed)
                guard folded != code, !isChecking else { return }
                code = folded
                isEdited = true
                if folded.count == ReadableCodeField.length { onCode(folded) }
            }
        )
    }

    private var tryAgain: some View {
        Button { onCode(code) } label: {
            ActionLabel(title: String(localized: "common.try_again").titleStyled)
        }
        .prominentAction()
    }

    @ViewBuilder
    private var status: some View {
        if isChecking {
            HStack(spacing: Spacing.xs) {
                ProgressView()
                Text(String(localized: "device_sign_in.checking"))
            }
            .font(.subheadline)
            .accessibilityElement(children: .combine)
        } else if let shownProblem {
            DeviceProblemText(problem: shownProblem)
        }
    }
}

/// What went wrong, beside the thing it happened to.
struct DeviceProblemText: View {
    let problem: DeviceCodeProblem

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
            Image(systemName: "exclamationmark.triangle.fill").accessibilityHidden(true)
            Text(problem.text)
        }
        .font(.subheadline)
        .foregroundStyle(Color.luDangerInk)
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
    }
}
