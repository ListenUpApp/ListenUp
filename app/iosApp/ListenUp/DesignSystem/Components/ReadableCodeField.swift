import SwiftUI

/// A code of eight letters and digits as separate boxes, grouped four and four.
///
/// Someone reads the code from another screen or hears it from another person, so the characters are grouped rather than
/// run together in one field: easier to key, and far easier to check against what they were given. One real field sits
/// behind the boxes, so there is a single cursor, one keyboard session and working paste.
///
/// Input is folded to capitals and digits, and anything else is dropped, so a typed or pasted `k4m9-tq` arrives as the
/// code that was read out. Rejecting a dash would fail exactly the person the code is for.
struct ReadableCodeField: View {
    @Binding var code: String
    /// What VoiceOver calls the field.
    let label: String
    var isError = false
    /// Whether the keyboard offers codes that arrive in messages. Only where one may really come that way.
    var offersCodesFromMessages = false
    /// The caller's hold on the keyboard; without one the field keeps its own.
    var focus: FocusState<Bool>.Binding?

    @FocusState private var ownFocus: Bool
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.isEnabled) private var isEnabled
    @ScaledMetric(relativeTo: .title3) private var boxWidth: CGFloat = 36
    @ScaledMetric(relativeTo: .title3) private var boxHeight: CGFloat = 52

    /// How many characters a code has. Must match the server's `ReadableCodeGenerator` (4 + 4, as in `YGFD-NBRW`): a
    /// shorter row of cells silently truncates real codes.
    static let length = 8

    /// The code as the field keeps it, whatever was typed or pasted.
    static func folded(_ typed: String) -> String {
        String(typed.uppercased().filter { $0.isASCII && ($0.isNumber || $0.isLetter) }.prefix(length))
    }

    private var isFocused: Bool { focus?.wrappedValue ?? ownFocus }

    var body: some View {
        ZStack {
            // The real field, invisible but focusable: the boxes are its presentation.
            TextField("", text: $code)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .keyboardType(.asciiCapable)
                .textContentType(offersCodesFromMessages ? .oneTimeCode : nil)
                .focused(focus ?? $ownFocus)
                .opacity(0.001)
                .onChange(of: code) { _, newValue in
                    let folded = Self.folded(newValue)
                    if folded != newValue { code = folded }
                }

            boxes
                .opacity(isEnabled ? 1 : 0.5)
                .allowsHitTesting(false)
        }
        .contentShape(.rect)
        .onTapGesture {
            if let focus { focus.wrappedValue = true } else { ownFocus = true }
        }
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityValue(code.map(String.init).joined(separator: " "))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { if let focus { focus.wrappedValue = true } else { ownFocus = true } }
    }

    /// In one row, or at the accessibility sizes in two rows of four: eight boxes that large don't fit side by side.
    @ViewBuilder
    private var boxes: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(spacing: Spacing.xs) {
                row(0..<Self.length / 2, maxWidth: .infinity)
                row(Self.length / 2..<Self.length, maxWidth: .infinity)
            }
        } else {
            HStack(spacing: 6) {
                row(0..<Self.length / 2, maxWidth: boxWidth)
                // The same break the code is written and spoken with.
                Capsule()
                    .fill(.tertiary)
                    .frame(width: 12, height: 2)
                row(Self.length / 2..<Self.length, maxWidth: boxWidth)
            }
        }
    }

    private func row(_ places: Range<Int>, maxWidth: CGFloat) -> some View {
        HStack(spacing: 6) {
            ForEach(places, id: \.self) { box(at: $0).frame(maxWidth: maxWidth) }
        }
    }

    private func box(at index: Int) -> some View {
        let character = Array(code).indices.contains(index) ? Array(code)[index] : nil
        let isNext = isFocused && index == code.count
        let accent: Color = isError ? .red : .listenUpOrange
        return RoundedRectangle(cornerRadius: Radius.m)
            .fill(Color.luSurface2)
            .frame(height: boxHeight)
            .overlay {
                RoundedRectangle(cornerRadius: Radius.m)
                    .strokeBorder(character != nil || isNext ? accent : .clear, lineWidth: 2)
            }
            .overlay {
                if let character {
                    Text(String(character))
                        .font(.title3.weight(.semibold))
                        .minimumScaleFactor(0.6)
                        .foregroundStyle(.primary)
                }
            }
    }
}

#Preview("ReadableCodeField") {
    @Previewable @State var code = "K7QF2"
    ReadableCodeField(code: $code, label: "Code").padding().background(Color.luSurface)
}
