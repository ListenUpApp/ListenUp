package com.calypsan.listenup.client.features.library

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import listenup.composeapp.generated.resources.selection_select
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import com.calypsan.listenup.client.design.util.onSecondaryClick
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.DownloadBadge
import com.calypsan.listenup.client.design.components.downloadBadgeDescription
import com.calypsan.listenup.client.domain.model.DownloadPhase
import com.calypsan.listenup.client.design.components.HeldLabel
import com.calypsan.listenup.client.design.components.RestrictedBookMarker
import com.calypsan.listenup.client.design.transitions.bookCoverHeroKey
import com.calypsan.listenup.client.design.components.BookCoverModel
import com.calypsan.listenup.client.design.components.LiveChip
import com.calypsan.listenup.client.design.components.cookieScallopShape
import com.calypsan.listenup.client.design.components.CoverScrimDefaults
import com.calypsan.listenup.client.design.components.ProgressOverlay
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.presentation.library.BookCardStatus
import com.calypsan.listenup.domain.BookProgress
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.library_card_finished_length
import listenup.composeapp.generated.resources.library_card_progress_a11y
import listenup.composeapp.generated.resources.common_completed
import listenup.composeapp.generated.resources.common_selected
import listenup.composeapp.generated.resources.library_has_documents_badge

/** Test tag on a Library card's progress mark: the linear indicator (the wave is for the book playing now). */
internal const val LIBRARY_CARD_PROGRESS_TAG = "library-card-progress"

// Material 3's hover state-layer opacity.
private const val HOVER_STATE_LAYER_ALPHA = 0.08f

/** How far an unavailable card's art and title fade (Home offline). */
private const val UNAVAILABLE_ALPHA = 0.5f

