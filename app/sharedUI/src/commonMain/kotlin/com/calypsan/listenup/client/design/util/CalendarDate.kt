package com.calypsan.listenup.client.design.util

import androidx.compose.runtime.Composable

/**
 * Writes a calendar date in the order and words of the listener's own language: the skeleton `EEEEdMMMM` is
 * "Tuesday 15 December" in Britain and "Tuesday, December 15" in America.
 *
 * @param skeleton which parts to write, as Unicode date field symbols (unicode.org/reports/tr35/tr35-dates.html);
 *   their order here does not matter.
 * @return a formatter from an ISO-8601 date (`2026-12-15`), remembered for the composition.
 */
@Composable
internal expect fun rememberDateFormatter(skeleton: String): (isoDate: String) -> String
