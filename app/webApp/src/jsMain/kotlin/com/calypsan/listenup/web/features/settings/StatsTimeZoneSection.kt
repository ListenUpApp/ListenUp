package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.SwitchField
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * The Listening stats section's rows: the Set time zone automatically switch, then the zone listening days are counted
 * in — this browser's while the switch is on, shown but not changeable — which opens [TimeZoneDialog]. Worded as
 * en.json's `settings.time_zone_*`, with "browser" for "device".
 *
 * A manual zone the tz database doesn't know is still named, by the city in its id, rather than shown as this
 * browser's: the days are counted in it, not here.
 */
@Composable
internal fun StatsTimeZoneRows(
    statsTimeZone: StatsTimeZone,
    deviceZone: TimeZoneEntry?,
    onZone: (StatsTimeZone) -> Unit,
    onAutomatic: (Boolean) -> Unit,
) {
    val manual = statsTimeZone as? StatsTimeZone.Manual
    val label = remember(statsTimeZone, deviceZone) { statsZoneLabel(statsTimeZone, deviceZone) }
    var picking by remember { mutableStateOf(false) }

    SettingRow(SettingId.TIME_ZONE_AUTOMATIC, "set-switch") {
        SwitchField(
            label = "Set time zone automatically",
            checked = manual == null,
            onChange = onAutomatic,
            describedBy = AUTOMATIC_HINT_ID,
        )
        Span(attrs = {
            classes("set-switch-d")
            attr("id", AUTOMATIC_HINT_ID)
        }) { Text(AUTOMATIC_ZONE_HINT) }
    }
    label?.let { zone ->
        SettingRow(SettingId.TIME_ZONE) {
            Div(attrs = {
                classes("set-zone")
                if (manual == null) classes("off")
            }) {
                Span(attrs = {
                    classes("set-zone-k")
                    attr("id", ZONE_LABEL_ID)
                }) { Text("Time zone") }
                Button(
                    kind = ButtonKind.Secondary,
                    size = ButtonSize.Sm,
                    enabled = manual != null,
                    onClick = { picking = true },
                    attrs = {
                        attr("aria-haspopup", "dialog")
                        attr("aria-labelledby", "$ZONE_LABEL_ID $ZONE_VALUE_ID")
                    },
                ) {
                    Span(attrs = { attr("id", ZONE_VALUE_ID) }) { Text(zone) }
                    Icon(WebIcon.ChevronDown, size = CHEVRON_SIZE)
                }
            }
        }
    }
    if (picking) {
        val entries = remember { TimeZoneCatalog.entries() }
        TimeZoneDialog(
            entries = entries,
            currentId = manual?.zoneId ?: deviceZone?.id,
            deviceZone = deviceZone,
            onPick = { id ->
                picking = false
                onZone(StatsTimeZone.Manual(id))
            },
            onDismiss = { picking = false },
        )
    }
}

/**
 * The notes under the section: what the setting governs, then — when the chosen zone isn't this browser's — where each
 * one is.
 */
internal fun statsTimeZoneFooter(
    statsTimeZone: StatsTimeZone,
    deviceZone: TimeZoneEntry?,
): List<String> {
    val rule =
        "Sets where your day starts for streaks and listening stats. Clock times and bedtime follow this browser. " +
            "Syncs to your other devices."
    val chosen = (statsTimeZone as? StatsTimeZone.Manual)?.zoneId?.let(TimeZoneCatalog::entry)
    val away =
        ifOrNull(chosen != null && deviceZone != null && chosen.id != deviceZone.id) {
            "This browser is in ${deviceZone.city} (${deviceZone.offsetLabel}). Your listening days start at " +
                "midnight in ${chosen.city} (${chosen.offsetLabel})."
        }
    return listOfNotNull(rule, away)
}

/** The zone the Time zone row names, or null when there is none to name and so no row. */
internal fun statsZoneLabel(
    statsTimeZone: StatsTimeZone,
    deviceZone: TimeZoneEntry?,
): String? {
    val zoneId = (statsTimeZone as? StatsTimeZone.Manual)?.zoneId ?: return deviceZone?.let(::zoneLabel)
    return TimeZoneCatalog.entry(zoneId)?.let(::zoneLabel) ?: zoneId.substringAfterLast('/').replace('_', ' ')
}

/** A zone as the row names it: `Tokyo · GMT+9`. */
private fun zoneLabel(zone: TimeZoneEntry): String = "${zone.city} · ${zone.offsetLabel}"

internal const val AUTOMATIC_ZONE_HINT = "Use this browser’s time zone"

private const val AUTOMATIC_HINT_ID = "set-tz-auto-d"

private const val ZONE_LABEL_ID = "set-tz-k"

private const val ZONE_VALUE_ID = "set-tz-v"

private const val CHEVRON_SIZE = 16
