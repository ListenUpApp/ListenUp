package com.calypsan.listenup.client.presentation.settings.search

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.settings.FakeHardcoverRepository
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeUserPreferencesRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

private fun entry(
    id: SettingId,
    title: String,
    section: String = "Account",
) = SettingEntry(id = id, title = title, description = null, section = section, pages = [], keywords = "")

private val ENTRIES =
    [
        entry(SettingId.BEDTIME, "Bedtime", section = "Sleep timer"),
        entry(SettingId.BEDTIME_SLEEP_AFTER, "Sleep after", section = "Sleep timer"),
        entry(SettingId.CATEGORIES, "Categories", section = "Library"),
        entry(SettingId.HARDCOVER, "Hardcover"),
        entry(SettingId.HARDCOVER_DISCONNECT, "Disconnect"),
        entry(SettingId.NOTIFY_REGISTRATION_DECISIONS, "Registration decisions"),
        entry(SettingId.REGISTRATION, "Registration", section = "Administration"),
    ]

private val CONNECTED = HardcoverConnection.Connected("maya", since = 1L)

private fun SettingsSearchUiState.ids(): List<SettingId> =
    shouldBeInstanceOf<SettingsSearchUiState.Results>().groups.flatMap { group -> group.matches.map { it.id } }

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsSearchViewModelTest :
    FunSpec({
        val dispatcher = StandardTestDispatcher()

        beforeTest { Dispatchers.setMain(dispatcher) }
        afterTest { Dispatchers.resetMain() }

        class Fixture(
            hardcover: HardcoverConnection? = null,
        ) {
            val users = FakeUserRepository()
            val permissions = FakePermissionsRepository()
            val hardcover = FakeHardcoverRepository(hardcover)
            val preferences = FakeUserPreferencesRepository()
            val viewModel =
                SettingsSearchViewModel(
                    userRepository = users,
                    permissionsRepository = permissions,
                    hardcoverRepository = this.hardcover,
                    userPreferencesRepository = preferences,
                    statsTimeZoneAvailability = flowOf(FeatureAvailability.Available),
                ).apply { setEntries(ENTRIES) }
        }

        test("typing finds settings, and clearing the field ends the search") {
            runTest(dispatcher) {
                val viewModel = Fixture().viewModel
                viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    viewModel.setQuery("bed")
                    awaitItem().ids() shouldBe [SettingId.BEDTIME]
                    viewModel.setQuery("podcast")
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("podcast")
                    viewModel.setQuery("")
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                }
            }
        }

        test("the field keeps the spaces typed in it, which are not a search") {
            runTest(dispatcher) {
                val viewModel = Fixture().viewModel
                viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    viewModel.setQuery("  ")
                    viewModel.query.value shouldBe "  "
                    testScheduler.advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("results follow the listener's role while they show") {
            runTest(dispatcher) {
                val fixture = Fixture()
                fixture.viewModel.setQuery("regis")
                fixture.viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    awaitItem().ids() shouldBe [SettingId.NOTIFY_REGISTRATION_DECISIONS]
                    fixture.users.admin.value = true
                    awaitItem().ids() shouldBe [SettingId.NOTIFY_REGISTRATION_DECISIONS, SettingId.REGISTRATION]
                    fixture.users.admin.value = false
                    awaitItem().ids() shouldBe [SettingId.NOTIFY_REGISTRATION_DECISIONS]
                }
            }
        }

        test("Categories comes and goes with Curate library") {
            runTest(dispatcher) {
                val fixture = Fixture()
                fixture.viewModel.setQuery("cat")
                fixture.viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("cat")
                    fixture.permissions.granted.value = setOf(Permission.CURATE_LIBRARY)
                    awaitItem().ids() shouldBe [SettingId.CATEGORIES]
                }
            }
        }

        test("results follow the Hardcover connection while they show") {
            runTest(dispatcher) {
                val fixture = Fixture(hardcover = CONNECTED)
                fixture.viewModel.setQuery("disconnect")
                fixture.viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    awaitItem() shouldBe SettingsSearchUiState.Waiting
                    awaitItem().ids() shouldBe [SettingId.HARDCOVER_DISCONNECT]
                    fixture.hardcover.connection.value = HardcoverConnection.NotConnected()
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("disconnect")
                    fixture.viewModel.setQuery("hardcover")
                    awaitItem().ids() shouldBe [SettingId.HARDCOVER]
                }
            }
        }

        test("words only Hardcover's rows have wait for the server's answer, and only a blank query is idle") {
            runTest(dispatcher) {
                val fixture = Fixture(hardcover = null)
                fixture.viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    fixture.viewModel.setQuery("disconnect")
                    awaitItem() shouldBe SettingsSearchUiState.Waiting
                    fixture.viewModel.setQuery(" ")
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    fixture.viewModel.setQuery("disconnect")
                    awaitItem() shouldBe SettingsSearchUiState.Waiting

                    fixture.hardcover.connection.value = HardcoverConnection.NotOffered
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("disconnect")
                }
            }
        }

        test("while the Hardcover connection is unknown, everything else is still found or said not to match") {
            runTest(dispatcher) {
                val viewModel = Fixture(hardcover = null).viewModel
                viewModel.setEntries(ENTRIES + entry(SettingId.NOTIFICATIONS, "Notifications from Hardcover"))
                viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    viewModel.setQuery("hardcover")
                    awaitItem().ids() shouldBe [SettingId.NOTIFICATIONS]
                    viewModel.setQuery("podcast")
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("podcast")
                    // Hidden for want of a role, not of an answer.
                    viewModel.setQuery("categories")
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("categories")
                }
            }
        }

        test("while Bedtime is off its hours' words lead to its switch, then to their own rows") {
            runTest(dispatcher) {
                val fixture = Fixture()
                fixture.viewModel.setQuery("sleep after")
                fixture.viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    val off = awaitItem()
                    off.ids() shouldBe [SettingId.BEDTIME]
                    off
                        .shouldBeInstanceOf<SettingsSearchUiState.Results>()
                        .groups
                        .single()
                        .matches
                        .single()
                        .matchedKeyword shouldBe "Sleep after"

                    fixture.preferences.setBedtime(BedtimeSettings.DEFAULT.copy(enabled = true)) shouldBe
                        AppResult.Success(Unit)
                    awaitItem().ids() shouldBe [SettingId.BEDTIME_SLEEP_AFTER]
                }
            }
        }

        test("coming back from a long visit to a deeper page finds the query and its results, with no gap") {
            runTest(dispatcher) {
                val fixture = Fixture(hardcover = CONNECTED)
                fixture.viewModel.setQuery("disconnect")
                fixture.viewModel.uiState.test {
                    while (awaitItem() !is SettingsSearchUiState.Results) Unit
                }
                advanceTimeBy(60_000)
                // The server is slow to answer the second time.
                fixture.hardcover.connection.value = null

                fixture.viewModel.query.value shouldBe "disconnect"
                fixture.viewModel.uiState.test {
                    awaitItem().ids() shouldBe [SettingId.HARDCOVER_DISCONNECT]
                    testScheduler.advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("a new list of settings is searched at once") {
            runTest(dispatcher) {
                val viewModel = Fixture().viewModel
                viewModel.setQuery("logs")
                viewModel.uiState.test {
                    awaitItem() shouldBe SettingsSearchUiState.Idle
                    awaitItem() shouldBe SettingsSearchUiState.NoMatches("logs")
                    viewModel.setEntries(ENTRIES + entry(SettingId.LOGS, "Share logs", section = "About"))
                    awaitItem().ids() shouldBe [SettingId.LOGS]
                }
            }
        }
    })
