package com.calypsan.listenup.web.features.contributordetail

import com.calypsan.listenup.domain.BookProgress
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.ProgressLook
import com.calypsan.listenup.web.design.ProgressBar
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.ConfirmDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributordetail.formatLifeDates
import com.calypsan.listenup.web.design.Breadcrumb
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.avatarTintFor
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.design.ContributorPhoto
import com.calypsan.listenup.web.design.FrameConfirm
import com.calypsan.listenup.web.design.PhotoFramingDialog
import com.calypsan.listenup.web.design.contributorPhotoUrl
import com.calypsan.listenup.web.design.rememberPhotoFraming
import com.calypsan.listenup.web.design.tintGradient
import com.calypsan.listenup.web.design.isSafeHref
import org.jetbrains.compose.web.css.width
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.motion.staggerChildrenOnArrival
import com.calypsan.listenup.web.motion.contributorHeroKey
import com.calypsan.listenup.web.motion.heroTarget

/**
 * Contributor Detail — the person behind the books, over the shared
 * [com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailViewModel]'s state.
 *
 * Pure in [state]: everything rendered here comes from the ViewModel, nothing is fetched from this
 * layer — the same split [com.calypsan.listenup.web.features.bookdetail.BookDetailPage] makes, for
 * the same reason (the store wiring lives one level up, once B2 adds routing).
 *
 * Each role panel shows a preview and, when [RoleSection.showViewAll], a way to the rest —
 * [ContributorBooksPage], over the shared
 * [com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksViewModel]. Before
 * that page existed the count badge named a total the browser could not open: forty books claimed,
 * ten reachable.
 */
@Composable
fun ContributorDetailPage(
    state: ContributorDetailUiState,
    onOpenLibrary: () -> Unit,
    onOpenContributors: () -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onOpenRoleBooks: (String) -> Unit,
    onEdit: () -> Unit,
    onMatchMetadata: () -> Unit,
    /**
     * Remove this contributor. No default: a defaulted no-op would render a real, enabled Delete
     * that does nothing — the same reasoning `BookDetailPage.onPlay` carries.
     */
    onConfirmDelete: () -> Unit,
    onDismissDeleteError: () -> Unit,
    /**
     * Save a new frame for this contributor's photo, at once (decided Q2: from the page, the editor
     * saves). No default: a defaulted no-op would render a real Adjust photo whose Save does nothing.
     */
    onAdjustPhoto: (ImageFrame) -> Unit,
    /** Say the frame was saved; the route raises the toast. */
    onPhotoAdjusted: () -> Unit,
    /** Mark all of an AI voice's books as narrated by AI. No default, for the same reason. */
    onMarkAiVoice: () -> Unit,
) {
    Div(attrs = { classes("cd") }) {
        // The breadcrumb renders in every state, including the ones with no contributor: a page
        // that cannot show who you asked for must still show the way out of it.
        Breadcrumb(
            trail = ["Library", "Contributors", crumb(state)],
            onNavigate = { index -> if (index == 0) onOpenLibrary() else onOpenContributors() },
        )

        when (state) {
            is ContributorDetailUiState.Ready -> {
                ReadyContent(
                    state,
                    onOpenBook,
                    onOpenSeries,
                    onOpenRoleBooks,
                    onEdit,
                    onMatchMetadata,
                    onConfirmDelete,
                    onDismissDeleteError,
                    PhotoAdjust(onAdjustPhoto, onPhotoAdjusted),
                    onMarkAiVoice,
                )
            }

            is ContributorDetailUiState.Error -> {
                PageHeader(title = crumb(state))
                WayBack(
                    heading = "This contributor can't be shown",
                    body = state.message,
                    onOpenContributors = onOpenContributors,
                )
            }

            ContributorDetailUiState.NotFound -> {
                // Terminal per the ViewModel's own contract — no retry can produce this
                // contributor, so the honest move is an explanation and a way back, not a spinner.
                PageHeader(title = crumb(state))
                WayBack(
                    heading = "This person isn't here any more",
                    body = "They may have been merged into another contributor, or the link is stale.",
                    onOpenContributors = onOpenContributors,
                )
            }

            ContributorDetailUiState.Loading, ContributorDetailUiState.Idle -> {
                PageHeader(title = crumb(state), pending = true)
                LoadingState()
            }
        }
    }
}

