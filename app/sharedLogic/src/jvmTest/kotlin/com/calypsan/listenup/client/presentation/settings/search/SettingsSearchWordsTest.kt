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
        entry(
            SettingId.ADMINISTRATION,
            "common.administration",
            "common.administration",
        ),
        entry(SettingId.SERVER_NAME, "admin.server_name", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.REMOTE_URL, "admin.remote_url", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.REGISTRATION, "admin.registration_policy", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(SettingId.HOLD_NEW_BOOKS, "admin.inbox_setting_title", "common.administration", pages = SERVER_SETTINGS_PAGE),
        entry(
            SettingId.SERVER_PUSH_NOTIFICATIONS,
            "admin.push_setting_title",
            "common.administration",
            pages = SERVER_SETTINGS_PAGE,
        ),
        entry(
            SettingId.RATING_SOURCES,
            "admin.rating_sources_title",
            "common.administration",
            "admin.rating_sources_hint",
            pages = SERVER_SETTINGS_PAGE,
        ),
        entry(
            SettingId.STORE_REGION,
            "admin.store_region_title",
            "common.administration",
            "admin.store_region_hint",
            pages = SERVER_SETTINGS_PAGE,
        ),
        entry(
            SettingId.HARDCOVER_METADATA,
            "admin.hardcover_metadata_title",
            "common.administration",
            "admin.hardcover_metadata_subtitle",
            pages = SERVER_SETTINGS_PAGE,
        ),
        entry(
            SettingId.HARDCOVER_API_TOKEN,
            "admin.hardcover_token_label",
            "common.administration",
            pages = SERVER_SETTINGS_PAGE,
        ),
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
        entry(
            SettingId.IGNORE_ARTICLES,
            "settings.ignore_articles_when_sorting",
            "common.library",
            "settings.sort_ignoring_leading_articles_a",
        ),
        entry(
            SettingId.HIDE_SINGLE_BOOK_SERIES,
            "settings.hide_singlebook_series",
            "common.library",
        ),
        entry(SettingId.CATEGORIES, "common.categories", "common.library", "admin.categories_curate_subtitle"),
        entry(SettingId.TIME_ZONE, "settings.time_zone", "settings.listening_stats"),
        entry(
            SettingId.TIME_ZONE_AUTOMATIC,
            "settings.time_zone_auto",
            "settings.listening_stats",
            "settings.time_zone_auto_support",
            pages = ["settings.time_zone"],
        ),
        entry(
            SettingId.SERVER_ADDRESS,
            "common.server",
            "common.account",
        ),
        entry(SettingId.DEVICES, "settings.devices", "common.account", "devices.manage_active_sessions"),
        entry(
            SettingId.SIGN_IN_DEVICE,
            "device_sign_in.row_title",
            "common.account",
            "device_sign_in.row_text",
            pages = ["settings.devices"],
        ),
        entry(SettingId.SIGN_OUT_OTHER_DEVICES, "devices.sign_out_all_others", "common.account", pages = ["settings.devices"]),
        entry(SettingId.HARDCOVER, "hardcover.row_title", "common.account"),
        entry(SettingId.HARDCOVER_SHARE_MODE, "hardcover.share_mode_label", "common.account", pages = HARDCOVER_PAGE),
        entry(SettingId.HARDCOVER_SYNC_NOW, "hardcover.sync_now", "common.account", pages = HARDCOVER_PAGE),
        entry(
            SettingId.HARDCOVER_KEPT_OFF,
            "hardcover.kept_off_title",
            "common.account",
            pages = HARDCOVER_PAGE,
        ),
        entry(SettingId.HARDCOVER_DISCONNECT, "hardcover.disconnect", "common.account", pages = HARDCOVER_PAGE),
        entry(SettingId.HAPTIC_FEEDBACK, "settings.haptic_feedback", "common.account", "settings.haptic_feedback_subtitle"),
        entry(
            SettingId.ASSISTANT_ACCESS,
            "settings.assistant_access",
            "common.account",
            "settings.assistant_access_subtitle",
        ),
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
        entry(
            SettingId.NOTIFY_HARDCOVER_CONNECTION,
            "notifications.type_hardcover_reconnect",
            "common.about",
            pages = NOTIFICATIONS_PAGE,
        ),
        entry(
            SettingId.NOTIFY_HARDCOVER_API_TOKEN,
            "notifications.type_hardcover_api_token_unusable",
            "common.about",
            pages = NOTIFICATIONS_PAGE,
        ),
        entry(
            SettingId.APP_VERSION,
            "settings.app_version",
            "common.about",
        ),
        entry(
            SettingId.SERVER_VERSION,
            "settings.server_version",
            "common.about",
        ),
        entry(
            SettingId.LICENSES,
            "settings.open_source_licenses",
            "common.about",
            "settings.view_thirdparty_licenses",
        ),
        entry(SettingId.LOGS, "settings.share_logs", "common.about", "settings.share_logs_subtitle"),
    ]

