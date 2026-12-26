package com.calypsan.listenup.client.presentation.contributordetail

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.seconds
import com.calypsan.listenup.domain.AiNarration
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.client.domain.repository.ContributorEditRepository
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.result.AppResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.client.domain.model.RoleWithBookCount
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.BookWithContributorRole
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.contributor.DeleteContributorUseCase
import com.calypsan.listenup.client.util.calculateProgressMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi

/**
 * ViewModel for the Contributor Detail screen.
 *
 * Observes contributor info and their per-role book previews via
 * `combine(...).stateIn(WhileSubscribed)`. The delete flow runs imperatively
 * and surfaces its state via a private [DeleteOverlay] combined into the
 * main pipeline — success emits a `NavAction.Deleted` through a nav Channel,
 * failure projects into `Ready.deleteError` for snackbar rendering.
 *
 * N+1 query on per-role book previews — known issue; do not fix here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributorDetailViewModel(
    private val contributorRepository: ContributorRepository,
    private val playbackPositionRepository: PlaybackPositionRepository,
    private val seriesRepository: SeriesRepository,
    private val deleteContributorUseCase: DeleteContributorUseCase,
    permissionsRepository: PermissionsRepository,
    private val contributorEditRepository: ContributorEditRepository,
    private val errorBus: ErrorBus,
    availabilities: FeatureAvailabilities,
) : ViewModel() {
    private val contributorIdFlow = MutableStateFlow<String?>(null)
    private val deleteOverlay = MutableStateFlow<DeleteOverlay>(DeleteOverlay.None)
    private val markingAiVoice = MutableStateFlow(false)

    /** Bumped once books were marked, to count again the ones an AI voice still has. */
    private val aiVoiceMarks = MutableStateFlow(0)

    private sealed interface DeleteOverlay {
        data object None : DeleteOverlay

        data object Deleting : DeleteOverlay

        /** Last delete attempt failed; [message] surfaces in the UI until dismissed. */
        data class Failed(
            val message: String,
        ) : DeleteOverlay
    }

    private val dataState: Flow<ContributorDetailUiState> =
        contributorIdFlow.flatMapLatest { id ->
            if (id == null) {
                flowOf(ContributorDetailUiState.Idle)
            } else {
                observeReadyState(id).onStart { emit(ContributorDetailUiState.Loading) }
            }
        }

    /**
     * Fully reactive Ready-state pipeline: the contributor, its per-role book lists, and the derived
     * series are all LIVE Room subscriptions. Removing this contributor from a book updates the
     * `book_contributors` mirror, which re-emits on [ContributorRepository.observeBooksForContributorRole]
     * and refreshes the list here — no re-navigation required (Finding #21). Mirrors the healthy
     * `ContributorBooksViewModel`; the earlier one-shot `.first()` snapshots were the stale-read bug.
     *
     * A null contributor row (the DAO filters tombstones) resolves to [ContributorDetailUiState.NotFound]
     * via [settleIntoNotFound] instead of starving the pipeline — the old `filterNotNull()` left the
     * screen on Loading forever for a merged-away or never-present contributor.
     */
    private fun observeReadyState(contributorId: String): Flow<ContributorDetailUiState> =
        combine(
            contributorRepository.observeById(contributorId),
            contributorRepository.observeRolesWithCountForContributor(contributorId),
        ) { contributor, rolesWithCount -> contributor to rolesWithCount }
            .flatMapLatest { [contributor, rolesWithCount] ->
                if (contributor == null) {
                    settleIntoNotFound()
                } else {
                    observeRoleBooks(contributorId, rolesWithCount).flatMapLatest { roleBooks ->
                        observeSeries(roleBooks).map { series ->
                            buildReadyState(contributor, roleBooks, series)
                        }
                    }
                }
            }

    /**
     * Resolves a null contributor row to [ContributorDetailUiState.NotFound] after a short settle
     * window. The grace period exists because [ContributorRepository.observeById]'s cache-miss RPC
     * fallback emits null first and only then re-emits the freshly cached row — an immediate
     * NotFound would flash before Ready. A row arriving inside the window cancels the pending
     * emission (`flatMapLatest` upstream), so in the common case the happy path never sees
     * NotFound. A fetch slower than the window does show NotFound briefly, then self-corrects:
     * the pipeline stays live, so the state flips to Ready the moment the row lands.
     */
    private fun settleIntoNotFound(): Flow<ContributorDetailUiState> =
        flow {
            delay(NOT_FOUND_SETTLE_WINDOW)
            emit(ContributorDetailUiState.NotFound)
        }

    /** Live per-role book lists, one live subscription per role, combined into a single emission. */
    private fun observeRoleBooks(
        contributorId: String,
        rolesWithCount: List<RoleWithBookCount>,
    ): Flow<List<RoleBooks>> {
        if (rolesWithCount.isEmpty()) return flowOf([])
        val perRole =
            rolesWithCount.map { roleWithCount ->
                contributorRepository
                    .observeBooksForContributorRole(contributorId, roleWithCount.role)
                    .map { books -> RoleBooks(roleWithCount, books) }
            }
        return combine(perRole) { it.toList() }
    }

    /** Live series subscriptions derived from the current [roleBooks], ordered by contributor presence. */
    private fun observeSeries(roleBooks: List<RoleBooks>): Flow<List<SeriesWithBooks>> {
        val distinctBooks = roleBooks.flatMap { it.booksWithRole }.map { it.book }.distinctBy { it.id }
        val seriesIds = distinctBooks.flatMap { it.series }.map { it.seriesId }.distinct()
        if (seriesIds.isEmpty()) return flowOf([])
        val flows = seriesIds.map { seriesRepository.observeSeriesWithBooks(it) }
        return combine(flows) { emitted ->
            emitted
                .filterNotNull()
                .sortedWith(
                    compareByDescending<SeriesWithBooks> { sb ->
                        distinctBooks.count { b -> b.series.any { it.seriesId == sb.series.id.value } }
                    }.thenBy { it.series.name },
                )
        }
    }

    /** A role paired with its currently-observed books. */
    private data class RoleBooks(
        val roleWithCount: RoleWithBookCount,
        val booksWithRole: List<BookWithContributorRole>,
    )

    /**
     * How many books the AI voice [ContributorDetailUiState.Ready.aiVoice] offers to mark, or null for no offer: this is
     * a person, the viewer may not curate the library, or the server is too old or didn't answer.
     */
    private val aiVoiceBooks: Flow<Int?> =
        contributorIdFlow.flatMapLatest { id ->
            if (id == null) {
                flowOf(null)
            } else {
                combine(
                    contributorRepository.observeById(id).map { it != null && AiNarration.isVirtualVoice(it.name) },
                    permissionsRepository.observeCan(Permission.CURATE_LIBRARY),
                    availabilities.observe(ServerFeature.NARRATED_BY_AI),
                ) { isAiVoice, canCurate, support -> isAiVoice && canCurate && support.isAvailable }
                    .distinctUntilChanged()
                    .flatMapLatest { isOffered ->
                        if (isOffered) aiVoiceMarks.flatMapLatest { countAiVoiceBooks(id) } else flowOf(null)
                    }
            }
        }

    private fun countAiVoiceBooks(id: String): Flow<Int?> =
        flow {
            emit(null)
            val count = contributorEditRepository.countVirtualVoiceBooks(ContributorId(id))
            if (count is AppResult.Success) emit(count.data.takeIf { it > 0 })
        }

    val state: StateFlow<ContributorDetailUiState> =
        combine(
            flow = dataState,
            flow2 = deleteOverlay,
            flow3 = permissionsRepository.observeCan(Permission.EDIT_METADATA),
            flow4 = permissionsRepository.observeCan(Permission.CURATE_LIBRARY),
            flow5 = availabilities.observe(ServerFeature.IMAGE_FRAMING),
        ) { data, overlay, canEdit, canCurate, framing ->
            if (data is ContributorDetailUiState.Ready) {
                data.copy(
                    isDeleting = overlay is DeleteOverlay.Deleting,
                    deleteError = (overlay as? DeleteOverlay.Failed)?.message,
                    canEditMetadata = canEdit,
                    canCurateLibrary = canCurate,
                    photoFraming = framing,
                )
            } else {
                data
            }
        }.combine(
            combine(aiVoiceBooks, markingAiVoice) { books, isMarking -> books?.let { AiVoiceOffer(it, isMarking) } },
        ) { data, offer ->
            if (data is ContributorDetailUiState.Ready) data.copy(aiVoice = offer) else data
        }.stateIn(
            scope = viewModelScope,
            started = WhileSubscribedForUi,
            initialValue = ContributorDetailUiState.Idle,
        )

    private val navActionsChannel = Channel<ContributorDetailNavAction>(Channel.BUFFERED)
    val navActions: Flow<ContributorDetailNavAction> = navActionsChannel.receiveAsFlow()

    /** Set the contributor to observe. Safe to call repeatedly with the same id. */
    fun loadContributor(contributorId: String) {
        contributorIdFlow.value = contributorId
    }

    /**
     * Frames the loaded contributor's photo from the detail page's "Adjust photo" — committed at once, offline-first. A
     * failure (no photo; no user) goes to the error bus; success needs no reply, since Room already shows the new frame.
     */
    fun adjustPhoto(frame: ImageFrame) {
        val contributorId = contributorIdFlow.value ?: return
        val ready = state.value as? ContributorDetailUiState.Ready
        if (ready != null && !ready.photoFraming.isAvailable) return
        viewModelScope.launch {
            val result = contributorEditRepository.setImageFrame(ContributorId(contributorId), frame)
            if (result is AppResult.Failure) errorBus.emit(result.error)
        }
    }

    /** Confirm deletion of the currently-loaded contributor. */
    fun confirmDelete() {
        val contributorId = contributorIdFlow.value ?: return
        viewModelScope.launch {
            deleteOverlay.value = DeleteOverlay.Deleting

            when (val result = deleteContributorUseCase(contributorId)) {
                is AppResult.Success -> {
                    deleteOverlay.value = DeleteOverlay.None
                    navActionsChannel.trySend(ContributorDetailNavAction.Deleted)
                }

                is AppResult.Failure -> {
                    deleteOverlay.value = DeleteOverlay.Failed(result.message)
                }
            }
        }
    }

    /**
     * Marks all of this AI voice's books as narrated by AI. Asking first is the screen's job. When nothing credits the
     * voice any more its page is gone, so the screen goes back, as after a delete.
     */
    fun markAiVoiceBooks() {
        val id = contributorIdFlow.value ?: return
        if ((state.value as? ContributorDetailUiState.Ready)?.aiVoice == null) return
        if (!markingAiVoice.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (val result = contributorEditRepository.markVirtualVoiceBooks(ContributorId(id))) {
                    is AppResult.Success -> {
                        val isGone =
                            withTimeoutOrNull(MARKED_SYNC_WAIT) {
                                contributorRepository
                                    .observeById(id)
                                    .filter { it == null }
                                    .map { true }
                                    .first()
                            }
                        if (isGone == true) {
                            navActionsChannel.trySend(ContributorDetailNavAction.Deleted)
                        } else {
                            aiVoiceMarks.update { it + 1 }
                        }
                    }

                    is AppResult.Failure -> {
                        errorBus.emit(result.error)
                    }
                }
            } finally {
                markingAiVoice.value = false
            }
        }
    }

    /** Dismiss a delete error shown in the Ready state. */
    fun dismissDeleteError() {
        deleteOverlay.update { if (it is DeleteOverlay.Failed) DeleteOverlay.None else it }
    }

    private suspend fun buildReadyState(
        contributor: Contributor,
        roleBooks: List<RoleBooks>,
        series: List<SeriesWithBooks>,
    ): ContributorDetailUiState.Ready {
        val allCreditedAs = mutableMapOf<String, String>()
        val roleBooksFull = mutableListOf<List<BookListItem>>()

        val roleSections =
            roleBooks.map { (roleWithCount, booksWithRole) ->
                val books = booksWithRole.map { it.book }
                booksWithRole.forEach { bwr ->
                    val creditedAs = bwr.creditedAs
                    if (creditedAs != null && !creditedAs.equals(contributor.name, ignoreCase = true)) {
                        allCreditedAs[bwr.book.id.value] = creditedAs
                    }
                }
                roleBooksFull += books
                RoleSection(
                    role = roleWithCount.role,
                    displayName = roleToDisplayName(roleWithCount.role),
                    bookCount = roleWithCount.bookCount,
                    previewBooks = books.take(PREVIEW_BOOK_COUNT),
                )
            }

        val distinctBooks = roleBooksFull.flatten().distinctBy { it.id }
        val totalDuration = distinctBooks.sumOf { it.duration }.milliseconds

        val allPreviewBooks = roleSections.flatMap { it.previewBooks }
        val bookProgress = playbackPositionRepository.calculateProgressMap(allPreviewBooks)

        return ContributorDetailUiState.Ready(
            contributor = contributor,
            roleSections = roleSections,
            bookProgress = bookProgress,
            bookCreditedAs = allCreditedAs,
            series = series,
            bookCount = distinctBooks.size,
            totalDuration = totalDuration,
            isDeleting = false,
            deleteError = null,
        )
    }

    companion object {
        /** Number of books to show in the horizontal preview. */
        private const val PREVIEW_BOOK_COUNT = 10

        /**
         * How long a null contributor row may linger before it is declared NotFound — long enough
         * to cover Room's re-emission after the cache-miss RPC fallback writes a fetched row (a
         * slow network fetch included), short enough that a genuinely missing contributor doesn't
         * feel stuck on Loading. Erring long is deliberate: an extra second of Loading on a
         * missing row is cheaper than a false "no longer here" verdict flipping to Ready.
         *
         * Internal so tests key their virtual-time advances to the real window.
         */
        internal val NOT_FOUND_SETTLE_WINDOW = 1500.milliseconds

        /** How long the changed books and the removed voice may take to arrive before the page stops waiting. */
        private val MARKED_SYNC_WAIT = 10.seconds

        /** Threshold for showing "View All" button. */
        const val VIEW_ALL_THRESHOLD = 6

        /** Convert a role string to a user-friendly display name. */
        fun roleToDisplayName(role: String): String =
            when (role.lowercase()) {
                ContributorRole.AUTHOR.apiValue -> "Written By"
                ContributorRole.NARRATOR.apiValue -> "Narrated By"
                ContributorRole.TRANSLATOR.apiValue -> "Translated By"
                ContributorRole.EDITOR.apiValue -> "Edited By"
                else -> role.replaceFirstChar { it.uppercase() }
            }
    }
}

