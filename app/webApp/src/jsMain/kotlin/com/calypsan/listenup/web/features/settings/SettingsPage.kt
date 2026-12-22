package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.domain.VolumeBoostLimits
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.features.nowplaying.formatBoost
import com.calypsan.listenup.web.design.CheckboxField
import com.calypsan.listenup.web.design.SelectField
import com.calypsan.listenup.web.design.SelectOption
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * Settings — the preferences a browser can actually keep.
 *
 * Dynamic colours are Android's wallpaper palette, Wi-Fi-only downloads need machinery web does not
 * have, and haptics need hardware. Each is omitted rather than shown disabled: a control that cannot keep its promise
 * is the same lie as a screen that reports success
 * it did not have, and this app has spent a lot of effort not telling that one.
 *
 * Ignore articles when sorting is the Library Sort menu's Ignore “A”, “An”, “The”: one preference, offered in both
 * places. The Library reads it again each time it is shown, so the two always agree.
 *
 * The default sleep timer is offered because the sleep sheet starts from it (see
 * [com.calypsan.listenup.web.features.nowplaying.SleepTimerPicker]). Bedtime sits beside it, in the Sleep timer
 * section: the browser plays books too, so the hours it keeps apply here as on the phone (see [BedtimeRows]).
 *
 * Listening stats holds the zone listening days are counted in (see [StatsTimeZoneRows]): this browser's, or one
 * chosen for every device.
 *
 * Volume boost is no longer among them: `WebGainStage` amplifies through a Web Audio gain node, so
 * the number set here reaches this browser's own speakers rather than only the listener's phone.
 *
 * [search] sits under the heading. While it has something to say, its results stand in for the sections; every row
 * here is a [SettingRow], so a result can lead to it.
 *
 * The synced/local split is real and worth saying out loud — playback defaults follow the reader to
 * their phone, appearance and library display stay on this browser — so each section says which it
 * is rather than leaving someone to discover it by changing a phone and watching nothing happen.
 */
