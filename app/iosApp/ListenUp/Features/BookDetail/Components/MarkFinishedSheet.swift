import SwiftUI
@preconcurrency import Shared

/// The words for the shared rule's refusals (`FinishDatesProblem` in sharedLogic, the same enum
/// Android and web read).
extension FinishDatesProblem {
    var message: String {
        switch self {
        case .FinishedBeforeStarted: String(localized: "book.detail_finish_dates_before_start")
        case .InTheFuture: String(localized: "book.detail_finish_dates_in_future")
        @unknown default: String(localized: "book.detail_finish_dates_in_future")
        }
    }
}

/// Asks when the reader started and finished a book before marking it finished — Android's dialog
/// and web's, for logging books read before ListenUp.
///
/// Opens on the recorded start day (today if there is none) and today, so tapping Mark as Finished
/// straight away records what the one-tap finish always did. Two compact date pickers in a `Form`
/// (HIG, Pickers → Date pickers: "Use a compact date picker when space is constrained" — it opens
/// the calendar editor in a modal over the sheet). Each picker's range refuses what can't be saved
/// (the start no later than the finish, the finish between the start and today), so an invalid
/// pair is unreachable here; the shared rule still gates the confirm, and the footer says why if a
/// day ever rolls over while the sheet is open.
///
/// A day the server can't keep is grayed with the reason under it: the start then stays what the server has, and the
/// finish is today.
struct MarkFinishedSheet: View {
    let startDay: OptionAvailability
    let finishDay: OptionAvailability
    let onConfirm: (_ started: Date?, _ finished: Date) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var days: FinishDays

    init(
        startedAtMs: Int64?,
        startDay: OptionAvailability,
        finishDay: OptionAvailability,
        onConfirm: @escaping (_ started: Date?, _ finished: Date) -> Void
    ) {
        self.startDay = startDay
        self.finishDay = finishDay
        self.onConfirm = onConfirm
        _days = State(initialValue: FinishDays(
            startedAtMs: startedAtMs, now: BookDetailObserver.nowMs(), calendar: .current
        ))
    }

    private var started: Date? { days.started(startDay) }
    private var finished: Date { days.finished(finishDay) }
    private var problem: FinishDatesProblem? { days.problem(start: startDay, finish: finishDay) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    startRow
                    finishRow
                } footer: {
                    if let problem {
                        Text(problem.message)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(String(localized: "book.detail_mark_as_finished"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "common.cancel")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "book.detail_mark_as_finished")) {
                        onConfirm(started, finished)
                        dismiss()
                    }
                    .disabled(problem != nil)
                }
            }
        }
        // Two reasons at a large text size are taller than half the screen.
        .presentationDetents(dynamicTypeSize.isAccessibilitySize ? [.medium, .large] : [.medium])
    }

    private var startRow: some View {
        ExplainedOption(.label(String(localized: "server_support.option_start_day")), startDay) { explain in
            if let explain {
                UnavailableRow(
                    title: String(localized: "book.detail_started"),
                    control: .date(started.map(Self.format) ?? String(localized: "edit.not_set")),
                    availability: startDay, explain: explain
                )
            } else {
                DatePicker(
                    String(localized: "book.detail_started"),
                    selection: $days.pickedStart,
                    in: ...finished,
                    displayedComponents: .date
                )
            }
        }
    }

    private var finishRow: some View {
        ExplainedOption(.label(String(localized: "server_support.option_finish_day")), finishDay) { explain in
            if let explain {
                UnavailableRow(
                    title: String(localized: "book.detail_finished"), control: .date(Self.format(finished)),
                    availability: finishDay, explain: explain
                )
            } else {
                DatePicker(
                    String(localized: "book.detail_finished"),
                    selection: $days.pickedFinish,
                    in: min(started ?? .distantPast, days.today)...days.today,
                    displayedComponents: .date
                )
            }
        }
    }

    private static func format(_ day: Date) -> String { day.formatted(date: .abbreviated, time: .omitted) }
}

#Preview("MarkFinishedSheet") {
    MarkFinishedSheet(startedAtMs: nil, startDay: .available, finishDay: .available) { _, _ in }
}