/**
 * Unified floating book card with editorial design.
 *
 * Cover art is the hero. No container boxing.
 * A soft glow radiates from behind, creating depth without harsh shadows.
 * Press interaction uses scale animation for tactile feedback.
 *
 * Supports all book card variants:
 * - Library grid: progress, completion badge, selection, focus border
 * - Home: a Library card with one accessible label
 * - Currently Listening: a Live chip on the art
 * - Discover: basic cover with optional subtitle (e.g. series name)
 * - Recently Added: basic cover with title/author
 *
 * @param cover Bundled cover identity (id, title, author, coverPath, coverHash). Travels
 *   as one unit so a call-site can never silently drop [BookCoverModel.coverHash].
 * @param onClick Callback when card is clicked
 * @param duration Formatted duration string (e.g. "12h 30m")
 * @param subtitle Additional text line (e.g. series name, "Book 1 of X")
 * @param progress Optional [BookProgress.InProgress]: the overlay prints its percent. Shows when not finished.
 * @param timeRemaining Optional formatted time remaining (e.g., "2h 15m left")
 * @param isFinished Authoritative completion status. Shows completion badge when true.
 * @param isLive Draws a [LiveChip] on the art's top-end corner: the reader on it is listening right now.
 * @param captions Quiet one-line facts under the author (e.g. "Book 1 of Mistborn", "24h 39m", "Added 2 days ago").
 * @param downloadPhase Where the book's download stands: a [DownloadBadge] at the cover's bottom-end corner, and the
 *   state in the cover's accessible name. Null (or not downloaded) draws nothing.
 * @param unavailableReason When non-null, the book cannot play here right now (Home offline, "Needs a connection"):
 *   the art and title dim to half and this line replaces the status line. The card stays tappable.
 * @param hasDocuments Whether this book has at least one PDF document attached.
 * @param isHeld Whether this book is held for review in the admin inbox — draws [HeldLabel] at the
 *   cover's top-leading corner.
 * @param isInSelectionMode Whether multi-select mode is active
 * @param isSelected Whether this book is currently selected
 * @param onLongPress Callback when card is long-pressed or right-clicked (selection, or the Library's book menu)
 * @param longPressLabel What TalkBack calls the long press ("Book actions" in the Library); "Select" when null
 * @param coverOverlay Drawn last inside the cover's box, so a menu placed there hangs from the cover
 * @param cardWidth Fixed width for horizontal rows, or null to fill parent (library grid)
 * @param narratorLine Who reads the book, from [com.calypsan.listenup.client.design.components.narratorLine]. Library grids pass it; their `Adaptive(160.dp)` cells always meet
 *   the 160 dp floor.
 * @param libraryStatus When non-null, this card is a Library card: the status drives the progress mark,
 *   finished badge and last line, and overrides [duration], [progress], [timeRemaining] and [isFinished].
 * @param progressUnderTitle Compact Library grid (Android phone, board `Main`): a wavy indicator under
 *   the title instead of a progress mark on the art.
 * @param accessibilityLabel When non-null the card is one accessibility element announced by this text:
 *   its title, author, progress and time left stop being separate stops. Click and long-press stay actions on it.
 * @param title What the card goes by: the book, unless it stands for a story in it, as on Home. The art and its
 *   fallback stay the book's
 * @param byline The line under the title: the author, unless the card has more to say there (Home's Up next names
 *   the reading order, and a story the book it is from)
 * @param coverCaption Drawn between the art and the title, in the metadata's column
 * @param modifier Optional modifier for the card
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookCard(
    cover: BookCoverModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    duration: String? = null,
    subtitle: String? = null,
    progress: BookProgress.InProgress? = null,
    timeRemaining: String? = null,
    isFinished: Boolean = false,
    isLive: Boolean = false,
    hasDocuments: Boolean = false,
    isHeld: Boolean = false,
    isInSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    longPressLabel: String? = null,
    coverOverlay: (@Composable BoxScope.() -> Unit)? = null,
    cardWidth: Dp? = null,
    narratorLine: String? = null,
    libraryStatus: BookCardStatus? = null,
    progressUnderTitle: Boolean = false,
    accessibilityLabel: String? = null,
    captions: List<String> = [],
    unavailableReason: String? = null,
    downloadPhase: DownloadPhase? = null,
    title: String = cover.title,
    byline: String? = cover.author,
    coverCaption: (@Composable () -> Unit)? = null,
) {
    val contentAlpha = if (unavailableReason != null) UNAVAILABLE_ALPHA else 1f
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val haptics = LocalHaptics.current

    // Animate scale for press, focus, and selection
    val scale by animateFloatAsState(
        targetValue =
            when {
                isPressed -> 0.96f
                isFocused -> 1.05f
                isSelected -> 0.98f
                else -> 1f
            },
        label = "card_scale",
    )

    // Animate border color for selection
    val borderColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
            },
        label = "border_color",
    )

    // Animate border for focus (TV/keyboard navigation)
    val focusBorderColor by animateColorAsState(
        targetValue =
            if (isFocused) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
            },
        label = "focus_border_color",
    )

    val widthModifier = if (cardWidth != null) Modifier.width(cardWidth) else Modifier
    val selectLabel = longPressLabel ?: stringResource(Res.string.selection_select)

    Column(
        modifier =
            modifier
                .then(widthModifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                // A right-click is the pointer's long press: it takes the long-press path, never the book.
                .onSecondaryClick(
                    onLongPress?.let { longPress ->
                        {
                            haptics.longPress()
                            longPress()
                        }
                    },
                ).then(
                    if (onLongPress != null) {
                        Modifier.combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            // Our gated haptics.longPress() owns the feel; suppress
                            // combinedClickable's built-in long-press haptic so it doesn't double up.
                            hapticFeedbackEnabled = false,
                            // Say what the long press does, or TalkBack offers a bare "long press".
                            onLongClickLabel = selectLabel,
                            onClick = {
                                haptics.press()
                                onClick()
                            },
                            onLongClick = {
                                haptics.longPress()
                                onLongPress()
                            },
                        )
                    } else {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = {
                                haptics.press()
                                onClick()
                            },
                        )
                    },
                ).then(
                    // In multi-select a tap toggles the book: a checkbox, checked or not, not just a border.
                    if (isInSelectionMode) {
                        Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(isSelected)
                        }
                    } else {
                        Modifier
                    },
                ).then(
                    if (accessibilityLabel != null) {
                        Modifier.clearAndSetSemantics {
                            contentDescription = accessibilityLabel
                            role = if (isInSelectionMode) Role.Checkbox else Role.Button
                            onClick {
                                onClick()
                                true
                            }
                            onLongPress?.let { longPress ->
                                onLongClick(label = selectLabel) {
                                    longPress()
                                    true
                                }
                            }
                            if (isInSelectionMode) toggleableState = ToggleableState(isSelected)
                        }
                    } else {
                        Modifier
                    },
                ),
    ) {
        // Cover with optional overlays and indicators
        Box(Modifier.alpha(contentAlpha)) {
            val isCompleted = if (libraryStatus != null) libraryStatus is BookCardStatus.Finished else isFinished
            // A Library card's art carries the progress mark only on wide windows; compact grids draw
            // it under the title instead (board `Main`).
            val artProgress =
                when {
                    libraryStatus == null -> if (isCompleted) null else progress?.fraction
                    libraryStatus is BookCardStatus.InProgress && !progressUnderTitle -> libraryStatus.fraction
                    else -> null
                }
            val artProgressLabel =
                (libraryStatus as? BookCardStatus.InProgress)?.let {
                    stringResource(Res.string.library_card_progress_a11y, it.percent)
                }

            BookCardCover(
                bookId = cover.bookId,
                coverPath = cover.coverPath,
                coverHash = cover.coverHash,
                contentDescription =
                    listOfNotNull(
                        cover.title,
                        downloadBadgeDescription(downloadPhase),
                    ).joinToString(", "),
                title = cover.title,
                author = cover.author.orEmpty(),
                progress = artProgress,
                progressPercent = if (libraryStatus == null && !isCompleted) progress?.percent else null,
                progressDescription = artProgressLabel,
                timeRemaining = if (isCompleted || libraryStatus != null) null else timeRemaining,
                isHovered = isHovered,
                isSelected = isSelected || isFocused,
                borderColor = if (isSelected) borderColor else focusBorderColor,
                modifier =
                    if (cardWidth != null) {
                        Modifier.aspectRatio(1f)
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(1f)
                    },
            )

            // Selection checkbox takes precedence over completion / documents badges.
            if (isInSelectionMode) {
                SelectionIndicator(
                    isSelected = isSelected || isFocused,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                )
            } else if (isLive) {
                LiveChip(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
            } else if (isCompleted) {
                CompletionBadge(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
            } else if (hasDocuments) {
                DocumentsBadge(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
            }

            // The top-start corner belongs to who-can-see-it, clear of every TopEnd listening badge.
            // Held (the inbox) and the collection lock never mark the same book — the restricted set
            // excludes held books — and the else makes that true even for a frame of disagreement.
            if (isHeld) {
                HeldLabel(modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
            } else {
                RestrictedBookMarker(
                    bookId = cover.bookId,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                )
            }

            downloadPhase?.let { phase ->
                DownloadBadge(phase = phase, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
            }

            coverOverlay?.invoke(this)
        }

        Spacer(modifier = Modifier.height(if (cardWidth != null) 8.dp else 6.dp))

        // Metadata
        Column(modifier = Modifier.padding(horizontal = if (cardWidth != null) 2.dp else 4.dp)) {
            coverCaption?.invoke()
            Text(
                text = title,
                style =
                    if (cardWidth != null) {
                        MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.2).sp,
                        )
                    } else {
                        MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.2).sp,
                        )
                    },
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alpha(contentAlpha),
            )

            byline?.let { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alpha(contentAlpha),
                )
            }

            narratorLine?.let { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            captions.forEach { caption ->
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (unavailableReason != null) {
                Text(
                    text = unavailableReason,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (libraryStatus != null) {
                LibraryStatusLine(status = libraryStatus, progressUnderTitle = progressUnderTitle)
            } else {
                duration?.let { dur ->
                    Text(
                        text = dur,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            subtitle?.let { sub ->
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A Library card's last line: time left in the Library action colour, with a wavy progress
 * mark when [progressUnderTitle]; "Finished · 12h 4m"; or the book's length.
 */
