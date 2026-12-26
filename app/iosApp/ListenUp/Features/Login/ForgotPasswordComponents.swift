import SwiftUI

/// The pieces the forgot-password flow needs and nothing else in the app does yet.
///
/// A self-hosted server has no mail transport, so a person approves the request and reads the
/// requester a code out of band. Every view here exists to make that premise visible: what will
/// happen, where the request has got to, and how much room for error is left.
///
/// No admin is ever named. Several people may hold the role, and the waiting state is the one a
/// request for an unrecognised address also reaches — naming someone there would separate real
/// accounts from unknown ones at a glance.

// MARK: - Status mark

/// A tinted disc behind an SF Symbol, for the full-screen terminal states.
///
/// The shipped screens used a bare 44pt glyph, which reads as an icon dropped on a page rather
/// than the subject of it. A disc gives a terminal state the presence it needs, and the tint
/// carries the outcome before any copy is read.
struct ForgotPasswordMark: View {
    enum Tone { case waiting, bad, good }

    let symbol: String
    var tone: Tone = .waiting

    @ScaledMetric(relativeTo: .largeTitle) private var diameter: CGFloat = 104

    private var color: Color {
        switch tone {
        case .waiting: Color.listenUpOrange
        case .bad: .red
        case .good: .green
        }
    }

    var body: some View {
        Circle()
            .fill(color.opacity(0.13))
            .frame(width: diameter, height: diameter)
            .overlay {
                Image(systemName: symbol)
                    .font(.system(size: diameter * 0.42, weight: .medium)) // decorative fixed size
                    .foregroundStyle(color)
            }
            .accessibilityHidden(true)
    }
}

// MARK: - How this works

/// The three steps, stated before the request is sent.
///
/// The single biggest gap in the shipped flow: without this you wait at a screen with no
/// explanation and are then asked for a code that was never mentioned. Carries no identity — this
/// screen is reachable by anyone signed out, and no account has been matched to the typed address.
struct ForgotPasswordHowItWorks: View {
    let steps: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: 11) {
            Text(String(localized: "auth.forgot_password_how_it_works"))
                .font(.caption.weight(.semibold))
                .textCase(.uppercase)
                .foregroundStyle(.secondary)
                .padding(.bottom, 2)

            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                HStack(alignment: .firstTextBaseline, spacing: 11) {
                    Text("\(index + 1)")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(Color.listenUpOrange)
                        .frame(width: 21, height: 21)
                        .background(Color.listenUpOrange.opacity(0.14), in: .circle)
                    Text(step)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(Spacing.m)
        .background(.background.secondary, in: .rect(cornerRadius: Radius.l))
    }
}

// MARK: - Attempts

/// The remaining attempt budget, stated only once it is worth stating.
///
/// The shipped screen painted every count red, which spends the alarm before it means anything —
/// by the time one attempt is left there is nothing louder to say. A comfortable budget says
/// nothing, a shrinking one is a plain note, and only the last one is an error worth explaining.
struct ForgotPasswordAttempts: View {
    let remaining: Int?

    /// Below this the budget is comfortable enough not to be worth mentioning.
    static let worthMentioning = 4

    var body: some View {
        if let remaining, remaining < Self.worthMentioning {
            let isLast = remaining <= 1
            HStack(alignment: .firstTextBaseline, spacing: 7) {
                Image(systemName: isLast ? "exclamationmark.triangle.fill" : "info.circle")
                    .font(.footnote.weight(.semibold))
                Text(
                    isLast
                        ? String(localized: "auth.forgot_password_attempts_one")
                        : String(format: String(localized: "auth.forgot_password_attempts"), remaining)
                )
                .font(.footnote.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .foregroundStyle(isLast ? Color.red : Color.luWarning)
        }
    }
}

// MARK: - Timeline

/// Where the request has got to, in a flow that otherwise gives no sense of its length.
struct ForgotPasswordTimeline: View {
    /// Index of the step currently being waited on.
    let activeStep: Int

    private var steps: [String] {
        [
            String(localized: "auth.forgot_password_step_sent"),
            String(localized: "auth.forgot_password_step_approve"),
            String(localized: "auth.forgot_password_step_set"),
        ]
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                HStack(alignment: .top, spacing: 12) {
                    VStack(spacing: 0) {
                        marker(for: index)
                        if index < steps.count - 1 {
                            Rectangle()
                                .fill(index < activeStep ? Color.listenUpOrange : Color.secondary.opacity(0.25))
                                .frame(width: 2, height: 22)
                        }
                    }
                    Text(step)
                        .font(.footnote.weight(index == activeStep ? .semibold : .regular))
                        .foregroundStyle(colour(for: index))
                        .padding(.bottom, Spacing.s)
                    Spacer(minLength: 0)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func marker(for index: Int) -> some View {
        ZStack {
            Circle()
                .fill(
                    index < activeStep
                        ? AnyShapeStyle(Color.listenUpOrange)
                        : index == activeStep
                            ? AnyShapeStyle(Color.listenUpOrange.opacity(0.16))
                            : AnyShapeStyle(Color.secondary.opacity(0.18))
                )
                .frame(width: 20, height: 20)
            if index < activeStep {
                Image(systemName: "checkmark")
                    .font(.system(size: 11, weight: .bold)) // decorative fixed size
                    .foregroundStyle(Color.luOnTint)
            } else {
                Circle()
                    .fill(index == activeStep ? Color.listenUpOrange : Color.secondary.opacity(0.5))
                    .frame(width: 6, height: 6)
            }
        }
    }

    private func colour(for index: Int) -> HierarchicalShapeStyle {
        index == activeStep ? .primary : index < activeStep ? .secondary : .tertiary
    }
}
