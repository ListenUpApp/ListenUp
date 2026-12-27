package com.calypsan.listenup.client.presentation.chaptereditor

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineFileBoundary
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.chapter.ChapterAnchor
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi

/**
 * The chapter editor for one book, shared by Android, iOS and web.
 *
 * State is a **projection**, not an accumulation: `observeChapters` is the source of truth and the
 * user's unsaved work is a [ChapterDraft] layered over it. That shape is what makes the awkward
 * case behave — a sync frame landing while someone is mid-edit updates the underlying set, the
 * draft stays exactly as it was, and `changedElsewhere` becomes true because the fork point no
 * longer matches. Nothing is silently overwritten, and nothing has to be latched and cleared by
 * hand from three different places.
 *
 * Scoped per-book: [bookId] arrives as a Koin parameter, because the editor is always entered for
 * one book and never switches.
 *
 * Every client drives it the same way — read [state], call the edit methods, collect [events] —
 * and each is responsible for clearing the ViewModel when the screen goes: Android through its
 * `ViewModelStore`, iOS through its bridge, web when its session closes. Without that the
 * `viewModelScope` outlives the screen and the save coroutine orphans.
 */
class ChapterEditorViewModel(
    private val bookId: String,
    bookRepository: BookRepository,
    private val bookEditRepository: BookEditRepository,
    private val errorBus: ErrorBus,
    // Read only for the loaded book's file boundaries: the session exposes no timeline. The engine, which every
    // platform binds (iOS binds no PlaybackManager).
    engine: PlayerEngine,
    private val playerSession: PlayerSession,
    availabilities: FeatureAvailabilities,
) : ViewModel() {
    /** The user's unsaved work, or null while the editor is simply following the mirror. */
    private val draft = MutableStateFlow<ChapterDraft?>(null)
    private val selectedChapterId = MutableStateFlow<String?>(null)
    private val saving = MutableStateFlow(false)

    /**
     * Boundaries pinned against drift correction.
     *
     * Deliberately outside [ChapterDraft]: a lock is a decision about a boundary, not an edit to
     * one. Folding it into the draft would make `isDirty` true for a book nobody has changed, and
     * make `undo` un-decide a pin the user never meant to undo.
     */
    private val lockedChapterIds = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The anchors pinned so far, or null while the guided drift flow is closed.
     *
     * Only the anchors are stored. The preview is recomputed from them and the current chapters
     * every time state is projected, so a proposal cannot describe a set that has since changed —
     * the same reason `changedElsewhere` is derived rather than latched.
     */
    private val driftAnchors = MutableStateFlow<DriftAnchors?>(null)

    /**
     * "Not now", for this editing session only. Outside [ChapterDraft] for the same reason a lock is:
     * declining an offer is a decision, not an edit, so it is neither dirty nor undoable.
     */
    private val partSuggestionDismissed = MutableStateFlow(false)

    /** The parts of the editor the user drives directly, combined once to stay inside `combine`'s arity. */
    private val session =
        combine(
            flow = draft,
            flow2 = selectedChapterId,
            flow3 = saving,
            flow4 = lockedChapterIds,
            flow5 = driftAnchors,
            transform = ::EditorSession,
        )

    private val eventChannel = Channel<ChapterEditorEvent>(Channel.BUFFERED)

    /** Save outcomes, delivered once. Collect at the screen's entry point. */
    val events: Flow<ChapterEditorEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<ChapterEditorUiState> =
        combine(
            flow = bookRepository.observeChapters(bookId),
            flow2 = bookRepository.observeBookDetail(bookId),
            flow3 = session,
            flow4 = engine.timeline,
            flow5 =
                combine(
                    flow = partSuggestionDismissed,
                    flow2 = availabilities.observe(ServerFeature.CHAPTER_HEADINGS),
                    flow3 = availabilities.observe(ServerFeature.PART_OPENING),
                    transform = ::Triple,
                ),
        ) { mirrored, book, current, loaded, [suggestionDismissed, headings, partOpenings] ->
            if (book == null) {
                ChapterEditorUiState.Loading
            } else {
                val chapters = current.draft?.chapters ?: mirrored
                // Intersected rather than pruned on removal: a lock naming a chapter that is no
                // longer there cannot survive, by construction rather than by remembering.
                val locked = current.lockedIds intersect chapters.mapTo(mutableSetOf()) { it.id }
                ChapterEditorUiState.Editing(
                    bookTitle = book.title,
                    chapters = chapters,
                    bookDurationMs = book.duration,
                    selectedChapterId = current.selectedChapterId,
                    isDirty = current.draft?.isDirty == true,
                    canUndo = current.draft?.canUndo == true,
                    isSaving = current.isSaving,
                    // Derived, not latched: true exactly while the draft's fork point disagrees
                    // with what the mirror now holds.
                    changedElsewhere = current.draft != null && current.draft.forkedFrom != mirrored,
                    // Intersected rather than pruned on removal: a lock naming a chapter that is
                    // no longer there cannot survive, by construction rather than by remembering.
                    lockedChapterIds = locked,
                    drift =
                        current.driftAnchors?.let { anchors ->
                            driftStateFor(
                                anchors = anchors,
                                chapters = chapters,
                                lockedIds = locked,
                                bookDurationMs = book.duration,
                            )
                        },
                    fileBoundaries = fileBoundariesOf(loaded),
                    partSuggestion =
                        if (suggestionDismissed || !headings.isAvailable) null else chapters.partSuggestion(),
                    headings = headings,
                    partOpenings = partOpenings,
                )
            }
        }.stateIn(
            viewModelScope,
            WhileSubscribedForUi,
            ChapterEditorUiState.Loading,
        )

    /** The loaded book's audio-file boundaries, or none when the player holds another book (or nothing). */
    private fun fileBoundariesOf(loaded: PlaybackTimeline?): List<TimelineFileBoundary> =
        if (loaded?.bookId != BookId(bookId)) {
            []
        } else {
            loaded.files.map { TimelineFileBoundary(label = it.filename, startMs = it.startOffsetMs) }
        }

    /** Pins or unpins [chapterId] against drift correction. */
    fun toggleLock(chapterId: String) {
        lockedChapterIds.update { if (chapterId in it) it - chapterId else it + chapterId }
    }

    /** Focuses one boundary; the list and the detail lane both follow it. */
    fun select(chapterId: String?) {
        selectedChapterId.value = chapterId
    }

    /** Moves [chapterId] to [newStartMs], clamped between its neighbours. */
    fun retime(
        chapterId: String,
        newStartMs: Long,
    ) {
        edit { chapters, duration -> chapters.retimed(chapterId, newStartMs, duration) }
    }

    /** Nudges [chapterId] by [deltaMs] — the ± buttons and the arrow keys. */
    fun nudge(
        chapterId: String,
        deltaMs: Long,
    ) {
        edit { chapters, duration ->
            val current = chapters.firstOrNull { it.id == chapterId } ?: return@edit chapters
            chapters.retimed(chapterId, current.startTime + deltaMs, duration)
        }
    }

    /** Takes the playhead's exact millisecond as [chapterId]'s start — snap-to-playhead. */
    fun snapToPlayhead(
        chapterId: String,
        playheadMs: Long,
    ) {
        edit { chapters, duration -> chapters.retimed(chapterId, playheadMs, duration) }
    }

    /** Retitles [chapterId]. Blank titles are refused rather than stored. */
    fun retitle(
        chapterId: String,
        title: String,
    ) {
        edit { chapters, _ -> chapters.retitled(chapterId, title) }
    }

    /**
     * Inserts a boundary at [atMs], splitting the chapter there.
     *
     * The id is minted here rather than server-side because the edit has to appear instantly and
     * survive going offline — the same reason every other edit in this app writes locally first.
     */
    fun addAt(
        atMs: Long,
        title: String,
    ) {
        edit { chapters, duration ->
            chapters.added(id = Uuid.random().toString(), title = title, atMs = atMs, bookDurationMs = duration)
        }
    }

    /**
     * Inserts a boundary halfway through [chapterId]'s span — the row overflow's "Insert below".
     * The midpoint rather than the playhead, because the row being acted on is not necessarily the
     * one playing; the new boundary is then refined like any other.
     */
    fun insertBelow(
        chapterId: String,
        title: String,
    ) {
        edit { chapters, duration ->
            val chapter = chapters.firstOrNull { it.id == chapterId } ?: return@edit chapters
            val midpoint = chapter.startTime + chapter.duration / 2
            chapters.added(id = Uuid.random().toString(), title = title, atMs = midpoint, bookDurationMs = duration)
        }
    }

    /**
     * Plays from [chapterId]'s start — the row overflow's "Play from here", which is how the playhead
     * reaches a boundary for snap-to-playhead to take.
     *
     * Only while this book is the one loaded: starting it from cold would replace whatever the
     * listener has going with no confirmation, so the screens disable the action until the book is
     * playing, the same rule as "Add chapter at playhead".
     */
    fun playFrom(chapterId: String) {
        val loaded = playerSession.state.value as? PlayerSessionState.Loaded
        if (loaded?.bookId != BookId(bookId)) return
        val editing = state.value as? ChapterEditorUiState.Editing ?: return
        val startMs = editing.chapters.firstOrNull { it.id == chapterId }?.startTime ?: return
        playerSession.playBook(loaded.bookId, startMs)
    }

    /** Removes [chapterId], merging its span into the chapter before it. */
    fun remove(chapterId: String) {
        edit { chapters, duration -> chapters.removed(chapterId, duration) }
    }

    /** Starts a [tier] marker at [chapterId], named [title]. */
    fun startMarker(
        chapterId: String,
        tier: ChapterMarkerTier,
        title: String,
    ) {
        editHeadings { chapters, _ ->
            when (tier) {
                ChapterMarkerTier.Part -> chapters.withPartMarker(chapterId, title)
                ChapterMarkerTier.Book -> chapters.withBookMarker(chapterId, title)
            }
        }
    }

    /**
     * Sets the [tier] marker on [chapterId] to be named [title] and start at [toChapterId], as one
     * undo step: one Save, one edit. Pass the current name to only move it, and [chapterId] as
     * [toChapterId] to only rename it. A blank name is refused, because removing is its own act.
     *
     * @param trackBelow what is set for the track below a part, or null to leave it: a part that moves then starts at
     *   Automatic, any other keeps what it has.
     */
    fun saveMarker(
        chapterId: String,
        tier: ChapterMarkerTier,
        title: String,
        toChapterId: String,
        trackBelow: PartOpening? = null,
    ) {
        val isKept = tier == ChapterMarkerTier.Part && canKeepPartOpenings()
        editHeadings { chapters, _ ->
            val placed =
                chapters.withRenamedMarker(chapterId, tier, title).withMovedMarker(chapterId, tier, toChapterId)
            // A move onto a chapter that already opens a part is refused, and the choice was for the track it would have had.
            val isRefused = toChapterId != chapterId && placed.any { it.id == chapterId && it.partTitle != null }
            trackBelow?.takeIf { isKept && !isRefused }?.let { placed.withPartOpening(toChapterId, it) } ?: placed
        }
    }

    /** Sets what becomes of the track below the part [chapterId] opens. Automatic leaves it to the names again. */
    fun chooseTrackBelow(
        chapterId: String,
        choice: PartOpening,
    ) {
        if (canKeepPartOpenings()) editHeadings { chapters, _ -> chapters.withPartOpening(chapterId, choice) }
    }

    /** Merges the track [chapterId] into the header of the part it opens, or takes it out again: whichever it isn't now. */
    fun turnTrackBelow(chapterId: String) {
        if (canKeepPartOpenings()) editHeadings { chapters, _ -> chapters.withPartOpeningTurned(chapterId) }
    }

    private fun canKeepPartOpenings(): Boolean =
        state.value.let { it is ChapterEditorUiState.Editing && it.partOpenings.isAvailable }

    /** Removes the [tier] marker from [chapterId]. The chapter itself stays. */
    fun removeMarker(
        chapterId: String,
        tier: ChapterMarkerTier,
    ) {
        editHeadings { chapters, _ ->
            when (tier) {
                ChapterMarkerTier.Part -> chapters.withoutPartMarker(chapterId)
                ChapterMarkerTier.Book -> chapters.withoutBookMarker(chapterId)
            }
        }
    }

    /** "Use as parts": marks every suggested chapter, as one undo step. */
    fun acceptPartSuggestion() {
        editHeadings { chapters, _ -> chapters.withSuggestedParts() }
    }

    /** "Not now": hides the suggestion until the editor is next opened. */
    fun dismissPartSuggestion() {
        partSuggestionDismissed.value = true
    }

    /**
     * Replaces the whole set — the commit step of drift correction.
     *
     * `internal`, not public: [applyDrift] is its only production caller, and no client wires it
     * directly. The spec that proves an invalid set is refused locally reaches it from the same
     * module, which is the one place it is meant to be reachable from.
     */
    internal fun replaceAll(chapters: List<Chapter>) = edit { _, duration -> chapters.withDerivedDurations(duration) }

    /** Opens the guided drift flow with nothing pinned yet. */
    fun beginDrift() {
        driftAnchors.value = DriftAnchors()
    }

    /**
     * Pins [chapterId] as really starting at [trueStartMs].
     *
     * The first pin becomes the earlier anchor and the second the later one. A third **replaces**
     * the second rather than being appended: `correctDrift` rejects more than two anchors outright,
     * so a flow that could accumulate them would only ever produce a refusal the user cannot read.
     */
    fun pinAnchor(
        chapterId: String,
        trueStartMs: Long,
    ) {
        val anchor = ChapterAnchor(chapterId, trueStartMs)
        driftAnchors.update { current ->
            val open = current ?: DriftAnchors()
            if (open.first == null) open.copy(first = anchor) else open.copy(second = anchor)
        }
    }

    /** Abandons the proposal. Nothing moved, so there is nothing to undo. */
    fun cancelDrift() {
        driftAnchors.value = null
    }

    /**
     * Commits the previewed correction as a single undoable edit.
     *
     * Reads the preview out of [state] rather than recomputing it, so what lands is precisely the
     * set whose ghosts the user approved. A refused proposal applies nothing — the flow stays open
     * so the mis-set anchor can be fixed rather than silently discarded.
     */
    fun applyDrift() {
        val editing = state.value as? ChapterEditorUiState.Editing ?: return
        val ready = editing.drift?.preview as? DriftPreview.Ready ?: return
        replaceAll(ready.corrected)
        driftAnchors.value = null
    }

    /** Steps back one edit. A no-op when there is nothing to undo. */
    fun undo() {
        draft.update { it?.undone() }
    }

    /** Throws every unsaved edit away and follows the mirror again. */
    fun resetToSource() {
        draft.value = null
    }

    /**
     * Saves the working set.
     *
     * The set is validated first and refused locally if it cannot be sent — see
     * [validateForSave] for why that is a crash rather than an error otherwise.
     *
     * On success the draft is dropped so the editor follows the mirror again — which is already
     * correct, because the repository writes the edit to Room before the round-trip. On failure the
     * draft is kept untouched: the user's work is the one thing a failed save must never cost them.
     */
    fun save() {
        val editing = state.value as? ChapterEditorUiState.Editing ?: return
        if (saving.value) return

        // Checked before anything is mapped onto the wire types, because ChapterInput validates in
        // its `init` — an invalid set would not be refused there, it would THROW, inside this
        // coroutine, and reach the user as a save that silently vanished.
        val problems = editing.chapters.validateForSave(editing.bookDurationMs)
        if (problems.isNotEmpty()) {
            eventChannel.trySend(ChapterEditorEvent.Invalid(problems))
            return
        }

        val before = (draft.value?.forkedFrom ?: editing.chapters).associate { it.id to it.partOpening }
        viewModelScope.launch {
            saving.value = true
            val inputs = editing.chapters.map { it.toInput(before) }
            val result = bookEditRepository.setBookChapters(BookId(bookId), inputs)
            saving.value = false
            when (result) {
                is AppResult.Success -> {
                    draft.value = null
                    if (editing.losesHeadings()) errorBus.emit(TransportError.ChapterTitlesNotKept())
                    eventChannel.trySend(ChapterEditorEvent.Saved)
                }

                is AppResult.Failure -> {
                    errorBus.emit(result.error)
                    eventChannel.trySend(ChapterEditorEvent.SaveFailed(result.error))
                }
            }
        }
    }

    /** Whether saving these chapters leaves their part and book titles behind: the server is known not to keep any. */
    private fun ChapterEditorUiState.Editing.losesHeadings(): Boolean =
        headings is FeatureAvailability.NeedsNewerServer &&
            chapters.any { it.partTitle != null || it.bookTitle != null }

    /** [edit], for the part and book titles, which not every server can keep. */
    private fun editHeadings(transform: (List<Chapter>, Long) -> List<Chapter>) {
        val editing = state.value as? ChapterEditorUiState.Editing ?: return
        if (editing.headings.isAvailable) edit(transform)
    }

    /**
     * Applies [transform] to the working set, forking a draft from the mirror on the first edit.
     *
     * Reads the current chapters out of [state] rather than keeping a second copy, so there is
     * exactly one answer to "what is being edited". Edits only ever arrive from a screen that is
     * collecting [state], so it is `Editing` whenever this is reachable.
     *
     * A transform that changes nothing forks nothing. An empty draft would stop the editor following
     * the mirror, and report the next sync frame as a conflict with an edit nobody made.
     */
    private fun edit(transform: (List<Chapter>, Long) -> List<Chapter>) {
        val editing = state.value as? ChapterEditorUiState.Editing ?: return
        val next = transform(editing.chapters, editing.bookDurationMs)
        if (next == editing.chapters) return
        draft.update { current ->
            (current ?: ChapterDraft(chapters = editing.chapters, forkedFrom = editing.chapters)).mutate(next)
        }
    }
}

