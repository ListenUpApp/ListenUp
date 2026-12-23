package com.calypsan.listenup.web.features.settings

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.PlaybackPresets
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.web.loadTimeZoneDatabase
import io.kotest.core.spec.style.FunSpec
import kotlinx.browser.document
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node
import org.w3c.dom.asList
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event

/** A speed off the ladder's default rung, so a control that ignores its input cannot pass. */
private const val CHOSEN_SPEED = 1.5f

/** A skip interval that is neither of the two defaults (10 back, 30 forward). */
private const val CHOSEN_SKIP_SEC = 15

/** A forward skip between two rungs of the shared list (another device may have set any length). */
private const val OFF_LADDER_FORWARD_SEC = 25

/** A boost off the floor, so a control that ignores its input cannot pass. */
private const val CHOSEN_BOOST_DB = 6f

/** Index of each `<select>` in render order: theme, speed, boost, skip back, skip forward. */
private const val THEME_SELECT = 0

private const val SPEED_SELECT = 1

private const val BOOST_SELECT = 2

private const val SKIP_BACK_SELECT = 3

private const val SKIP_FORWARD_SELECT = 4

private const val SLEEP_SELECT = 5

private const val CHOSEN_SLEEP_MIN = 45

private const val OFF_LADDER_SLEEP_MIN = 20

/** Index of the Sleep after `<select>`, which follows the default sleep timer while bedtime is on. */
private const val SLEEP_AFTER_SELECT = 6

/** Bedtime on, with the stock hours (22:00–07:00) and length (30 min). */
private val BEDTIME_ON = SettingsUiState(isLoading = false, bedtime = BedtimeSettings.DEFAULT.copy(enabled = true))

private fun bedtimeOn(
    startMinute: Int,
    endMinute: Int,
): SettingsUiState = BEDTIME_ON.copy(bedtime = BEDTIME_ON.bedtime.copy(window = BedtimeWindow(startMinute, endMinute)))

/** The page's time inputs, Starts then Ends. */
private fun HTMLElement.timeInputs(): List<HTMLInputElement> = querySelectorAll("input[type=time]").asList().map { it as HTMLInputElement }

/** Type into an input as the browser reports it: the value, then a bubbling `input` event. */
private fun HTMLInputElement.enter(value: String) {
    this.value = value
    dispatchEvent(Event("input", eventInit()))
}

/** [enter], as a reader does it: focus first, and focus elsewhere after. */
private fun HTMLInputElement.enterAndLeave(value: String) {
    focus()
    enter(value)
    blur()
}

/** The `role=switch` input whose label reads [label]. */
private fun HTMLElement.switchLabelled(label: String): HTMLInputElement =
    querySelectorAll("label.sw")
        .asList()
        .map { it as HTMLElement }
        .first { it.querySelector(".sw-lb")?.textContent == label }
        .querySelector("input[role=switch]") as HTMLInputElement

/** The Bedtime switch. */
private fun HTMLElement.bedtimeSwitch(): HTMLInputElement = switchLabelled("Bedtime")

/** The Set time zone automatically switch. */
private fun HTMLElement.automaticZoneSwitch(): HTMLInputElement = switchLabelled("Set time zone automatically")

/** The button that opens the zone dialog. */
private fun HTMLElement.zoneButton(): HTMLButtonElement = querySelector("button[aria-haspopup=dialog]") as HTMLButtonElement

/** This browser's zone in the stats specs, with a fixed offset so the label does not move with the season. */
private val LONDON = TimeZoneEntry("Europe/London", "London", "Europe", "GMT+0")

private val AUTOMATIC_IN_LONDON = SettingsUiState(isLoading = false, deviceZone = LONDON)