private val MEMBER =
    SettingAccess(
        isAdmin = false,
        canCurateLibrary = false,
        isBedtimeOn = true,
        hardcover = HardcoverConnection.Connected("maya", since = 1L),
        isStatsTimeZoneSupported = true,
    )

/** Someone every setting is there for: an admin whose Hardcover account keeps books off. */
private val EVERYTHING =
    MEMBER.copy(
        isAdmin = true,
        canCurateLibrary = true,
        hardcover = HardcoverConnection.Connected("maya", since = 1L, keptOffBookCount = 2),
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

        test("the searches below are tried on every setting there is") {
            SETTINGS.map { it.id } shouldContainExactlyInAnyOrder SettingId.entries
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

        test("\"tv\" finds where a TV's code is typed") {
            found("tv").first() shouldBe SettingId.SIGN_IN_DEVICE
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
                "tempo" to SettingId.DEFAULT_SPEED,
                "alphabetical" to SettingId.IGNORE_ARTICLES,
                "one-book series" to SettingId.HIDE_SINGLE_BOOK_SERIES,
                "travel" to SettingId.TIME_ZONE_AUTOMATIC,
                "server url" to SettingId.SERVER_ADDRESS,
                "gemini" to SettingId.ASSISTANT_ACCESS,
                "not shared" to SettingId.HARDCOVER_KEPT_OFF,
                "reconnect hardcover" to SettingId.NOTIFY_HARDCOVER_CONNECTION,
                "hardcover alerts" to SettingId.NOTIFY_HARDCOVER_API_TOKEN,
                "build number" to SettingId.APP_VERSION,
                "server release" to SettingId.SERVER_VERSION,
                "credits" to SettingId.LICENSES,
                "manage users" to SettingId.ADMINISTRATION,
                "signup" to SettingId.REGISTRATION,
                "sign up" to SettingId.REGISTRATION,
                "register" to SettingId.REGISTRATION,
                "push relay" to SettingId.SERVER_PUSH_NOTIFICATIONS,
                "audible ratings" to SettingId.RATING_SOURCES,
                "marketplace" to SettingId.STORE_REGION,
                "moods" to SettingId.HARDCOVER_METADATA,
                "api key" to SettingId.HARDCOVER_API_TOKEN,
                "hardcover api key" to SettingId.HARDCOVER_API_TOKEN,
                "hardcover api token" to SettingId.HARDCOVER_API_TOKEN,
                "organize" to SettingId.FILE_ORGANIZATION,
                "organise" to SettingId.FILE_ORGANIZATION,
                "organize library" to SettingId.FILE_ORGANIZATION,
                "organise files" to SettingId.FILE_ORGANIZATION,
            ).forEach { [query, id] ->
                test("\"$query\" finds $id") { found(query, EVERYTHING) shouldContain id }
            }
        }

        test("Rating sources doesn't answer to a source the server doesn't have") {
            search("goodreads", EVERYTHING) shouldBe SettingsSearchUiState.NoMatches("goodreads")
        }

        test("Bedtime's hours lead to its switch while it is off") {
            ["sleep after", "ends", "bedtime hours"].forEach { query ->
                found(query, MEMBER.copy(isBedtimeOn = false)) shouldContainExactly [SettingId.BEDTIME]
            }
        }
    })
