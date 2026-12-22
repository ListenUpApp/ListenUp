package com.calypsan.listenup.client.presentation.notifications

import app.cash.turbine.Event
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.NotificationPreferenceDto
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.notifications.NotificationPreference
import com.calypsan.listenup.api.notifications.NotificationTypes
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.presentation.settings.FakeHardcoverRepository
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeUserPreferencesRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Tests for [NotificationPrefsViewModel] over the seam-level [FakeNotificationRepository]. Pins the
 * load → Data/Error mapping, the optimistic toggle with repository delegation, and the
 * revert-plus-ErrorBus path when the server refuses an update.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPrefsViewModelTest :
    FunSpec({
        val testDispatcher = StandardTestDispatcher()

        beforeTest { Dispatchers.setMain(testDispatcher) }
        afterTest { Dispatchers.resetMain() }

        fun pref(
            type: String,
            inApp: Boolean = true,
            push: Boolean = true,
            pushEligible: Boolean = true,
        ) = NotificationPreferenceDto(
            type = type,
            preference = NotificationPreference(inApp = inApp, push = push),
            pushEligible = pushEligible,
        )

        fun viewModelOver(
            repo: FakeNotificationRepository,
            errorBus: ErrorBus = ErrorBus(),
            users: FakeUserRepository = FakeUserRepository(),
            permissions: FakePermissionsRepository = FakePermissionsRepository(),
            hardcover: FakeHardcoverRepository = FakeHardcoverRepository(),
        ) = NotificationPrefsViewModel(
            repo = repo,
            errorBus = errorBus,
            userRepository = users,
            permissionsRepository = permissions,
            userPreferencesRepository = FakeUserPreferencesRepository(),
            hardcoverRepository = hardcover,
        )

        fun repoWithEveryType() =
            FakeNotificationRepository().apply {
                preferencesResult = AppResult.Success(NotificationTypes.all.keys.map { pref(it) })
            }

        fun NotificationPrefsUiState.types(): List<String> = shouldBeInstanceOf<NotificationPrefsUiState.Data>().prefs.map { it.type }

        val forEveryone = ["campfire_invite", "registration_decision"]

        context("the types that have a row") {
            mapOf(
                "a member" to FakePermissionsRepository(),
                "a curator" to FakePermissionsRepository(Permission.CURATE_LIBRARY),
            ).forEach { [who, permissions] ->
                test("$who: none of what only admins are sent") {
                    runTest {
                        val viewModel =
                            viewModelOver(
                                repo = repoWithEveryType(),
                                permissions = permissions,
                                hardcover = FakeHardcoverRepository(HardcoverConnection.NotConnected()),
                            )
                        viewModel.uiState.test {
                            awaitItem() shouldBe NotificationPrefsUiState.Loading
                            // Every state on the way, so a row that shows and goes again would be seen.
                            advanceUntilIdle()
                            val shown = cancelAndConsumeRemainingEvents().map { (it as Event.Item).value.types() }
                            shown.flatten().toSet() shouldBe (forEveryone + "hardcover_reconnect").toSet()
                            shown.last() shouldContainExactly forEveryone + "hardcover_reconnect"
                        }
                    }
                }
            }

            test("an admin: every one, where Hardcover is offered") {
                runTest {
                    val viewModel =
                        viewModelOver(
                            repo = repoWithEveryType(),
                            users = FakeUserRepository(initialIsAdmin = true),
                            hardcover = FakeHardcoverRepository(HardcoverConnection.NotConnected()),
                        )
                    viewModel.uiState.test {
                        awaitItem() shouldBe NotificationPrefsUiState.Loading
                        advanceUntilIdle()
                        expectMostRecentItem().types() shouldContainExactly NotificationTypes.all.keys.toList()
                    }
                }
            }

            test("Hardcover's connection problems: only once the server is known to offer it") {
                runTest {
                    val hardcover = FakeHardcoverRepository()
                    val viewModel = viewModelOver(repo = repoWithEveryType(), hardcover = hardcover)
                    viewModel.uiState.test {
                        awaitItem() shouldBe NotificationPrefsUiState.Loading
                        awaitItem().types() shouldContainExactly forEveryone
                        hardcover.connection.value = HardcoverConnection.NotOffered
                        advanceUntilIdle()
                        expectNoEvents()
                        hardcover.connection.value = HardcoverConnection.NotConnected()
                        awaitItem().types() shouldContainExactly forEveryone + "hardcover_reconnect"
                    }
                }
            }

            test("a type this app doesn't know is left for the platform") {
                runTest {
                    val repo = FakeNotificationRepository()
                    repo.preferencesResult = AppResult.Success([pref("from_a_newer_server")])
                    viewModelOver(repo).uiState.test {
                        awaitItem() shouldBe NotificationPrefsUiState.Loading
                        awaitItem().types() shouldContainExactly ["from_a_newer_server"]
                    }
                }
            }
        }

        test("a toggle keeps the hidden types, so they are there when the listener becomes an admin") {
            runTest {
                val users = FakeUserRepository()
                val viewModel = viewModelOver(repo = repoWithEveryType(), users = users)
                viewModel.uiState.test {
                    awaitItem() shouldBe NotificationPrefsUiState.Loading
                    awaitItem().types() shouldContainExactly forEveryone
                    viewModel.setPreference("campfire_invite", NotificationPreference(inApp = false, push = false))
                    awaitItem().types() shouldContainExactly forEveryone
                    users.admin.value = true
                    awaitItem().types() shouldContainExactly
                        forEveryone + "registration_approval" + "hardcover_api_token_unusable"
                }
            }
        }

        test("load maps to Data with one row per repository DTO, pushEligible mirrored") {
            runTest {
                val prefs = [pref("campfire_invite"), pref("registration_decision", pushEligible = false)]
                val repo = FakeNotificationRepository()
                repo.preferencesResult = AppResult.Success(prefs)
                val viewModel = viewModelOver(repo)

                viewModel.uiState.test {
                    awaitItem() shouldBe NotificationPrefsUiState.Loading
                    val data = awaitItem() as NotificationPrefsUiState.Data
                    data.prefs shouldBe prefs
                    data.prefs[1].pushEligible shouldBe false
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("setPreference applies the toggle optimistically and delegates to the repository") {
            runTest {
                val repo = FakeNotificationRepository()
                repo.preferencesResult = AppResult.Success([pref("campfire_invite"), pref("registration_approval")])
                val viewModel = viewModelOver(repo, users = FakeUserRepository(initialIsAdmin = true))
                val muted = NotificationPreference(inApp = false, push = true)

                viewModel.uiState.test {
                    awaitItem() shouldBe NotificationPrefsUiState.Loading
                    awaitItem()
                    viewModel.setPreference("campfire_invite", muted)
                    val optimistic = awaitItem() as NotificationPrefsUiState.Data
                    optimistic.prefs.first { it.type == "campfire_invite" }.preference shouldBe muted
                    optimistic.prefs.first { it.type == "registration_approval" }.preference shouldBe
                        NotificationPreference(inApp = true, push = true)
                    advanceUntilIdle()
                    expectNoEvents()
                    cancelAndIgnoreRemainingEvents()
                }

                repo.updatePreferenceCalls shouldContainExactly ["campfire_invite" to muted]
            }
        }

        test("a refused toggle reverts to the pre-toggle value and surfaces the error") {
            runTest {
                val error: AppError = TransportError.Timeout()
                val repo = FakeNotificationRepository()
                repo.preferencesResult = AppResult.Success([pref("campfire_invite")])
                repo.updatePreferenceResult = AppResult.Failure(error)
                val answer = CompletableDeferred<Unit>().also { repo.updatePreferenceGate = it }
                val errorBus = ErrorBus()
                val viewModel = viewModelOver(repo, errorBus = errorBus)

                errorBus.errors.test {
                    viewModel.uiState.test {
                        awaitItem() shouldBe NotificationPrefsUiState.Loading
                        val before = awaitItem()
                        viewModel.setPreference("campfire_invite", NotificationPreference(inApp = false, push = false))
                        awaitItem() // optimistic
                        answer.complete(Unit)
                        awaitItem() shouldBe before
                        cancelAndIgnoreRemainingEvents()
                    }
                    awaitItem() shouldBe error
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a failed load lands in Error carrying the typed AppError") {
            runTest {
                val error: AppError = TransportError.Timeout()
                val repo = FakeNotificationRepository()
                repo.preferencesResult = AppResult.Failure(error)
                val viewModel = viewModelOver(repo)

                viewModel.uiState.test {
                    awaitItem() shouldBe NotificationPrefsUiState.Loading
                    awaitItem() shouldBe NotificationPrefsUiState.Error(error)
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })
