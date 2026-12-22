package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.HardcoverSettingsUiState
import com.calypsan.listenup.api.dto.hardcover.HardcoverSyncProblem
import com.calypsan.listenup.client.presentation.hardcover.HardcoverSyncStatus
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.design.awaitUntil
import com.calypsan.listenup.web.nav.SETTING_QUERY_KEY
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/** What can be found and what is on the pages, held to each other: neither may have a setting the other lacks. */
class SettingsSearchCoverageTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        val all = settingEntries(FULL_SETTINGS, HardcoverRowState.Connected("simon"), hasLogs = true)
        val byPage =
            all.groupBy {
                landingRouteFor(it.id)
                    .shouldNotBeNull()
                    .segments
                    .joinToString("/", prefix = "/")
            }

        byPage.forEach { [path, entries] ->
            test("$path has a row for each setting search leads there for, by the name search gives it") {
                val frame = frames.host(1280, 900)
                val router = openSettingsApp(path, frame)
                try {
                    awaitUntil("$path to draw its rows") { frame.anchors().isNotEmpty() }
                    awaitUntil("${entries.map { it.id.anchor }}, not ${frame.anchors()}") {
                        frame.anchors().containsAll(entries.map { it.id.anchor })
                    }

                    entries.forEach { entry ->
                        val rows = frame.findAll("[data-landing=${entry.id.anchor}]")
                        withClue(entry.id) {
                            rows.size shouldBe 1
                            rows
                                .single()
                                .textContent
                                .orEmpty() shouldContain entry.title
                        }
                    }
                } finally {
                    router.dispose()
                }
            }

            test("$path has no row search does not know") {
                val frame = frames.host(1280, 900)
                val router = openSettingsApp(path, frame)
                try {
                    awaitUntil("$path to draw its rows") { frame.anchors().isNotEmpty() }

                    (frame.anchors() - entries.map { it.id.anchor }.toSet()).shouldBeEmpty()
                } finally {
                    router.dispose()
                }
            }
        }

        test("every control in Settings' sections belongs to a row search can find") {
            val frame = frames.host(1280, 900)
            val router = openSettingsApp("/settings", frame)
            try {
                awaitUntil("the sections") { frame.findAll(".set-section").isNotEmpty() }
                val controls = frame.findAll(".set-section :is(input, select, button)")

                controls.shouldNotBeEmpty()
                controls.filter { it.closest("[data-landing]") == null }.map { it.outerHTML }.shouldBeEmpty()
            } finally {
                router.dispose()
            }
        }

        test("Try again, which is Sync now while a sync is stuck, is the same row") {
            val frame = frames.host(1280, 900)
            val stuck = HardcoverSyncStatus.Problem(HardcoverSyncProblem.entries.first { it != HardcoverSyncProblem.SYNC_NOW_FAILED })
            val router =
                openSettingsApp("/settings/hardcover", frame, hardcover = HARDCOVER_CONNECTED.copy(sync = stuck))
            try {
                val row = "[data-landing=${SettingId.HARDCOVER_SYNC_NOW.anchor}]"
                awaitUntil("the stuck sync's row") { frame.findAll(row).isNotEmpty() }

                frame.find(row).textContent.orEmpty() shouldContain "Try again"
            } finally {
                router.dispose()
            }
        }

        test("rows a browser cannot show are not offered: no zone to name, no server version, no log") {
            val bare = SettingsUiState(isLoading = false)

            settingEntries(bare, hardcoverRow = null, hasLogs = false).map { it.id } shouldNotContainAnyOf
                [SettingId.TIME_ZONE, SettingId.SERVER_VERSION, SettingId.LOGS]
        }

        test("a deeper page's setting says where it is and nothing more") {
            val deeper = all.filter { it.pages.isNotEmpty() }

            deeper.filter { it.description != null }.map(SettingEntry::id).shouldBeEmpty()
            deeper.filter { it.title in it.pages }.map(SettingEntry::id).shouldBeEmpty()
            all.map { it.id } shouldContainAll [SettingId.REGISTRATION, SettingId.RATING_SOURCES]
        }

        test("each address names its row, and each setting is listed once") {
            all.map { it.id }.distinct().size shouldBe all.size
            all.forEach { landingRouteFor(it.id)?.query?.get(SETTING_QUERY_KEY) shouldBe it.id.anchor }
        }
    })

private fun ViewportFrame.anchors(): List<String> = findAll("[data-landing]").map { it.getAttribute("data-landing")!! }