/**
 * UI state for the Contributor Detail screen.
 */
sealed interface ContributorDetailUiState {
    /** No contributor selected (pre-[ContributorDetailViewModel.loadContributor]). */
    data object Idle : ContributorDetailUiState

    /** Upstream has not yet produced data for the selected contributor. */
    data object Loading : ContributorDetailUiState

    /** Contributor loaded with role sections and per-book progress. */
    data class Ready(
        val contributor: Contributor,
        val roleSections: List<RoleSection>,
        val bookProgress: Map<BookId, BookProgress.InProgress>,
        /** Maps bookId to creditedAs name when different from contributor's name. */
        val bookCreditedAs: Map<String, String>,
        /** Series this contributor's books belong to (full series, for the grid). */
        val series: List<SeriesWithBooks>,
        /** Distinct book count across all roles (a book counts once even if author+narrator). */
        val bookCount: Int,
        /** Total duration of the distinct books, for the "Hours" stat. */
        val totalDuration: Duration,
        /** True while a delete is in flight. Screen shows an overlay spinner. */
        val isDeleting: Boolean,
        /** Non-null when the last delete attempt failed. Screen shows a snackbar. */
        val deleteError: String?,
        /** May edit this contributor and match its metadata (Edit metadata). */
        val canEditMetadata: Boolean = false,
        /** May delete this contributor (Curate library). */
        val canCurateLibrary: Boolean = false,
        /** Whether the server can keep how the photo is framed ("Adjust photo"). */
        val photoFraming: FeatureAvailability = FeatureAvailability.Available,
        /** The offer to mark this AI voice's books as narrated by AI; null for a person, or without the permission. */
        val aiVoice: AiVoiceOffer? = null,
    ) : ContributorDetailUiState {
        /** Formats the total duration as "${hours}h ${minutes}m" or "${minutes}m". */
        fun formatTotalDuration(): String = DurationFormatter.hoursMinutes(totalDuration)
    }

    /** Load failed. */
    data class Error(
        val message: String,
    ) : ContributorDetailUiState

    /**
     * The requested contributor has no live local row — either it was merged into another
     * contributor (its row is tombstoned, and the server would only return the same tombstone)
     * or it never existed here (a stale deep link or notification). Terminal: the screen should
     * offer a way back rather than wait, because no retry can produce this contributor.
     */
    data object NotFound : ContributorDetailUiState
}

/** An AI voice stored as a contributor: how many [books] it narrates, and whether they are being marked right now. */
data class AiVoiceOffer(
    val books: Int,
    val isMarking: Boolean,
)

/** Navigation events emitted by [ContributorDetailViewModel]. */
sealed interface ContributorDetailNavAction {
    /** The contributor is gone, deleted or marked as an AI voice — the screen should pop back. */
    data object Deleted : ContributorDetailNavAction
}

/**
 * A section displaying books for a specific role.
 */
data class RoleSection(
    val role: String,
    val displayName: String,
    val bookCount: Int,
    val previewBooks: List<BookListItem>,
) {
    /** Whether to show "View All" button. */
    val showViewAll: Boolean
        get() = bookCount > ContributorDetailViewModel.VIEW_ALL_THRESHOLD
}
