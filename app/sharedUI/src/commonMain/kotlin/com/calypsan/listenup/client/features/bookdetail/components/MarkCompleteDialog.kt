package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.UnavailableControl
import com.calypsan.listenup.client.design.components.unavailableFieldColors
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.client.util.formatDateLong
import com.calypsan.listenup.client.presentation.bookdetail.FinishDates
import com.calypsan.listenup.client.presentation.bookdetail.FinishDatesProblem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import listenup.composeapp.generated.resources.book_edit_not_set
import listenup.composeapp.generated.resources.server_support_option_finish_day
import listenup.composeapp.generated.resources.server_support_option_start_day
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_finish_dates_before_start
import listenup.composeapp.generated.resources.book_detail_finish_dates_in_future
import listenup.composeapp.generated.resources.book_detail_finished
import listenup.composeapp.generated.resources.book_detail_mark_as_finished
import listenup.composeapp.generated.resources.book_detail_started
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_select_date
import com.calypsan.listenup.client.design.components.ListenUpDatePickerDialog

/**
 * Asks when the reader started and finished a book before marking it finished.
 *
 * Mostly for logging books read before ListenUp: the form opens on the recorded start day (today if
 * there is none) and today, so confirming without touching it records exactly what a one-tap finish
 * would. Days are held as calendar days in [FinishDates] and only become instants at confirm, in the
 * reader's own [timeZone] — the dialog used to keep the picker's UTC-midnight millis, which read
 * back as the day before anywhere west of Greenwich.
 *
 * Neither day may be in the future (the pickers refuse them), and the finish may not precede the
 * start (the form says so and holds the confirm).
 *
 * A day the server can't keep is grayed, with the reason under it: the start then stays what the server has, and the
 * finish is the moment the book is marked.
 *
 * @param startedAtMs Existing start date in epoch milliseconds (from playback position)
 * @param onConfirm Called with (startedAtMs, finishedAtMs) when user confirms
 * @param onDismiss Called when dialog is dismissed
 * @param startDay Whether the server can keep the start day.
 * @param finishDay Whether the server can keep the finish day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarkCompleteDialog(
    startedAtMs: Long?,
    onConfirm: (startedAt: Long?, finishedAt: Long) -> Unit,
    onDismiss: () -> Unit,
    startDay: FeatureAvailability = FeatureAvailability.Available,
    finishDay: FeatureAvailability = FeatureAvailability.Available,
    nowMs: Long = remember { currentEpochMilliseconds() },
    timeZone: TimeZone = remember { TimeZoneContext.System.currentTimeZone() },
) {
    val opened = remember(startedAtMs, nowMs, timeZone) { FinishDates.initial(startedAtMs, nowMs, timeZone) }
    val today = opened.finished

    var dates by remember(opened) { mutableStateOf(opened) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showFinishDatePicker by remember { mutableStateOf(false) }

    // A start day that isn't recorded and can't be kept says nothing, so it can't be wrong either.
    val hasStartDay = startDay.isAvailable || startedAtMs != null
    val problem = (if (hasStartDay) dates else dates.copy(started = dates.finished)).problem(today)

    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.book_detail_mark_as_finished),
        confirmText = stringResource(Res.string.book_detail_mark_as_finished),
        onConfirm = {
            val stamps = dates.toTimestamps(startedAtMs, nowMs, timeZone)
            onConfirm(stamps.startedAtMs, stamps.finishedAtMs)
        },
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismiss,
        confirmEnabled = problem == null,
    ) {
        // Two reasons at a large text size are taller than a small phone, or any phone on its side.
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DateField(
                label = stringResource(Res.string.book_detail_started),
                optionName = stringResource(Res.string.server_support_option_start_day),
                availability = startDay,
                date = dates.started.takeIf { hasStartDay },
                timeZone = timeZone,
                onClick = { showStartDatePicker = true },
            )
            DateField(
                label = stringResource(Res.string.book_detail_finished),
                optionName = stringResource(Res.string.server_support_option_finish_day),
                availability = finishDay,
                date = dates.finished,
                timeZone = timeZone,
                onClick = { showFinishDatePicker = true },
            )
            problem?.let { dateProblem ->
                Text(
                    text = stringResource(dateProblem.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    if (showStartDatePicker) {
        DatePickerDialogWrapper(
            initialDate = dates.started,
            latestDate = today,
            onDateSelected = { dates = dates.copy(started = it) },
            onDismiss = { showStartDatePicker = false },
        )
    }

    if (showFinishDatePicker) {
        DatePickerDialogWrapper(
            initialDate = dates.finished,
            latestDate = today,
            onDateSelected = { dates = dates.copy(finished = it) },
            onDismiss = { showFinishDatePicker = false },
        )
    }
}

private val FinishDatesProblem.message: StringResource
    get() =
        when (this) {
            FinishDatesProblem.FinishedBeforeStarted -> Res.string.book_detail_finish_dates_before_start
            FinishDatesProblem.InTheFuture -> Res.string.book_detail_finish_dates_in_future
        }

/**
 * Read-only text field that displays a date and opens a picker on tap, or explains while the server can't keep the day.
 *
 * @param optionName What the explanation calls the day.
 * @param date The day, or null when there is none to show.
 */
@Composable
private fun DateField(
    label: String,
    optionName: String,
    availability: FeatureAvailability,
    date: LocalDate?,
    timeZone: TimeZone,
    onClick: () -> Unit,
) {
    val displayText =
        date?.let { formatDateLong(it.atStartOfDayIn(timeZone).toEpochMilliseconds()) }
            ?: stringResource(Res.string.book_edit_not_set)

    if (!availability.isAvailable) {
        UnavailableControl(
            name = optionName,
            availability = availability,
            value = displayText,
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = displayText,
                onValueChange = {},
                label = { Text(label) },
                enabled = false,
                singleLine = false,
                shape = MaterialTheme.shapes.medium,
                colors = unavailableFieldColors(),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = { Icon(ListenUpIcons.CalendarMonthFilled, contentDescription = null) },
            )
        }
        return
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = displayText,
            onValueChange = {},
            label = { Text(label) },
            readOnly = true,
            singleLine = false,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                Icon(
                    imageVector = ListenUpIcons.CalendarMonthFilled,
                    contentDescription = stringResource(Res.string.common_select_date),
                )
            },
        )
        // Invisible overlay to intercept clicks
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onClick() },
        )
    }
}

/**
 * The date picker, open on [initialDate] and ending at [latestDate].
 *
 * The M3 picker speaks UTC-midnight millis for a calendar day, so the day goes in and comes out
 * through UTC and nowhere else — the reader's zone is applied once, at confirm, by [FinishDates].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerDialogWrapper(
    initialDate: LocalDate,
    latestDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val latestMillis = latestDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    val datePickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = initialDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            yearRange = DatePickerDefaults.YearRange.first..latestDate.year,
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= latestMillis

                    override fun isSelectableYear(year: Int): Boolean = year <= latestDate.year
                },
        )

    ListenUpDatePickerDialog(
        state = datePickerState,
        onPick = { onDateSelected(FinishDates.dayOf(it, TimeZone.UTC)) },
        onDismiss = onDismiss,
    )
}