/** Renames in place. Renaming a marker that is not there is no edit: it must not invent one. */
private fun List<Chapter>.withRenamedMarker(
    chapterId: String,
    tier: ChapterMarkerTier,
    title: String,
): List<Chapter> {
    val isMarked = any { it.id == chapterId && tier.titleOn(it) != null }
    return when {
        !isMarked -> this
        tier == ChapterMarkerTier.Part -> withPartMarker(chapterId, title)
        else -> withBookMarker(chapterId, title)
    }
}

private fun List<Chapter>.withMovedMarker(
    chapterId: String,
    tier: ChapterMarkerTier,
    toChapterId: String,
): List<Chapter> =
    when (tier) {
        ChapterMarkerTier.Part -> movedPartMarker(chapterId, toChapterId)
        ChapterMarkerTier.Book -> movedBookMarker(chapterId, toChapterId)
    }

/** What the user is driving right now, as one value — see [ChapterEditorViewModel.session]. */
private data class EditorSession(
    val draft: ChapterDraft?,
    val selectedChapterId: String?,
    val isSaving: Boolean,
    val lockedIds: Set<String>,
    val driftAnchors: DriftAnchors?,
)

/**
 * The anchors pinned in the guided drift flow, before they are worth previewing.
 *
 * Distinct from [DriftProposal] because that type requires a first anchor, and the flow is opened
 * with none — the user pins after opening, not before.
 */
