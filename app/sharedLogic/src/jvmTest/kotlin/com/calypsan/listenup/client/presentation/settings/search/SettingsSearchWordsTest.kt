package com.calypsan.listenup.client.presentation.settings.search

import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.lemonappdev.konsist.api.Konsist
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

private const val KEYWORDS_PREFIX = "keywords_"

private val catalogue: JsonObject =
    Json
        .parseToJsonElement(
            File(Konsist.projectRootPath, "app/sharedLogic/src/commonMain/resources/strings/en.json").readText(),
        ).jsonObject

/** The text of a dotted catalogue key, such as `common.sign_out`. */
private fun text(key: String): String {
    val [group, name] = key.split('.')
    return catalogue
        .getValue(group)
        .jsonObject
        .getValue(name)
        .jsonPrimitive.content
}

private fun keywordsOf(id: SettingId): String = text("settings_search.$KEYWORDS_PREFIX${id.name.lowercase()}")

private fun entry(
    id: SettingId,
    title: String,
    section: String,
    description: String? = null,
    pages: List<String> = [],
) = SettingEntry(
    id = id,
    title = text(title),
    description = description?.let(::text),
    section = text(section),
    pages = pages.map(::text),
    keywords = keywordsOf(id),
)

private val NOTIFICATIONS_PAGE = ["notifications.settings_row_title"]
private val HARDCOVER_PAGE = ["hardcover.screen_title"]
private val SERVER_SETTINGS_PAGE = ["admin.server_settings"]

/** Settings with the catalogue's own words, in one plausible order: enough to try real searches on. */
private val SETTINGS: List<SettingEntry> =
    [
        entry(SettingId.SERVER_NAME, "admin.server_name", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.REMOTE_URL, "admin.remote_url", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.REGISTRATION, "admin.registration_policy", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.HOLD_NEW_BOOKS, "admin.inbox_setting_title", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.LIBRARY_SETTINGS, "admin.library_settings", "common.administration", "admin.library_settings_subtitle"),
        entry(SettingId.FILE_ORGANIZATION, "admin.organize", "common.administration", "admin.organize_subtitle"),
        entry(SettingId.THEME, "common.theme", "settings.appearance", "settings.choose_light_dark_or_follow"),
        entry(SettingId.DYNAMIC_COLORS, "settings.dynamic_colors", "settings.appearance"),
        entry(SettingId.DEFAULT_SPEED, "settings.default_speed", "common.playback", "settings.speed_used_for_new_books"),
        entry(SettingId.DEFAULT_VOLUME_BOOST, "settings.default_boost", "common.playback", "settings.boost_used_for_new_books"),
        entry(SettingId.SKIP_FORWARD, "settings.skip_forward", "common.playback", "settings.duration_when_pressing_skip_forward"),
        entry(SettingId.SKIP_BACKWARD, "settings.skip_backward", "common.playback", "settings.duration_when_pressing_skip_backward"),
        entry(SettingId.AUTO_REWIND, "settings.autorewind_on_resume", "common.playback", "settings.rewind_a_few_seconds_when"),
        entry(SettingId.DEFAULT_SLEEP_TIMER, "settings.default_timer", "settings.sleep_timer", "settings.default_timer_hint"),
        entry(SettingId.BEDTIME, "settings.bedtime", "settings.sleep_timer", "settings.bedtime_on_hint"),
        entry(SettingId.BEDTIME_STARTS, "settings.bedtime_starts", "settings.sleep_timer"),
        entry(SettingId.BEDTIME_ENDS, "settings.bedtime_ends", "settings.sleep_timer"),
        entry(SettingId.BEDTIME_SLEEP_AFTER, "settings.bedtime_sleep_after", "settings.sleep_timer"),
        entry(SettingId.CATEGORIES, "common.categories", "common.library", "admin.categories_curate_subtitle"),
        entry(SettingId.TIME_ZONE, "settings.time_zone", "settings.listening_stats"),
        entry(SettingId.DEVICES, "settings.devices", "common.account", "devices.manage_active_sessions"),
        entry(SettingId.SIGN_OUT_OTHER_DEVICES, "devices.sign_out_all_others", "common.account", pages = ["settings.devices"]),
        entry(SettingId.HARDCOVER, "hardcover.row_title", "common.account"),
        entry(SettingId.HARDCOVER_SHARE_MODE, "hardcover.share_mode_label", "common.account", pages = HARDCOVER_PAGE),
        entry(SettingId.HARDCOVER_SYNC_NOW, "hardcover.sync_now", "common.account", pages = HARDCOVER_PAGE),
        entry(SettingId.HARDCOVER_DISCONNECT, "hardcover.disconnect", "common.account", pages = HARDCOVER_PAGE),
        entry(SettingId.HAPTIC_FEEDBACK, "settings.haptic_feedback", "common.account", "settings.haptic_feedback_subtitle"),
        entry(SettingId.SIGN_OUT, "common.sign_out", "common.account"),
        entry(SettingId.WIFI_ONLY_DOWNLOADS, "settings.wifi_only_downloads", "settings.downloads"),
        entry(SettingId.MANAGE_STORAGE, "settings.manage_storage", "common.storage"),
        entry(SettingId.NOTIFICATIONS, "notifications.settings_row_title", "common.about", "notifications.settings_row_subtitle"),
        entry(SettingId.NOTIFY_CAMPFIRE_INVITES, "notifications.type_campfire_invite", "common.about", pages = NOTIFICATIONS_PAGE),
        entry(
            SettingId.NOTIFY_REGISTRATION_DECISIONS,
            "notifications.type_registration_decision",
            "common.about",
            pages = NOTIFICATIONS_PAGE,
        ),
        entry(
            SettingId.NOTIFY_PENDING_REGISTRATIONS,
            "notifications.type_registration_approval",
            "common.about",
            pages = NOTIFICATIONS_PAGE,
        ),
        entry(SettingId.LOGS, "settings.share_logs", "common.about", "settings.share_logs_subtitle"),
    ]