@Composable
private fun LibraryStatusLine(
    status: BookCardStatus,
    progressUnderTitle: Boolean,
) {
    when (status) {
        is BookCardStatus.InProgress -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (progressUnderTitle) {
                    val progressLabel =
                        stringResource(Res.string.library_card_progress_a11y, status.percent)
                    // Linear, with M3's track gap and stop dot: the wave is reserved for the book playing
                    // now (M3E alignment, rev 7).
                    LinearProgressIndicator(
                        progress = { status.fraction },
                        modifier =
                            Modifier
                                .width(56.dp)
                                .testTag(LIBRARY_CARD_PROGRESS_TAG)
                                .semantics { contentDescription = progressLabel },
                    )
                }
                Text(
                    text =
                        stringResource(
                            Res.string.book_time_left,
                            DurationFormatter.hoursMinutes(status.timeLeftMs.milliseconds),
                        ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    // The Library action colour (N6); dynamic colour keeps working.
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        is BookCardStatus.Finished -> {
            Text(
                text =
                    stringResource(
                        Res.string.library_card_finished_length,
                        DurationFormatter.hoursMinutes(status.durationMs.milliseconds),
                    ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        is BookCardStatus.NotStarted -> {
            Text(
                text = DurationFormatter.hoursMinutes(status.durationMs.milliseconds),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** Scallop badge with a book glyph, shown on the cover of books that have a PDF document. */
@Composable
private fun DocumentsBadge(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .size(28.dp)
                .clip(cookieScallopShape())
                .background(MaterialTheme.colorScheme.secondary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ListenUpIcons.MenuBook,
            contentDescription = stringResource(Res.string.library_has_documents_badge),
            tint = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Unified cover composable handling all overlay variants.
 *
 * Supports:
 * - BookCoverImage with gradient placeholder fallback (no cover)
 * - Progress overlay (when progress != null and > 0)
 * - Selection/focus border
 */
@Composable
private fun BookCardCover(
    bookId: String,
    coverPath: String?,
    coverHash: String? = null,
    contentDescription: String?,
    title: String,
    author: String,
    progress: Float? = null,
    progressPercent: Int? = null,
    progressDescription: String? = null,
    timeRemaining: String? = null,
    isHovered: Boolean = false,
    isSelected: Boolean = false,
    borderColor: Color = Color.Transparent,
    modifier: Modifier = Modifier,
) {
    val shape = ContentShapes.card

    // Outer Box allows avatar to overflow the clipped cover area
    Box(modifier = modifier) {
        // Cover container with shadow and clip
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .shadow(elevation = 6.dp, shape = shape)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .then(
                        if (isSelected) {
                            Modifier.border(
                                width = 3.dp,
                                color = borderColor,
                                shape = shape,
                            )
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            // Always render BookCoverImage — handles server URL fallback for missing local files
            BookCoverImage(
                bookId = bookId,
                coverPath = coverPath,
                coverHash = coverHash,
                contentDescription = contentDescription,
                title = title,
                author = author,
                heroKey = bookCoverHeroKey(bookId),
                heroClipShape = shape,
                modifier = Modifier.matchParentSize(),
            )

            // Hover state layer: the Material hover tint over the cover, so a pointer knows what it is on.
            if (isHovered) {
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = HOVER_STATE_LAYER_ALPHA)),
                )
            }

            // A Library card (it names its progress) draws a thin line along the art's bottom edge,
            // because its last line already says the time left (board Library-AndroidTablet); every
            // other card keeps the percentage overlay.
            if (progress != null && progress > 0f && progressDescription != null) {
                // Inset clear of the art's rounded corners, on a small scrim so it reads on a dark cover
                // as well as a light one. Linear with M3's track gap and stop dot (the wave is for the
                // book playing now).
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .clip(CircleShape)
                            .background(CoverScrimDefaults.color)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(LIBRARY_CARD_PROGRESS_TAG)
                                .semantics { this.contentDescription = progressDescription },
                    )
                }
            } else if (progressPercent != null) {
                ProgressOverlay(
                    percent = progressPercent,
                    timeRemaining = timeRemaining,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

/**
 * Selection indicator shown when in multi-select mode.
 * Shows a filled checkmark when selected, empty circle when not.
 */
@Composable
private fun SelectionIndicator(
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    val backgroundColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        label = "selection_bg",
    )

    val iconTint by animateColorAsState(
        targetValue =
            if (isSelected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        label = "selection_icon",
    )

    Box(
        modifier =
            modifier
                .size(28.dp)
                .shadow(
                    elevation = 2.dp,
                    shape = CircleShape,
                ).background(
                    color = backgroundColor,
                    shape = CircleShape,
                ).then(
                    if (!isSelected) {
                        Modifier.border(
                            width = 2.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = CircleShape,
                        )
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Icon(
                imageVector = ListenUpIcons.CheckCircleFilled,
                contentDescription = stringResource(Res.string.common_selected),
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Completion badge shown when a book is marked as finished — the Material 3 Expressive scallop
 * ([cookieScallopShape], `MaterialShapes.Cookie9Sided`), matching every other badge in the app.
 */
@Composable
private fun CompletionBadge(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .size(28.dp)
                // Shadow must come from a convex shape: Skia's concave-shadow
                // tessellator can wedge the RenderThread into an ANR on the scallop.
                .shadow(
                    elevation = 3.dp,
                    shape = CircleShape,
                ).background(
                    // The light cookie with a dark check (boards Main / Library-AndroidTablet): it reads
                    // on any cover, where a mid-tone tertiary fill sank into one.
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = cookieScallopShape(),
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ListenUpIcons.CheckFilled,
            contentDescription = stringResource(Res.string.common_completed),
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size(18.dp),
        )
    }
}