private data class DriftAnchors(
    val first: ChapterAnchor? = null,
    val second: ChapterAnchor? = null,
)

/**
 * Turns pinned anchors into something to show.
 *
 * An open flow always produces a state, even with nothing pinned — that empty state is what tells
 * the screen to prompt for the first anchor. Only once one exists is there a proposal worth
 * previewing; before that there is nothing to refuse, and reporting a refusal would be describing
 * the user's progress as an error.
 */
private fun driftStateFor(
    anchors: DriftAnchors,
    chapters: List<Chapter>,
    lockedIds: Set<String>,
    bookDurationMs: Long,
): ChapterEditorUiState.DriftState {
    val first = anchors.first ?: return ChapterEditorUiState.DriftState()
    val proposal = DriftProposal(first = first, second = anchors.second, lockedIds = lockedIds)
    return ChapterEditorUiState.DriftState(
        proposal = proposal,
        preview = previewDrift(chapters, proposal, bookDurationMs),
    )
}

/**
 * The wire shape, carrying the grouping headers through untouched.
 *
 * A [PartOpening] is only sent when this edit changed it from what the chapters had [before] it, by id. The edit has
 * every chapter of the book in it, and may wait on this device for days: saying "Automatic" for a part nobody touched
 * here would undo what was chosen for it on another device meanwhile.
 */
private fun Chapter.toInput(before: Map<String, PartOpening>): ChapterInput =
    ChapterInput(
        id = id,
        title = title,
        startTime = startTime,
        duration = duration,
        partTitle = partTitle,
        bookTitle = bookTitle,
        partOpening = partOpening.takeIf { partTitle != null && it != before[id] },
    )