@Composable
fun SettingsPage(
    state: SettingsUiState,
    search: SettingsSearch,
    onThemeMode: (ThemeMode) -> Unit,
    onDefaultSpeed: (Float) -> Unit,
    onDefaultBoost: (Float) -> Unit,
    onSkipForward: (Int) -> Unit,
    onSkipBackward: (Int) -> Unit,
    onDefaultSleep: (Int?) -> Unit,
    onBedtimeEnabled: (Boolean) -> Unit,
    onBedtimeWindow: (startMinute: Int, endMinute: Int) -> Unit,
    onBedtimeLength: (SleepTimerMode) -> Unit,
    onStatsTimeZone: (StatsTimeZone) -> Unit,
    onStatsTimeZoneAutomatic: (Boolean) -> Unit,
    onAutoRewind: (Boolean) -> Unit,
    onIgnoreTitleArticles: (Boolean) -> Unit,
    onHideSingleBookSeries: (Boolean) -> Unit,
    onOpenDevices: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenLicences: () -> Unit,
    hardcoverRow: HardcoverRowState? = null,
    onOpenHardcover: () -> Unit,
    canCurateLibrary: Boolean = false,
    onOpenCategories: () -> Unit,
    onDownloadLogs: (() -> Unit)? = null,
) {
    Div(attrs = { classes("set") }) {
        PageHeader(title = "Settings")

        // Above the skeleton too: what can be found does not wait for what each setting is set to.
        SettingsSearchArea(search)
        if (search.isSearching) return@Div

        if (state.isLoading) {
            Div(attrs = { classes("skel", "set-skel") })
            return@Div
        }

        Section("Appearance", "Kept on this browser.") {
            SettingRow(SettingId.THEME) {
                SelectField(
                    label = "Theme",
                    value = state.themeMode.name,
                    options = THEME_OPTIONS,
                    onSelect = { raw -> onThemeMode(themeModeOf(raw.orEmpty())) },
                )
            }
        }

        PlaybackSection(
            state = state,
            onDefaultSpeed = onDefaultSpeed,
            onDefaultBoost = onDefaultBoost,
            onSkipBackward = onSkipBackward,
            onSkipForward = onSkipForward,
            onAutoRewind = onAutoRewind,
        )

        // The default timer and bedtime together, as every platform groups them, with bedtime's rule under the group
        // while bedtime is on: with it off there are no hours for the rule to describe. No note above: the footer's
        // last sentence says it syncs.
        Section(
            "Sleep timer",
            null,
            footer =
                listOfNotNull(
                    ifOrNull(state.bedtime.enabled) {
                        "During these hours, pressing play starts a sleep timer. Cancel it to stay up; it comes back " +
                            "tomorrow. Syncs to your other devices."
                    },
                ),
        ) {
            // Off is the empty choice; the rest is the shared ladder, plus a value set on another device.
            SettingRow(SettingId.DEFAULT_SLEEP_TIMER) {
                SelectField(
                    label = "Default sleep timer",
                    value = state.defaultSleepTimerMin?.toString(),
                    options = sleepOptions(state.defaultSleepTimerMin),
                    emptyLabel = "Off",
                    onSelect = { raw -> onDefaultSleep(raw?.toIntOrNull()) },
                )
            }
            BedtimeRows(
                bedtime = state.bedtime,
                defaultSleepMinutes = state.defaultSleepTimerMin,
                onEnabled = onBedtimeEnabled,
                onWindow = onBedtimeWindow,
                onLength = onBedtimeLength,
            )
        }

        // Categories is the server's, shared by everyone, so it leads the section — above the note
        // that says the sorting below it is kept on this browser. Only for those who may curate the
        // library: the server refuses merge and delete to anyone else.
        val categories: (@Composable () -> Unit)? =
            if (canCurateLibrary) {
                { SettingRow(SettingId.CATEGORIES) { CategoriesEntry(onOpenCategories) } }
            } else {
                null
            }
        Section("Library", "Kept on this browser.", lead = categories) {
            SettingRow(SettingId.IGNORE_ARTICLES) {
                CheckboxField(
                    label = "Ignore articles when sorting",
                    checked = state.ignoreTitleArticles,
                    onChange = onIgnoreTitleArticles,
                )
            }
            SettingRow(SettingId.HIDE_SINGLE_BOOK_SERIES) {
                CheckboxField(
                    label = "Hide series that contain only one book",
                    checked = state.hideSingleBookSeries,
                    onChange = onHideSingleBookSeries,
                )
            }
        }

        // No note above: the footer's rule ends by saying it syncs, as the Sleep timer section's does.
        Section(
            "Listening stats",
            null,
            footer = statsTimeZoneFooter(state.statsTimeZone, state.deviceZone),
        ) {
            StatsTimeZoneRows(
                statsTimeZone = state.statsTimeZone,
                deviceZone = state.deviceZone,
                onZone = onStatsTimeZone,
                onAutomatic = onStatsTimeZoneAutomatic,
            )
        }

        Section("Account", null) {
            SettingRow(SettingId.DEVICES) {
                Button(kind = ButtonKind.Secondary, onClick = { onOpenDevices() }) {
                    Text("Devices you are signed in on")
                }
            }
            SettingRow(SettingId.NOTIFICATIONS) {
                Button(
                    kind = ButtonKind.Secondary,
                    onClick = { onOpenNotifications() },
                ) { Text("Which notifications reach you") }
            }
            hardcoverRow?.let { row -> SettingRow(SettingId.HARDCOVER) { HardcoverEntry(row, onOpenHardcover) } }
        }

        Section("About", null) {
            Row(SettingId.APP_VERSION, "App version", state.appVersion)
            Row(SettingId.SERVER_ADDRESS, "Server", state.serverUrl ?: "Not configured")
            state.serverVersion?.let { Row(SettingId.SERVER_VERSION, "Server version", it) }
            SettingRow(SettingId.LICENSES) {
                Button(kind = ButtonKind.Secondary, onClick = { onOpenLicences() }) { Text("Open source licenses") }
            }
            onDownloadLogs?.let { SettingRow(SettingId.LOGS) { DownloadLogsEntry(it) } }
        }
    }
}