@Composable
private fun page(
    state: SettingsUiState = SettingsUiState(isLoading = false),
    onThemeMode: (ThemeMode) -> Unit = {},
    onDefaultSpeed: (Float) -> Unit = {},
    onDefaultBoost: (Float) -> Unit = {},
    onSkipForward: (Int) -> Unit = {},
    onSkipBackward: (Int) -> Unit = {},
    onDefaultSleep: (Int?) -> Unit = {},
    onBedtimeEnabled: (Boolean) -> Unit = {},
    onBedtimeWindow: (Int, Int) -> Unit = { _, _ -> },
    onBedtimeLength: (SleepTimerMode) -> Unit = {},
    onStatsTimeZone: (StatsTimeZone) -> Unit = {},
    onStatsTimeZoneAutomatic: (Boolean) -> Unit = {},
    onAutoRewind: (Boolean) -> Unit = {},
    onIgnoreTitleArticles: (Boolean) -> Unit = {},
    onHideSingleBookSeries: (Boolean) -> Unit = {},
    onOpenDevices: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    hardcoverRow: HardcoverRowState? = null,
    onOpenHardcover: () -> Unit = {},
    canCurateLibrary: Boolean = false,
    onOpenCategories: () -> Unit = {},
    onDownloadLogs: (() -> Unit)? = null,
) {
    testSettingsPage(
        state = state,
        onThemeMode = onThemeMode,
        onDefaultSpeed = onDefaultSpeed,
        onDefaultBoost = onDefaultBoost,
        onSkipForward = onSkipForward,
        onSkipBackward = onSkipBackward,
        onDefaultSleep = onDefaultSleep,
        onBedtimeEnabled = onBedtimeEnabled,
        onBedtimeWindow = onBedtimeWindow,
        onBedtimeLength = onBedtimeLength,
        onStatsTimeZone = onStatsTimeZone,
        onStatsTimeZoneAutomatic = onStatsTimeZoneAutomatic,
        onAutoRewind = onAutoRewind,
        onIgnoreTitleArticles = onIgnoreTitleArticles,
        onHideSingleBookSeries = onHideSingleBookSeries,
        onOpenDevices = onOpenDevices,
        onOpenNotifications = onOpenNotifications,
        hardcoverRow = hardcoverRow,
        onOpenHardcover = onOpenHardcover,
        canCurateLibrary = canCurateLibrary,
        onOpenCategories = onOpenCategories,
        onDownloadLogs = onDownloadLogs,
    )
}

/** Pick an option by value and fire the change the browser would. */
private fun select(
    host: HTMLElement,
    index: Int,
    value: String,
) {
    val el = host.querySelectorAll("select").item(index) as HTMLSelectElement
    el.value = value
    el.dispatchEvent(Event("change", eventInit()))
}

private fun eventInit(): dynamic {
    val init: dynamic = js("({})")
    init.bubbles = true
    return init
}

/**
 * Settings' contract, and mostly its omissions.
 *
 * The page's job is as much about what it refuses to render as what it shows: five of the shared
 * ViewModel's twelve controls cannot be honoured in a browser, and a toggle that silently does
 * nothing is the failure this codebase works hardest to avoid.
 */
class SettingsPageTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }
        beforeSpec { loadTimeZoneDatabase() }

        test("the four sections a browser can keep are all present") {
            val host = mounts.mount { page() }

            val text = host.textContent.orEmpty()
            text shouldContain "Appearance"
            text shouldContain "Playback"
            text shouldContain "Library"
            text shouldContain "About"
        }

        // The words every platform uses (`settings.open_source_licenses` in the shared strings).
        test("the licenses entry reads as the other platforms do") {
            val host = mounts.mount { page() }

            host.textContent.orEmpty() shouldContain "Open source licenses"
        }

        test("nothing a browser cannot honour is offered") {
            // Each of these has a real control on Android. Rendering one here — even disabled —
            // would promise something the browser has no way to deliver.
            val host = mounts.mount { page() }

            val text = host.textContent.orEmpty()
            text shouldNotContain "Dynamic"
            text shouldNotContain "Wi-Fi"
            text shouldNotContain "Haptic"
        }

        test("Ignore articles when sorting shows the preference and reports a change") {
            val chosen = mutableListOf<Boolean>()
            val host =
                mounts.mount {
                    page(
                        SettingsUiState(isLoading = false, ignoreTitleArticles = true),
                        onIgnoreTitleArticles = { chosen += it },
                    )
                }
            val box =
                host
                    .querySelectorAll("label.f-check")
                    .asList()
                    .map { it as HTMLElement }
                    .first { it.textContent == "Ignore articles when sorting" }
                    .querySelector("input") as HTMLInputElement

            box.checked shouldBe true
            box.click()

            chosen shouldBe [false]
        }

        test("Listening stats: Automatic shows this browser's zone, not changeable, and the rule it sets") {
            val host = mounts.mount { page(state = AUTOMATIC_IN_LONDON) }

            val text = host.textContent.orEmpty()
            text shouldContain "Listening stats"
            host.automaticZoneSwitch().checked shouldBe true
            text shouldContain "Use this browser’s time zone"
            host.zoneButton().textContent shouldBe "London · GMT+0"
            host.zoneButton().disabled shouldBe true
            text shouldContain
                "Sets where your day starts for streaks and listening stats. Clock times and bedtime follow this " +
                "browser. Syncs to your other devices."
            text shouldNotContain "This browser is in"
        }

        test("the Set time zone automatically switch reports the change to the view model") {
            val toggled = mutableListOf<Boolean>()
            val host = mounts.mount { page(state = AUTOMATIC_IN_LONDON, onStatsTimeZoneAutomatic = { toggled += it }) }

            host.automaticZoneSwitch().click()

            toggled shouldBe [false]
        }

        test("a manual zone away from this browser's names both, and the zone can be changed") {
            val tokyo = AUTOMATIC_IN_LONDON.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))
            val host = mounts.mount { page(state = tokyo) }

            host.automaticZoneSwitch().checked shouldBe false
            host.zoneButton().textContent shouldBe "Tokyo · GMT+9"
            host.zoneButton().disabled shouldBe false
            host.textContent.orEmpty() shouldContain
                "This browser is in London (GMT+0). Your listening days start at midnight in Tokyo (GMT+9)."
        }

        test("a manual zone that is this browser's own says nothing about being away") {
            val home = AUTOMATIC_IN_LONDON.copy(statsTimeZone = StatsTimeZone.Manual("Europe/London"))
            val host = mounts.mount { page(state = home) }

            host.textContent.orEmpty() shouldNotContain "This browser is in"
        }

        test("the zone button opens the zone dialog, and a pick there becomes the manual zone") {
            val zones = mutableListOf<StatsTimeZone>()
            val tokyo = AUTOMATIC_IN_LONDON.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))
            val host = mounts.mount { page(state = tokyo, onStatsTimeZone = { zones += it }) }

            host.zoneButton().click()
            awaitFrame()
            val option =
                document
                    .querySelectorAll("dialog [role=option]")
                    .asList()
                    .map { it as HTMLElement }
                    .first { it.querySelector(".tz-city")?.textContent == "Lisbon" }
            option.click()
            awaitFrame()

            zones shouldBe [StatsTimeZone.Manual("Europe/Lisbon")]
            document.querySelector("dialog").shouldBeNull()
        }

        test("each section says whether a setting travels or stays") {
            // The synced/local split is invisible until it surprises you — changing a phone setting
            // and watching this browser ignore it, or the reverse.
            val host = mounts.mount { page() }

            host.textContent.orEmpty() shouldContain "Follows you to your other devices."
            host.textContent.orEmpty() shouldContain "Kept on this browser."
        }

        test("choosing a theme reports the mode, not the label") {
            var chosen: ThemeMode? = null
            val host = mounts.mount { page(onThemeMode = { chosen = it }) }

            select(host, index = THEME_SELECT, value = "DARK")

            chosen shouldBe ThemeMode.DARK
        }

        test("a stored theme value this build does not know falls back to following the system") {
            // Defence against a value that arrived some other way — an older build, a hand-edited
            // store. Following the system is the answer least likely to surprise.
            themeModeOf("BANANA") shouldBe ThemeMode.SYSTEM
            themeModeOf("DARK") shouldBe ThemeMode.DARK
        }

        test("the speed picker round-trips through the value it renders") {
            // The option's value is parsed straight back to a Float. If the two ever disagree the
            // control silently stops reporting anything.
            var speed: Float? = null
            val host = mounts.mount { page(onDefaultSpeed = { speed = it }) }

            select(host, index = SPEED_SELECT, value = speedKey(CHOSEN_SPEED))

            speed shouldBe CHOSEN_SPEED
        }

        test("the boost picker round-trips through the value it renders") {
            // Boost joined this page only once `WebGainStage` could act on the number. Same
            // round-trip risk as the speed control: the option's value is parsed straight back to
            // a Float, and a disagreement makes the control silently stop reporting.
            var boost: Float? = null
            val host = mounts.mount { page(onDefaultBoost = { boost = it }) }

            select(host, index = BOOST_SELECT, value = boostKey(CHOSEN_BOOST_DB))

            boost shouldBe CHOSEN_BOOST_DB
        }

        test("the default sleep timer reports minutes, and Off reports none") {
            val chosen = mutableListOf<Int?>()
            val host =
                mounts.mount {
                    page(state = SettingsUiState(isLoading = false, defaultSleepTimerMin = CHOSEN_SLEEP_MIN), onDefaultSleep = {
                        chosen +=
                            it
                    })
                }

            host.textContent.orEmpty() shouldContain "Default sleep timer"
            select(host, index = SLEEP_SELECT, value = "30")
            select(host, index = SLEEP_SELECT, value = "")

            chosen shouldBe [30, null]
        }

        test("a default sleep timer set on another device is a chosen row, not a blank select") {
            val host =
                mounts.mount {
                    page(state = SettingsUiState(isLoading = false, defaultSleepTimerMin = OFF_LADDER_SLEEP_MIN))
                }

            val sleep = host.querySelectorAll("select").item(SLEEP_SELECT) as HTMLSelectElement
            sleep.value shouldBe OFF_LADDER_SLEEP_MIN.toString()
        }

        test("Bedtime is off by default, with no hours to set") {
            val host = mounts.mount { page() }

            host.bedtimeSwitch().checked shouldBe false
            host.textContent.orEmpty() shouldContain "Turn on to start a sleep timer automatically during the hours you choose."
            host.timeInputs().size shouldBe 0
            host.textContent.orEmpty() shouldNotContain "During these hours"
        }

        test("the Bedtime switch reports the change to the view model") {
            val toggled = mutableListOf<Boolean>()
            val host = mounts.mount { page(onBedtimeEnabled = { toggled += it }) }

            host.bedtimeSwitch().click()

            toggled shouldBe [true]
        }

        test("bedtime on shows its hours as 24-hour values, the next-day note, and Sleep after") {
            val host = mounts.mount { page(state = BEDTIME_ON) }

            host.bedtimeSwitch().checked shouldBe true
            host.textContent.orEmpty() shouldContain "Starts a sleep timer when you press play"
            host.timeInputs().map { it.value } shouldBe ["22:00", "07:00"]
            host.textContent.orEmpty() shouldContain "Next day"
            (host.querySelectorAll("select").item(SLEEP_AFTER_SELECT) as HTMLSelectElement).value shouldBe "30"
            host.textContent.orEmpty() shouldContain
                "During these hours, pressing play starts a sleep timer. Cancel it to stay up; it comes back tomorrow."
        }

        test("an end later than the start the same day says nothing about the next day") {
            val host = mounts.mount { page(state = bedtimeOn(startMinute = 13 * 60, endMinute = 14 * 60)) }

            host.timeInputs().map { it.value } shouldBe ["13:00", "14:00"]
            host.textContent.orEmpty() shouldNotContain "Next day"
        }

        test("changing a time reports the new window in minutes of the day") {
            val windows = mutableListOf<Pair<Int, Int>>()
            val host = mounts.mount { page(state = BEDTIME_ON, onBedtimeWindow = { start, end -> windows += start to end }) }

            host.timeInputs()[0].enterAndLeave("21:30")
            host.timeInputs()[1].enterAndLeave("06:15")

            windows shouldBe [21 * 60 + 30 to 7 * 60, 21 * 60 + 30 to 6 * 60 + 15]
        }

        test("an end equal to the start says why and is not saved") {
            val windows = mutableListOf<Pair<Int, Int>>()
            val host = mounts.mount { page(state = BEDTIME_ON, onBedtimeWindow = { start, end -> windows += start to end }) }

            host.timeInputs()[1].enterAndLeave("22:00")
            awaitFrame()

            windows shouldBe emptyList()
            host.textContent.orEmpty() shouldContain "Can’t be the same as the start"
            host.timeInputs()[1].getAttribute("aria-invalid") shouldBe "true"
            host.textContent.orEmpty() shouldNotContain "Next day"

            host.timeInputs()[1].enterAndLeave("06:00")
            awaitFrame()

            windows shouldBe [22 * 60 to 6 * 60]
            host.textContent.orEmpty() shouldNotContain "Can’t be the same as the start"
        }

        test("a half-typed time is not a window") {
            val windows = mutableListOf<Pair<Int, Int>>()
            val host = mounts.mount { page(state = BEDTIME_ON, onBedtimeWindow = { start, end -> windows += start to end }) }

            host.timeInputs()[0].enterAndLeave("")

            windows shouldBe emptyList()
        }

        test("Sleep after offers the sleep panel's lengths and reports the one picked") {
            val lengths = mutableListOf<SleepTimerMode>()
            val host = mounts.mount { page(state = BEDTIME_ON, onBedtimeLength = { lengths += it }) }

            val sleepAfter = host.querySelectorAll("select").item(SLEEP_AFTER_SELECT) as HTMLSelectElement
            sleepAfter.options.asList().map { it.textContent } shouldBe
                ["End of chapter", "15 min", "30 min", "45 min", "1 hour", "2 hours", "Custom"]
            select(host, index = SLEEP_AFTER_SELECT, value = "end-of-chapter")
            select(host, index = SLEEP_AFTER_SELECT, value = "45")

            lengths shouldBe [SleepTimerMode.EndOfChapter, SleepTimerMode.Duration(45)]
        }

        test("Custom opens a minutes field, and Save reports that length") {
            val lengths = mutableListOf<SleepTimerMode>()
            val host = mounts.mount { page(state = BEDTIME_ON, onBedtimeLength = { lengths += it }) }

            select(host, index = SLEEP_AFTER_SELECT, value = "custom")
            awaitFrame()
            val minutes =
                host
                    .querySelectorAll("input[inputmode=numeric]")
                    .asList()
                    .single() as HTMLInputElement
            minutes.value shouldBe "30"
            minutes.enter("50")
            awaitFrame()
            val save =
                host
                    .querySelectorAll("button")
                    .asList()
                    .map { it as HTMLButtonElement }
                    .single { it.textContent.orEmpty().trim() == "Save" }
            save.click()

            lengths shouldBe [SleepTimerMode.Duration(50)]
        }

        test("a custom length set on another device is a chosen row") {
            val custom = BEDTIME_ON.copy(bedtime = BEDTIME_ON.bedtime.copy(length = SleepTimerMode.Duration(50)))
            val host = mounts.mount { page(state = custom) }

            (host.querySelectorAll("select").item(SLEEP_AFTER_SELECT) as HTMLSelectElement).value shouldBe "50"
        }

        test("skip intervals report seconds, not labels") {
            var back: Int? = null
            val host = mounts.mount { page(onSkipBackward = { back = it }) }

            select(host, index = SKIP_BACK_SELECT, value = CHOSEN_SKIP_SEC.toString())

            back shouldBe CHOSEN_SKIP_SEC
        }

        test("a skip length set on another device is a chosen row, not a blank select") {
            val host =
                mounts.mount {
                    page(state = SettingsUiState(isLoading = false, defaultSkipForwardSec = OFF_LADDER_FORWARD_SEC))
                }

            val forward = host.querySelectorAll("select").item(SKIP_FORWARD_SELECT) as HTMLSelectElement
            forward.value shouldBe OFF_LADDER_FORWARD_SEC.toString()
            forward.selectedIndex shouldBe
                PlaybackPresets.skipForwardChoicesIncluding(OFF_LADDER_FORWARD_SEC).indexOf(OFF_LADDER_FORWARD_SEC)
        }

        test("skip forward and skip back offer their own lists") {
            val host = mounts.mount { page(state = SettingsUiState(isLoading = false)) }

            fun values(index: Int) =
                (host.querySelectorAll("select").item(index) as HTMLSelectElement)
                    .options
                    .asList()
                    .map { (it as org.w3c.dom.HTMLOptionElement).value.toInt() }

            values(SKIP_FORWARD_SELECT) shouldBe PlaybackPresets.SKIP_FORWARD_SECONDS
            values(SKIP_BACK_SELECT) shouldBe PlaybackPresets.SKIP_BACKWARD_SECONDS
        }

        test("the current values are the ones selected") {
            val host =
                mounts.mount {
                    page(
                        state =
                            SettingsUiState(
                                isLoading = false,
                                themeMode = ThemeMode.DARK,
                                defaultSkipBackwardSec = CHOSEN_SKIP_SEC,
                            ),
                    )
                }

            (host.querySelectorAll("select").item(THEME_SELECT) as HTMLSelectElement).value shouldBe "DARK"
            (host.querySelectorAll("select").item(SKIP_BACK_SELECT) as HTMLSelectElement).value shouldBe CHOSEN_SKIP_SEC.toString()
        }

        test("a server with no version reported says nothing rather than saying null") {
            val host =
                mounts.mount { page(state = SettingsUiState(isLoading = false, serverUrl = "https://x", serverVersion = null)) }

            host.textContent.orEmpty() shouldContain "https://x"
            host.textContent.orEmpty() shouldNotContain "null"
        }

        test("the About section names this build's version, not the server's") {
            val host =
                mounts.mount {
                    page(state = SettingsUiState(isLoading = false, appVersion = "9.9.9", serverVersion = "0.1.0"))
                }

            host.textContent.orEmpty() shouldContain "App version"
            host.textContent.orEmpty() shouldContain "9.9.9"
        }

        test("while loading it shows a shape, not a form full of defaults") {
            // Every field has a default, so a form rendered before the real values arrive would show
            // confident wrong answers and invite someone to "correct" one.
            val host = mounts.mount { page(state = SettingsUiState(isLoading = true)) }

            host.querySelectorAll("select").length shouldBe 0
            host.querySelector(".set-skel").shouldNotBeNull()
        }

        test("the Hardcover entry is absent while the server offers no Hardcover") {
            // Null is both "not offered" and "not known yet" — either way there is nothing to open.
            val host = mounts.mount { page(hardcoverRow = null) }

            host.querySelector(".set-link") shouldBe null
            host.textContent.orEmpty() shouldNotContain "Hardcover"
        }

        test("the Hardcover entry says where the connection stands") {
            mapOf(
                HardcoverRowState.NotConnected to "Share what you finish with Hardcover",
                HardcoverRowState.Connected("simon") to "Connected as simon",
                HardcoverRowState.Connecting to "Waiting for you to approve on Hardcover",
                HardcoverRowState.NeedsAttention to "Needs reconnecting",
            ).forEach { [row, subtitle] ->
                val host = mounts.mount { page(hardcoverRow = row) }

                val entry = host.querySelector(".set-link").shouldNotBeNull()
                entry.querySelector(".set-link-t")?.textContent shouldBe "Hardcover"
                entry.querySelector(".set-link-sub")?.textContent shouldBe subtitle
            }
        }

        test("the Hardcover entry opens Hardcover") {
            var opened = 0
            val host =
                mounts.mount { page(hardcoverRow = HardcoverRowState.NotConnected, onOpenHardcover = { opened++ }) }

            (host.querySelector(".set-link") as HTMLElement).click()

            opened shouldBe 1
        }
        test("a curator's Library section opens Categories; nobody else sees it") {
            var opened = 0
            val curator = mounts.mount { page(canCurateLibrary = true, onOpenCategories = { opened++ }) }
            val entry =
                curator
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .single { it.textContent.orEmpty().contains("Merge and delete genres for everyone") }
            entry.textContent.orEmpty() shouldContain "Categories"
            entry.click()
            opened shouldBe 1

            // ⛔ Categories is the server's, for everyone — so it sits above the section's
            // "Kept on this browser." note, never under it, where the note would claim it.
            val library =
                curator
                    .querySelectorAll(".set-section")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .single { it.querySelector(".set-section-h")?.textContent == "Library" }
            val note = library.querySelector(".set-section-note").shouldNotBeNull()
            library.contains(entry) shouldBe true
            (entry.compareDocumentPosition(note).toInt() and Node.DOCUMENT_POSITION_FOLLOWING.toInt()) shouldBe
                Node.DOCUMENT_POSITION_FOLLOWING.toInt()

            val listener = mounts.mount { page(canCurateLibrary = false) }
            listener.textContent.orEmpty() shouldNotContain "Merge and delete genres for everyone"
        }

        // Android's "Share logs" row, as a browser can do it: the recent log arrives as a file.
        test("About offers the recent logs as a download") {
            var downloads = 0
            val host = mounts.mount { page(onDownloadLogs = { downloads++ }) }
            val entry =
                host
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .single { it.textContent.orEmpty().contains("Download logs") }
            entry.textContent.orEmpty() shouldContain "Export recent app logs for troubleshooting"

            val about =
                host
                    .querySelectorAll(".set-section")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .single { it.querySelector(".set-section-h")?.textContent == "About" }
            about.contains(entry) shouldBe true

            entry.click()
            downloads shouldBe 1
        }

        test("with no log buffer there is no download to offer") {
            val host = mounts.mount { page(onDownloadLogs = null) }

            host.textContent.orEmpty() shouldNotContain "Download logs"
        }
    })
