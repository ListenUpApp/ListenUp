package com.calypsan.listenup.client.presentation.settings.search

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.notifications.NotificationTypes
import com.calypsan.listenup.client.presentation.settings.FakeHardcoverRepository.Companion.SAMPLE_PROMPT
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

private val MEMBER =
    SettingAccess(
        isAdmin = false,
        canCurateLibrary = false,
        isBedtimeOn = false,
        isStatsTimeZoneSupported = true,
        hardcover = null,
    )

private fun entry(
    id: SettingId,
    keywords: String = "",
) = SettingEntry(
    id = id,
    title = "The ${id.name}",
    description = null,
    section = "Section",
    pages = [],
    keywords = keywords,
)

/** Everything a listener with [access] can find that [MEMBER] can't. */
private fun gainedWith(access: SettingAccess): Set<SettingId> =
    SettingId.entries.filter { access.meets(it.requirement) && !MEMBER.meets(it.requirement) }.toSet()

class SettingAccessTest :
    FunSpec({
        val adminOnly =
            setOf(
                SettingId.NOTIFY_PENDING_REGISTRATIONS,
                SettingId.NOTIFY_HARDCOVER_API_TOKEN,
                SettingId.ADMINISTRATION,
                SettingId.SERVER_NAME,
                SettingId.REMOTE_URL,
                SettingId.REGISTRATION,
                SettingId.HOLD_NEW_BOOKS,
                SettingId.SERVER_PUSH_NOTIFICATIONS,
                SettingId.RATING_SOURCES,
                SettingId.STORE_REGION,
                SettingId.HARDCOVER_METADATA,
                SettingId.HARDCOVER_API_TOKEN,
                SettingId.LIBRARY_SETTINGS,
                SettingId.FILE_ORGANIZATION,
            )
        val hardcoverOffered = setOf(SettingId.HARDCOVER, SettingId.NOTIFY_HARDCOVER_CONNECTION)
        val hardcoverConnected =
            hardcoverOffered +
                setOf(SettingId.HARDCOVER_SHARE_MODE, SettingId.HARDCOVER_SYNC_NOW, SettingId.HARDCOVER_DISCONNECT)

        test("an admin finds the server's settings too") {
            gainedWith(MEMBER.copy(isAdmin = true)) shouldBe adminOnly
        }

        test("Curate library finds Categories, and nothing of the server's") {
            gainedWith(MEMBER.copy(canCurateLibrary = true)) shouldBe setOf(SettingId.CATEGORIES)
        }

        test("Bedtime's hours are found while it is on") {
            gainedWith(MEMBER.copy(isBedtimeOn = true)) shouldBe
                setOf(SettingId.BEDTIME_STARTS, SettingId.BEDTIME_ENDS, SettingId.BEDTIME_SLEEP_AFTER)
        }

        context("Hardcover") {
            mapOf(
                HardcoverConnection.NotOffered to emptySet(),
                HardcoverConnection.NotConnected() to hardcoverOffered,
                HardcoverConnection.Linking(SAMPLE_PROMPT) to hardcoverOffered,
                HardcoverConnection.Broken(HardcoverBrokenReason.REVOKED, "maya") to hardcoverOffered,
                HardcoverConnection.Connected("maya", since = 1L) to hardcoverConnected,
                HardcoverConnection.Connected("maya", since = 1L, keptOffBookCount = 2) to
                    hardcoverConnected + SettingId.HARDCOVER_KEPT_OFF,
            ).forEach { [connection, found] ->
                test("$connection") {
                    gainedWith(MEMBER.copy(hardcover = connection)) shouldBe found
                }
            }
        }

        context("Bedtime's words") {
            val entries =
                [
                    entry(SettingId.DEFAULT_SLEEP_TIMER, keywords = "fall asleep"),
                    entry(SettingId.BEDTIME, keywords = "night , ,sleep schedule"),
                    entry(SettingId.BEDTIME_SLEEP_AFTER, keywords = "bedtime length"),
                ]

            test("lead to its switch while it is off") {
                entries.findableWith(MEMBER).map { it.entry.id to it.keywords } shouldContainExactly
                    [
                        SettingId.DEFAULT_SLEEP_TIMER to ["fall asleep"],
                        SettingId.BEDTIME to
                            ["night", "sleep schedule", "The BEDTIME_SLEEP_AFTER", "bedtime length"],
                    ]
            }

            test("lead to their own rows while it is on") {
                entries.findableWith(MEMBER.copy(isBedtimeOn = true)).map { it.entry.id to it.keywords } shouldContainExactly
                    [
                        SettingId.DEFAULT_SLEEP_TIMER to ["fall asleep"],
                        SettingId.BEDTIME to ["night", "sleep schedule"],
                        SettingId.BEDTIME_SLEEP_AFTER to ["bedtime length"],
                    ]
            }
        }

        test("every notification type has a setting of its own") {
            NotificationTypes.all.keys.map { notificationSetting(it) } shouldContainExactlyInAnyOrder
                SettingId.entries.filter { it.name.startsWith("NOTIFY_") }
        }

        test("an address names a setting, and an unknown one names none") {
            SettingId.SIGN_OUT_OTHER_DEVICES.anchor shouldBe "sign-out-other-devices"
            SettingId.entries.forEach { SettingId.fromAnchor(it.anchor) shouldBe it }
            SettingId.fromAnchor("no-such-setting") shouldBe null
        }

        test("on a server without a stats time zone, the words of its page lead to the row that says why") {
            val entries = [entry(SettingId.TIME_ZONE), entry(SettingId.TIME_ZONE_AUTOMATIC, keywords = "travel, follow")]

            val found = entries.findableWith(MEMBER.copy(isStatsTimeZoneSupported = false)).single()

            found.entry.id shouldBe SettingId.TIME_ZONE
            found.keywords shouldContainExactly ["The TIME_ZONE_AUTOMATIC", "travel", "follow"]
        }

        test("a setting the server doesn't support is still found: its row says why it can't be used") {
            val onAnOldServer = MEMBER.copy(isAdmin = true, isStatsTimeZoneSupported = false)
            [SettingId.BEDTIME, SettingId.TIME_ZONE, SettingId.HOLD_NEW_BOOKS, SettingId.STORE_REGION]
                .filterNot { onAnOldServer.meets(it.requirement) }
                .shouldBeEmpty()
        }
    })