private val MEMBER =
    SettingAccess(
        isAdmin = false,
        canCurateLibrary = false,
        isBedtimeOn = true,
        hardcover = HardcoverConnection.Connected("maya", since = 1L),
    )

private fun search(
    query: String,
    access: SettingAccess = MEMBER,
): SettingsSearchUiState = searchSettings(SETTINGS.findableWith(access), query)

private fun found(
    query: String,
    access: SettingAccess = MEMBER,
): List<SettingId> =
    search(query, access)
        .shouldBeInstanceOf<SettingsSearchUiState.Results>()
        .groups
        .flatMap { group -> group.matches.map { it.id } }

/** The search words in the string catalogue: that every setting has them, and that real searches find what people mean. */
class SettingsSearchWordsTest :
    FunSpec({
        test("every setting has keywords in the catalogue, and every keyword line belongs to a setting") {
            catalogue
                .getValue("settings_search")
                .jsonObject.keys
                .filter { it.startsWith(KEYWORDS_PREFIX) }
                .map { it.removePrefix(KEYWORDS_PREFIX) } shouldContainExactlyInAnyOrder
                SettingId.entries.map { it.name.lowercase() }
        }

        test("no keyword line is empty or repeats itself") {
            SettingId.entries
                .filter { id ->
                    val keywords = keywordsOf(id).split(',').map { it.trim().lowercase() }
                    keywords.any { it.isEmpty() } || keywords.distinct().size != keywords.size
                }.shouldBeEmpty()
        }

        test("\"sle\" finds the sleep timer's settings and nothing else") {
            found("sle") shouldContainExactly
                [SettingId.DEFAULT_SLEEP_TIMER, SettingId.BEDTIME, SettingId.BEDTIME_SLEEP_AFTER]
        }

        test("\"dark mode\" finds Theme, and says why") {
            val match =
                search("dark mode")
                    .shouldBeInstanceOf<SettingsSearchUiState.Results>()
                    .groups
                    .single()
                    .matches
                    .single()
            match.id shouldBe SettingId.THEME
            match.matchedKeyword shouldBe "dark mode"
        }

        test("\"sign out\" finds both ways to sign out") {
            found("sign out") shouldContainExactlyInAnyOrder [SettingId.SIGN_OUT, SettingId.SIGN_OUT_OTHER_DEVICES]
        }

        test("\"regis\" finds a member's notifications, and an admin's server setting first") {
            found("regis") shouldContainExactly [SettingId.NOTIFY_REGISTRATION_DECISIONS]
            found("regis", MEMBER.copy(isAdmin = true)) shouldContainExactly
                [
                    SettingId.REGISTRATION,
                    SettingId.NOTIFY_REGISTRATION_DECISIONS,
                    SettingId.NOTIFY_PENDING_REGISTRATIONS,
                ]
        }

        test("\"podcast\" finds nothing") {
            search("podcast", MEMBER.copy(isAdmin = true, canCurateLibrary = true)) shouldBe
                SettingsSearchUiState.NoMatches("podcast")
        }

        test("\"rewind\" finds both ways of going back") {
            found("rewind") shouldContainExactly [SettingId.SKIP_BACKWARD, SettingId.AUTO_REWIND]
        }

        context("everyday words") {
            mapOf(
                "speed" to SettingId.DEFAULT_SPEED,
                "louder" to SettingId.DEFAULT_VOLUME_BOOST,
                "log out" to SettingId.SIGN_OUT,
                "vibration" to SettingId.HAPTIC_FEEDBACK,
                "wifi" to SettingId.WIFI_ONLY_DOWNLOADS,
                "storage" to SettingId.MANAGE_STORAGE,
                "timezone" to SettingId.TIME_ZONE,
                "bug report" to SettingId.LOGS,
                "disconnect hardcover" to SettingId.HARDCOVER_DISCONNECT,
            ).forEach { [query, id] ->
                test("\"$query\" finds $id") { found(query) shouldContain id }
            }
        }

        test("Bedtime's hours lead to its switch while it is off") {
            ["sleep after", "ends", "bedtime hours"].forEach { query ->
                found(query, MEMBER.copy(isBedtimeOn = false)) shouldContainExactly [SettingId.BEDTIME]
            }
        }
    })