private fun crumb(state: ContributorDetailUiState): String =
    if (state is ContributorDetailUiState.Ready) state.contributor.name else "Contributor"

/**
 * The shape every non-Ready state takes: what happened, in plain words, and the one honest
 * destination left — Contributors, the list this page was reached from.
 */
@Composable
private fun WayBack(
    heading: String,
    body: String,
    onOpenContributors: () -> Unit,
) {
    EmptyState(title = heading, body = body) {
        Button(kind = ButtonKind.Primary, onClick = { onOpenContributors() }) {
            Text("Back to Contributors")
        }
    }
}

@Composable
private fun ReadyContent(
    state: ContributorDetailUiState.Ready,
    onOpenBook: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onOpenRoleBooks: (String) -> Unit,
    onEdit: () -> Unit,
    onMatchMetadata: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDeleteError: () -> Unit,
    photoAdjust: PhotoAdjust,
    onMarkAiVoice: () -> Unit,
) {
    // Local, like every picker's visibility on every platform: asking is the page's business and
    // the ViewModel has no step for it. Android's `showDeleteConfirmation` is the same variable.
    var confirming by remember { mutableStateOf(false) }

    // ⛔ Above the hero, not beside the button that failed. A delete that did not happen leaves the
    // contributor on screen looking untouched, so the only thing that can say otherwise is a line
    // the reader cannot miss on their way back to the page.
    state.deleteError?.let { message ->
        Div(attrs = {
            classes("banner", "err")
            attr("role", "alert")
        }) {
            Span { Text(message) }
            Button(
                kind = ButtonKind.Secondary,
                size = ButtonSize.Sm,
                onClick = { onDismissDeleteError() },
                label = "Dismiss delete error",
                attrs = {
                    classes("cd-err-x")
                },
            ) { Text("Dismiss") }
        }
    }

    val framing = rememberPhotoFraming()
    val photoUrl = state.contributor.imagePath?.let { contributorPhotoUrl(state.contributor.idString, it) }
    Hero(
        state = state,
        onEdit = onEdit,
        onMatchMetadata = onMatchMetadata,
        onAdjustPhoto =
            photoUrl?.let { url ->
                {
                    framing.openUrl(url, state.contributor.imageFrame) { frame ->
                        photoAdjust.save(frame)
                        photoAdjust.saved()
                    }
                }
            },
        isDeleting = state.isDeleting,
    ) { confirming = true }
    // A photo that won't open can only be replaced, and replacing is Contributor edit's job (R6).
    PhotoFramingDialog(framing, FrameConfirm.Save, onChooseAnother = onEdit)

    ConfirmDialog(
        open = confirming,
        title = "Delete contributor",
        // Android's wording, because the consequence is the same one and a reader who has seen it
        // on their phone should not have to re-read a different sentence to check.
        body = "This will remove ${state.contributor.name} from your library. This action cannot be undone.",
        confirmLabel = "Delete",
        onConfirm = {
            confirming = false
            onConfirmDelete()
        },
        onDismiss = { confirming = false },
    )

    // Where Android puts the biography: after the hero's facts, before the work.
    state.contributor.description?.takeIf { it.isNotBlank() }?.let { biography ->
        Div(attrs = { classes("cd-about") }) {
            Panel(title = "About") {
                // Plain text, as on Android and iOS: a biography is not book-description markdown.
                P(attrs = { classes("cd-bio") }) { Text(biography) }
            }
        }
    }

    state.aiVoice?.let { AiVoicePanel(it, onMarkAiVoice) }

    state.roleSections.forEach { section ->
        key(section.role) {
            Div(attrs = { classes("cd-role-section") }) {
                Panel(title = section.displayName, trailing = { CountBadge(section.bookCount) }) {
                    Div(attrs = {
                        classes("cd-tile-grid")
                        staggerChildrenOnArrival()
                    }) {
                        section.previewBooks.forEach { book ->
                            key(book.id.value) {
                                RoleTile(
                                    book = book,
                                    progress = state.bookProgress[book.id],
                                    onOpen = { onOpenBook(book.id.value) },
                                )
                            }
                        }
                    }
                    // Only when there is genuinely more than the preview holds. A "View all" over a
                    // panel already showing everything sends the reader to the same books twice.
                    if (section.showViewAll) {
                        Button(
                            kind = ButtonKind.Primary,
                            onClick = { onOpenRoleBooks(section.role) },
                            attrs = {
                                classes("cd-view-all")
                            },
                        ) { Text("View all ${section.bookCount}") }
                    }
                }
            }
        }
    }

    if (state.series.isNotEmpty()) {
        Div(attrs = { classes("cd-series-section") }) {
            Panel(title = "Series", trailing = { CountBadge(state.series.size) }) {
                Div(attrs = { classes("cd-series-grid") }) {
                    state.series.forEach { seriesWithBooks ->
                        key(seriesWithBooks.series.id.value) {
                            SeriesCard(
                                seriesWithBooks = seriesWithBooks,
                                onOpen = { onOpenSeries(seriesWithBooks.series.id.value) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hero(
    state: ContributorDetailUiState.Ready,
    onEdit: () -> Unit,
    onMatchMetadata: () -> Unit,
    onAdjustPhoto: (() -> Unit)?,
    isDeleting: Boolean,
    onDeleteClick: () -> Unit,
) {
    Div(attrs = { classes("cd-hero") }) {
        Div(attrs = {
            classes("cd-avatar")
            // Decorative: the hero's accessible name is the H1 beside it, not the monogram.
            attr("aria-hidden", "true")
            style { property("background", avatarTintFor(state.contributor.name)) }
            // The arrival half of the avatar's flight from the Contributors list. See [heroTarget].
            heroTarget(contributorHeroKey(state.contributor.idString))
        }) {
            ContributorPhoto(
                contributorId = state.contributor.idString,
                name = state.contributor.name,
                imagePath = state.contributor.imagePath,
                frame = state.contributor.imageFrame,
            )
        }

        Div(attrs = { classes("cd-name-block") }) {
            PageHeader(title = state.contributor.name, display = true)

            Div(attrs = { classes("cd-roles") }) {
                state.roleSections.forEach { section ->
                    key(section.role) {
                        Span(attrs = {
                            classes("cd-role-chip")
                            if (section.role != ContributorRole.AUTHOR.apiValue) classes("is-muted")
                        }) { Text(heroChipLabel(section.role)) }
                    }
                }
                creditedAsLine(state.bookCreditedAs)?.let { line ->
                    Span(attrs = { classes("cd-alias") }) { Text(line) }
                }
            }

            PersonLines(state.contributor)

            Div(attrs = { classes("cd-stats") }) {
                StatPill(WebIcon.Book, bookCountLabel(state.bookCount))
                // "of audio" — never "listened": this is the library's total duration for the
                // contributor's books, not a record of how much of it anyone has actually heard.
                StatPill(WebIcon.Clock, "${state.formatTotalDuration()} of audio")
            }
        }

        // Each control shows only to a reader who may use it: editing and matching follow Edit
        // metadata, deleting follows Curate library — the same gates the server enforces.
        if (state.canEditMetadata) {
            // Icon-only, so the accessible name is the attribute rather than the content — the same
            // shape Book Detail's Edit uses, for the same reason: a hero has no room for a verb.
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Lg,
                onClick = { onEdit() },
                label = "Edit contributor",
                attrs = {
                    classes("cd-edit")
                },
            ) { Icon(WebIcon.Pencil) }

            // Beside Edit, for the reason Book Detail's is: editing changes what the reader believes;
            // matching asks a catalogue and offers its answer.
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Lg,
                onClick = { onMatchMetadata() },
                label = "Match details",
                attrs = {
                    classes("cd-match")
                },
            ) { Icon(WebIcon.Sparkles) }

            // Only over a photo: there is nothing to frame in a monogram.
            onAdjustPhoto?.let { adjust ->
                Button(
                    kind = ButtonKind.Icon,
                    size = ButtonSize.Lg,
                    onClick = adjust,
                    label = "Adjust photo",
                    attrs = {
                        classes("cd-adjust")
                    },
                ) { Icon(WebIcon.Crop) }
            }
        }

        if (state.canCurateLibrary) {
            // Last, and disabled while its own work is in flight — a second press would ask the server
            // to delete someone already being deleted.
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Lg,
                onClick = { onDeleteClick() },
                label = if (isDeleting) "Deleting contributor" else "Delete contributor",
                attrs = {
                    classes("cd-delete")
                    if (isDeleting) attr("disabled", "")
                    attr("title", "Delete contributor")
                },
            ) { Icon(WebIcon.Trash) }
        }
    }
}

@Composable
private fun StatPill(
    icon: WebIcon,
    label: String,
) {
    Span(attrs = { classes("cd-stat") }) {
        Icon(icon, size = STAT_ICON_SIZE)
        Span(attrs = { classes("cd-stat-label") }) { Text(label) }
    }
}

@Composable
private fun CountBadge(count: Int) {
    Span(attrs = { classes("cd-count-badge") }) { Text(count.toString()) }
}

/**
 * One book tile in a role panel: cover (real artwork via [coverUrl], falling back to a
 * title-over-gradient tile the same way [com.calypsan.listenup.web.features.library.BookCard]
 * does for the library grid — [com.calypsan.listenup.web.design.Cover] itself is fixed-pixel and
 * can't take this grid's percentage sizing), the title, and a progress underline when
 * [progress] is known.
 */
@Composable
internal fun RoleTile(
    book: BookListItem,
    progress: BookProgress.InProgress?,
    onOpen: () -> Unit,
) {
    Div(attrs = {
        classes("cd-tile")
        tabIndex(0)
        attr("role", "button")
        onKeyDown { event ->
            if (event.key == "Enter" || event.key == " ") {
                event.preventDefault()
                onOpen()
            }
        }
        onClick { onOpen() }
    }) {
        Div(attrs = { classes("cd-tile-frame") }) {
            // Decorative: the tile's title is printed directly beneath it.
            Cover(
                title = book.title,
                imageUrl = coverUrl(book.id.value, book.coverHash, TILE_COVER_RUNG),
                size = null,
                radius = TILE_COVER_RADIUS,
                decorative = true,
                overlay = { RestrictedMarker(book.id.value) },
            )
            // Absent, not zero-width: a book [progress] doesn't know about (never started, or
            // finished — `calculateProgressMap` excludes both) draws no bar rather than a false one.
            progress?.let {
                ProgressBar(
                    value = it.fraction,
                    label = "Listening progress",
                    look = ProgressLook.Overlay,
                    percent = it.percent,
                )
            }
        }
        Div(attrs = { classes("cd-tile-title") }) { Text(book.title) }
    }
}

/**
 * A series this contributor's books belong to.
 *
 * ⛔ No done/total progress bar, unlike the artboard. [SeriesWithBooks] carries no per-book
 * completion data — `ContributorDetailUiState.Ready.bookProgress` deliberately excludes finished
 * books (`calculateProgressMap` keeps only `BookProgress.InProgress`), so there is no way to tell "finished" from
 * "never started" from what this page has. `SeriesDetailViewModel` has its own `FINISHED_THRESHOLD`
 * concept, but it isn't surfaced here — inventing a second one for this card would be a product
 * rule this page made up, not one the codebase already agreed on. The page this card now opens
 * does show that progress, because the ViewModel behind THAT page computes it.
 *
 * The card is a `<button>`, not a div with a click handler: it goes somewhere, so it has to be
 * reachable by keyboard and announce itself as a control — the same contract `.shelf-book-open`
 * and `.bd-by-name` already carry.
 */
@Composable
private fun SeriesCard(
    seriesWithBooks: SeriesWithBooks,
    onOpen: () -> Unit,
) {
    Button(attrs = {
        classes("cd-series-card")
        attr("type", BUTTON_VALUE)
        onClick { onOpen() }
    }) {
        SeriesFan(seriesWithBooks.booksSortedBySequence())
        Div(attrs = { classes("cd-series-info") }) {
            Div(attrs = { classes("cd-series-name") }) { Text(seriesWithBooks.series.name) }
            Div(attrs = { classes("cd-series-count") }) { Text(bookCountLabel(seriesWithBooks.books.size)) }
        }
    }
}

/** The fanned-deck accent: up to [FAN_DEPTH] covers, front book first, each one a step further back. */
@Composable
private fun SeriesFan(booksInOrder: List<BookListItem>) {
    val fanned = booksInOrder.take(FAN_DEPTH)
    if (fanned.isEmpty()) return

    val fanWidth = FAN_FRONT_SIZE + (fanned.size - 1) * FAN_LEFT_STEP
    Div(attrs = {
        classes("cd-series-fan")
        style { property("width", "${fanWidth}px") }
    }) {
        // Rendered back-to-front so the front tile — the one with the shadow and the title — paints
        // on top, the same stacking order the artboard's own fan uses.
        fanned.indices.reversed().forEach { index ->
            val book = fanned[index]
            val isFront = index == 0
            Div(attrs = {
                classes("cd-fan-tile")
                if (isFront) classes("is-front")
                style {
                    property("left", "${index * FAN_LEFT_STEP}px")
                    property("top", "${index * FAN_TOP_STEP}px")
                    property("width", "${FAN_FRONT_SIZE - index * FAN_SIZE_STEP}px")
                    property("height", "${FAN_FRONT_SIZE - index * FAN_SIZE_STEP}px")
                    property(
                        "background",
                        tintGradient(
                            seed = book.title,
                            angleDegrees = FAN_GRADIENT_ANGLE,
                            firstSaturation = FAN_FIRST_SATURATION,
                            firstLightness = FAN_FIRST_LIGHTNESS,
                            secondSaturation = FAN_SECOND_SATURATION,
                            secondLightness = FAN_SECOND_LIGHTNESS,
                        ),
                    )
                }
            }) {
                if (isFront) {
                    Span(attrs = { classes("cd-fan-title") }) { Text(book.title) }
                }
            }
        }
    }
}

/** What the hero's Adjust photo does with a frame: save it, then say so. */
private class PhotoAdjust(
    val save: (ImageFrame) -> Unit,
    val saved: () -> Unit,
)

/** "Author" / "Narrator" / … — [ContributorRole.apiValue] capitalized for the hero chip. */
private fun heroChipLabel(role: String): String = role.replaceFirstChar { it.uppercase() }

/** "1 book" vs "64 books" — a one-book credit is real, so the plural is never assumed. */
private fun bookCountLabel(count: Int): String = if (count == 1) "1 book" else "$count books"

/**
 * "also credited as X" from the distinct aliases in [bookCreditedAs] — null when there are none,
 * so the hero never renders an empty "also credited as" line.
 */
internal fun creditedAsLine(bookCreditedAs: Map<String, String>): String? {
    val aliases = bookCreditedAs.values.distinct()
    return if (aliases.isEmpty()) null else "also credited as ${aliases.joinToString(", ")}"
}

private const val STAT_ICON_SIZE = 17

/** The tile grid's covers are small; the smallest server rung comfortably covers a 6-column cell. */
private const val TILE_COVER_RUNG = 200

private const val FAN_DEPTH = 3

private const val FAN_FRONT_SIZE = 82

private const val FAN_SIZE_STEP = 5

private const val FAN_LEFT_STEP = 18

private const val FAN_TOP_STEP = 2.5

private const val FAN_GRADIENT_ANGLE = 165

private const val FAN_FIRST_SATURATION = 28

private const val FAN_FIRST_LIGHTNESS = 34

private const val FAN_SECOND_SATURATION = 32

private const val FAN_SECOND_LIGHTNESS = 14

/**
 * Under the name, in Android's order: the other names they write as, their life dates, their
 * website. Each line is drawn only when there is something to say.
 *
 * ⛔ The website is user-typed text: it becomes a link only with an http(s) scheme ([isSafeHref]),
 * and is never written through an HTML sink.
 */
@Composable
private fun PersonLines(contributor: Contributor) {
    contributor.aliases.takeIf { it.isNotEmpty() }?.let { aliases ->
        // en.json's contributor.aka
        P(attrs = { classes("cd-aka") }) { Text("aka ${aliases.joinToString(", ")}") }
    }
    formatLifeDates(contributor.birthDate, contributor.deathDate)?.let { dates ->
        P(attrs = { classes("cd-life") }) { Text(dates) }
    }
    contributor.website?.trim()?.takeIf { it.isNotEmpty() }?.let { site ->
        if (isSafeHref(site)) {
            A(href = site, attrs = {
                classes("cd-site")
                attr("target", "_blank")
                attr("rel", "noopener noreferrer")
            }) { Text(site) }
        } else {
            P(attrs = { classes("cd-site") }) { Text(site) }
        }
    }
}

/** Every button here is an action, never a form submit. */
private const val BUTTON_VALUE = "button"

/** The house corner, the same as a library card's cover, so a book's tile is one shape everywhere. */
private const val TILE_COVER_RADIUS = 12