/** How a book plays unless it has settings of its own. */
@Composable
private fun PlaybackSection(
    state: SettingsUiState,
    onDefaultSpeed: (Float) -> Unit,
    onDefaultBoost: (Float) -> Unit,
    onSkipBackward: (Int) -> Unit,
    onSkipForward: (Int) -> Unit,
    onAutoRewind: (Boolean) -> Unit,
) {
    Section("Playback", "Follows you to your other devices.") {
        SettingRow(SettingId.DEFAULT_SPEED) {
            SelectField(
                label = "Default speed",
                value = speedKey(state.defaultPlaybackSpeed),
                options = speedOptions(state.defaultPlaybackSpeed),
                onSelect = { raw -> raw?.toFloatOrNull()?.let(onDefaultSpeed) },
            )
        }
        // Offered because the browser can now act on it: `WebGainStage` amplifies through a
        // Web Audio gain node, so this number reaches the speakers rather than being stored
        // for other devices to honour.
        SettingRow(SettingId.DEFAULT_VOLUME_BOOST) {
            SelectField(
                label = "Default volume boost",
                value = boostKey(state.defaultVolumeBoostDb),
                options = BOOST_OPTIONS,
                onSelect = { raw -> raw?.toFloatOrNull()?.let(onDefaultBoost) },
            )
        }
        SettingRow(SettingId.SKIP_BACKWARD) {
            SelectField(
                label = "Skip back",
                value = state.defaultSkipBackwardSec.toString(),
                options = skipOptions(PlaybackPresets.skipBackwardChoicesIncluding(state.defaultSkipBackwardSec)),
                onSelect = { raw -> raw?.toIntOrNull()?.let(onSkipBackward) },
            )
        }
        SettingRow(SettingId.SKIP_FORWARD) {
            SelectField(
                label = "Skip forward",
                value = state.defaultSkipForwardSec.toString(),
                options = skipOptions(PlaybackPresets.skipForwardChoicesIncluding(state.defaultSkipForwardSec)),
                onSelect = { raw -> raw?.toIntOrNull()?.let(onSkipForward) },
            )
        }
        SettingRow(SettingId.AUTO_REWIND) {
            CheckboxField(
                label = "Rewind a little when you come back to a book",
                checked = state.autoRewindEnabled,
                onChange = onAutoRewind,
            )
        }
    }
}

/**
 * Settings → Account → Hardcover: a title and where the connection stands, so the state is readable
 * without opening the page. Called only with a row — a null row is no entry at all.
 */
@Composable
private fun HardcoverEntry(
    row: HardcoverRowState,
    onOpen: () -> Unit,
) {
    Button(attrs = {
        classes("set-link")
        attr("type", TYPE_BUTTON)
        onClick { onOpen() }
    }) {
        Span(attrs = { classes("set-link-t") }) { Text("Hardcover") }
        Span(attrs = { classes("set-link-sub") }) { Text(hardcoverSubtitle(row)) }
    }
}

/** Settings → Library → Categories, worded as `common.categories` and `admin.categories_curate_subtitle`. */
@Composable
private fun CategoriesEntry(onOpen: () -> Unit) {
    Button(attrs = {
        classes("set-link")
        attr("type", TYPE_BUTTON)
        onClick { onOpen() }
    }) {
        Span(attrs = { classes("set-link-t") }) { Text("Categories") }
        Span(attrs = { classes("set-link-sub") }) { Text(CATEGORIES_HINT) }
    }
}

/**
 * Settings → About → Download logs: Android's "Share logs" as a browser can offer it — the recent
 * log arrives as a file. The second line is `settings.share_logs_subtitle`, worded as every platform.
 */
@Composable
private fun DownloadLogsEntry(onDownload: () -> Unit) {
    Button(attrs = {
        classes("set-link")
        attr("type", TYPE_BUTTON)
        onClick { onDownload() }
    }) {
        Span(attrs = { classes("set-link-t") }) { Text("Download logs") }
        Span(attrs = { classes("set-link-sub") }) { Text(LOGS_HINT) }
    }
}

/** The entry's second line, from en.json's `hardcover.row_subtitle_*`. */
internal fun hardcoverSubtitle(row: HardcoverRowState): String =
    when (row) {
        HardcoverRowState.NotConnected -> "Share what you finish with Hardcover"
        is HardcoverRowState.Connected -> "Connected as ${row.username}"
        HardcoverRowState.Connecting -> "Waiting for you to approve on Hardcover"
        HardcoverRowState.NeedsAttention -> "Needs reconnecting"
    }

@Composable
private fun Section(
    heading: String,
    note: String?,
    lead: (@Composable () -> Unit)? = null,
    footer: List<String> = [],
    content: @Composable () -> Unit,
) {
    Div(attrs = { classes("set-section") }) {
        H2(attrs = { classes("set-section-h") }) { Text(heading) }
        // What the note does not cover goes above it, so the note only ever speaks for what follows.
        lead?.let { Div(attrs = { classes("set-fields") }) { it() } }
        // Says where a setting lives before it is changed, not after.
        note?.let { P(attrs = { classes("set-section-note") }) { Text(it) } }
        Div(attrs = { classes("set-fields") }) { content() }
        // The rule the section's controls share, read after them.
        footer.forEach { P(attrs = { classes("set-section-note") }) { Text(it) } }
    }
}

@Composable
private fun Row(
    id: SettingId,
    label: String,
    value: String,
) {
    SettingRow(id, "set-row") {
        Span(attrs = { classes("set-row-k") }) { Text(label) }
        Span(attrs = { classes("set-row-v", "mono") }) { Text(value) }
    }
}

private const val TYPE_BUTTON = "button"

/** Under Categories: `admin.categories_curate_subtitle`. */
internal const val CATEGORIES_HINT = "Merge and delete genres for everyone"

/** Under Download logs: `settings.share_logs_subtitle`. */
internal const val LOGS_HINT = "Export recent app logs for troubleshooting"

/** The theme choices, in the order someone reasons about them: follow, then override. */
private val THEME_OPTIONS =
    [
        SelectOption(ThemeMode.SYSTEM.name, "Match my system"),
        SelectOption(ThemeMode.LIGHT.name, "Light"),
        SelectOption(ThemeMode.DARK.name, "Dark"),
    ]

/**
 * An unrecognised stored value falls back to following the system.
 *
 * The `<select>` can only offer what is listed above, so this is defence against a value that
 * arrived some other way — and "follow the system" is the answer least likely to surprise.
 */
internal fun themeModeOf(raw: String): ThemeMode = ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM

/** The shared ladder, plus a speed set on another device, so the select always has a chosen row. */
private fun speedOptions(current: Float): List<SelectOption> =
    PlaybackPresets.speedChoicesIncluding(current).map { speed ->
        SelectOption(speedKey(speed), PlaybackPresets.speedLabel(speed))
    }

/** The shared sleep-timer ladder, plus a value set on another device, so the select always has a chosen row. */
private fun sleepOptions(current: Int?): List<SelectOption> =
    SleepTimerChoices.defaultChoicesIncluding(current).filterNotNull().map { minutes ->
        SelectOption(minutes.toString(), SleepTimerMode.Duration(minutes).label)
    }

/** One direction's shared choices, plus a length set on another device, so the select always has a chosen row. */
private fun skipOptions(seconds: List<Int>): List<SelectOption> =
    seconds.map { SelectOption(it.toString(), "$it seconds") }

/** The same ladder the player's boost picker offers, from the contract both of them read. */
private val BOOST_OPTIONS =
    VolumeBoostLimits.PRESETS_DB.map { boost -> SelectOption(boostKey(boost), formatBoost(boost)) }

/** A boost as its own `<option>` value — round-tripped through `toFloat`, so it must parse back. */
internal fun boostKey(boostDb: Float): String = boostDb.toString()

/** A speed as its own `<option>` value — round-tripped through `toFloat`, so it must parse back. */
internal fun speedKey(speed: Float): String = speed.toString()
