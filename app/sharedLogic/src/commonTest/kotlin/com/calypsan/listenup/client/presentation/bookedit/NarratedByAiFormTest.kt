package com.calypsan.listenup.client.presentation.bookedit

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookEditData
import com.calypsan.listenup.client.domain.model.BookMetadata
import com.calypsan.listenup.client.domain.model.ContributorSearchResponse
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.book.LoadBookForEditUseCase
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

private val WRITER = EditableContributor(id = "stoker", name = "Bram Stoker", roles = [ContributorRole.AUTHOR])
private val READER = EditableContributor(id = "harker", name = "Mina Harker", roles = [ContributorRole.NARRATOR])
private val OLDER_SERVER = FeatureAvailability.NeedsNewerServer(null, serverVersion = "0.9.21", isAdmin = false)

/** The editor's "Narrated by AI": what it does to the narrators, what it says, and when it can't be used. */
@OptIn(ExperimentalCoroutinesApi::class)
class NarratedByAiFormTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        test("the narrators' section shows for a book that names none, and stays when the last one goes") {
            runTest {
                val editor = editing(people = [WRITER, READER])

                editor.onEvent(BookEditUiEvent.RemoveContributor(READER, ContributorRole.NARRATOR))
                editor.form().visibleRoles shouldContain ContributorRole.NARRATOR
                editor.form().canClearRole(ContributorRole.NARRATOR) shouldBe false

                editing(people = [WRITER]).form().visibleRoles shouldContain ContributorRole.NARRATOR
            }
        }

        test("removing everyone from the narrators' section leaves it there, ready for a name") {
            runTest {
                val editor = editing(people = [WRITER, READER])
                editor.form().canClearRole(ContributorRole.NARRATOR) shouldBe true

                editor.onEvent(BookEditUiEvent.RemoveRoleSection(ContributorRole.NARRATOR))

                editor.form().narrators.shouldBeEmpty()
                editor.form().visibleRoles shouldContain ContributorRole.NARRATOR
            }
        }

        test("ticking keeps the names on screen, says what Save does, and unticking brings everything back") {
            runTest {
                val editor = editing(people = [WRITER, READER])

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))
                editor.form().narrators shouldContainExactly [READER]
                editor.form().aiNarrationNote shouldBe AiNarrationNote.TakesNarratorsOff
                editor.form().canClearRole(ContributorRole.NARRATOR) shouldBe false
                editor.hasChanges() shouldBe true

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(false))
                editor.form().contributors shouldContainExactly [WRITER, READER]
                editor.form().aiNarrationNote shouldBe null
                editor.hasChanges() shouldBe false
            }
        }

        test("ticking ends a search for a narrator") {
            runTest {
                val editor = editing(people = [WRITER])
                editor.onEvent(BookEditUiEvent.RoleSearchQueryChanged(ContributorRole.NARRATOR, "Min"))

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))
                advanceUntilIdle()

                editor.form().narratorSearchQuery shouldBe ""
                editor.form().narratorSearchResults.shouldBeEmpty()
            }
        }

        test("a book the server marked says so until someone has a say in it") {
            runTest {
                editing(people = [WRITER], narratedByAi = true).form().aiNarrationNote shouldBe
                    AiNarrationNote.TickedFromDetails
                editing(people = [WRITER], narratedByAi = true, byHand = true).form().aiNarrationNote shouldBe
                    AiNarrationNote.UntickToAddNarrators
            }
        }

        test("a name typed and then left behind by ticking again is no change") {
            runTest {
                val editor = editing(people = [WRITER], narratedByAi = true)
                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(false))
                editor.onEvent(BookEditUiEvent.RoleContributorEntered(ContributorRole.NARRATOR, "Mina Harker"))
                editor.hasChanges() shouldBe true

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))

                editor.hasChanges() shouldBe false
                // Saving would take nobody off, and it was ticked by hand this time.
                editor.form().aiNarrationNote shouldBe AiNarrationNote.UntickToAddNarrators
            }
        }

        test("ticking it again is somebody's own choice") {
            runTest {
                val editor = editing(people = [WRITER], narratedByAi = true)

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(false))
                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))

                editor.form().aiNarrationNote shouldBe AiNarrationNote.UntickToAddNarrators
            }
        }

        test("an older server's box can't be ticked, and comes alive when the server is updated") {
            runTest {
                val servers = FakeFeatureAvailabilities()
                servers[ServerFeature.NARRATED_BY_AI] = OLDER_SERVER
                val editor = editing(people = [WRITER, READER], servers = servers)
                editor.form().aiNarrationSupport shouldBe OLDER_SERVER

                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))
                editor.form().narratedByAi shouldBe false
                editor.hasChanges() shouldBe false

                servers[ServerFeature.NARRATED_BY_AI] = FeatureAvailability.Available
                advanceUntilIdle()
                editor.onEvent(BookEditUiEvent.NarratedByAiChanged(true))
                editor.form().narratedByAi shouldBe true
            }
        }
    })

private fun BookEditViewModel.editing() = state.value.shouldBeInstanceOf<BookEditUiState.Editing>()

private fun BookEditViewModel.form(): BookEditForm = editing().form

private fun BookEditViewModel.hasChanges(): Boolean = editing().hasChanges

/** The editor, open on a book with these [people]. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.editing(
    people: List<EditableContributor>,
    narratedByAi: Boolean = false,
    byHand: Boolean = false,
    servers: FakeFeatureAvailabilities = FakeFeatureAvailabilities(),
): BookEditViewModel {
    val book =
        BookEditData(
            bookId = "b1",
            metadata = METADATA,
            contributors = people,
            series = [],
            genres = [],
            tags = [],
            allGenres = [],
            allTags = [],
            coverPath = null,
            narratedByAi = narratedByAi,
            narratorsEditedByHand = byHand,
        )
    val load: LoadBookForEditUseCase = mock { everySuspend { invoke(any()) } returns AppResult.Success(book) }
    val contributors: ContributorRepository =
        mock { everySuspend { searchContributors(any(), any()) } returns ContributorSearchResponse([], false, 0L) }
    val collections: CollectionRepository =
        mock {
            every { observeCollections() } returns flowOf([])
            every { observeBookCollectionIds(any()) } returns flowOf([])
        }
    val users: UserRepository = mock { every { observeIsAdmin() } returns flowOf(false) }
    val editor =
        BookEditViewModel(
            loadBookForEditUseCase = load,
            updateBookUseCase = mock(),
            contributorRepository = contributors,
            seriesRepository = mock(),
            collectionRepository = collections,
            bookEditRepository = mock<BookEditRepository>(),
            userRepository = users,
            inboxRepository = FakeInboxRepository(),
            imageStagingRepository = mock(),
            availabilities = servers,
            errorBus = ErrorBus(),
        )
    editor.loadBook("b1")
    advanceUntilIdle()
    return editor
}

private val METADATA =
    BookMetadata(
        title = "Dracula",
        sortTitle = "",
        subtitle = "",
        description = "",
        publishYear = "",
        publisher = "",
        language = null,
        isbn = "",
        asin = "",
        abridged = false,
        addedAt = null,
    )
