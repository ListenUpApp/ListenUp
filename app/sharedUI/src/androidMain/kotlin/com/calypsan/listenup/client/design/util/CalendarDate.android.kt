package com.calypsan.listenup.client.design.util

import android.icu.text.DateFormat
import android.icu.util.TimeZone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.datetime.LocalDate
import java.util.Date

/** The date is formatted as its own midnight in UTC, read in UTC, so no zone can move it to the day before. */
@Composable
internal actual fun rememberDateFormatter(skeleton: String): (isoDate: String) -> String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale, skeleton) {
        val format = DateFormat.getInstanceForSkeleton(skeleton, locale).apply { timeZone = TimeZone.GMT_ZONE }
        ({ isoDate: String -> format.format(Date(LocalDate.parse(isoDate).toEpochDays() * MILLIS_PER_DAY)) })
    }
}

private const val MILLIS_PER_DAY = 86_400_000L
