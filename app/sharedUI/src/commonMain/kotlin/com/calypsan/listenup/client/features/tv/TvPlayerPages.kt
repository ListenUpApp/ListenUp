package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.design.components.fromLine
import com.calypsan.listenup.client.design.components.starGlyph
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.nowplaying.authorLine
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.error.playerCause
import com.calypsan.listenup.client.presentation.error.playerTitle
import com.calypsan.listenup.client.presentation.player.PlayerBook
import com.calypsan.listenup.client.presentation.player.PlayerCard
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.domain.ListenerRatingLimits
import com.calypsan.listenup.domain.RatingKeyStep
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.allStringResources
import listenup.composeapp.generated.resources.common_home
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.home_how_was_it
import listenup.composeapp.generated.resources.home_next_in_order
import listenup.composeapp.generated.resources.home_play_next_book
import listenup.composeapp.generated.resources.part_play_next
import listenup.composeapp.generated.resources.player_mini_keep_listening
import listenup.composeapp.generated.resources.player_mini_listen_again
import listenup.composeapp.generated.resources.player_mini_resume
import listenup.composeapp.generated.resources.player_np_next_in_series_book
import listenup.composeapp.generated.resources.player_np_sign_in
import listenup.composeapp.generated.resources.player_place_saved
import listenup.composeapp.generated.resources.player_play
import listenup.composeapp.generated.resources.player_reconnecting
import listenup.composeapp.generated.resources.player_reference
import listenup.composeapp.generated.resources.rating_stars_a11y
import listenup.composeapp.generated.resources.rating_stars_unrated
import listenup.composeapp.generated.resources.tv_cant_play
import listenup.composeapp.generated.resources.tv_choose_another
import listenup.composeapp.generated.resources.tv_finished_label
import listenup.composeapp.generated.resources.tv_place_dropped
import listenup.composeapp.generated.resources.tv_stars_hint_a11y
import org.jetbrains.compose.resources.stringResource

/** The connection dropped. It tries by itself and carries on; the button is for those who can't wait. */
@Composable
internal fun TvPlayerWaiting(
    state: PlayerUiState.Loaded,
    part: PlayingPart?,
    progress: () -> PlayerProgress,
    actions: TvPlayerActions,
    isCovered: Boolean,
) {
    MessagePage(
        state = state,
        part = part,
        progress = progress,
        title = stringResource(Res.string.player_reconnecting),
        lines = [stringResource(Res.string.tv_place_dropped)],
        buttons =
            [
                PageButton(stringResource(Res.string.common_try_again), actions.retry),
                PageButton(stringResource(Res.string.tv_choose_another), actions.home),
            ],
        isCovered = isCovered,
    )
}

/** The book can't play: why, and what to do about it. */
@Composable
internal fun TvPlayerProblem(
    state: PlayerUiState.Loaded,
    part: PlayingPart?,
    progress: () -> PlayerProgress,
    card: PlayerCard.Problem,
    actions: TvPlayerActions,
    isCovered: Boolean,
) {
    val error = card.error
    val own = error.televisionCause()
    val saved = stringResource(Res.string.player_place_saved).takeIf { own == null && card.placeSaved }
    val choices = listOfNotNull(card.primaryAction, card.secondaryAction).mapNotNull { problemButton(it, actions) }
    // Trying again won't teach a television a new kind of file, so another book comes first.
    val leavesFirst = error is PlaybackError.UnsupportedFormat
    MessagePage(
        state = state,
        part = part,
        progress = progress,
        title = if (own == null) error.playerTitle() else stringResource(Res.string.tv_cant_play),
        lines =
            listOfNotNull(
                listOfNotNull(own ?: error.playerCause(), saved).joinToString(" ").ifBlank { null },
                error.correlationId?.let { stringResource(Res.string.player_reference, it) },
            ),
        buttons = if (leavesFirst) choices.reversed() else choices,
        isCovered = isCovered,
    )
}

/** Why, in words for a device that keeps no books. Null where the player's own words hold here too. */
@Composable
private fun AppError.televisionCause(): String? =
    Res.allStringResources["tv_cause_${code.lowercase()}"]?.let { stringResource(it) }

@Composable
private fun problemButton(
    action: PlayerCardAction,
    actions: TvPlayerActions,
): PageButton? {
    val act = { actions.card(action) }
    return when (action) {
        PlayerCardAction.Retry -> {
            PageButton(stringResource(Res.string.common_try_again), act)
        }

        PlayerCardAction.Dismiss, PlayerCardAction.CloseBook -> {
            PageButton(stringResource(Res.string.tv_choose_another)) {
                act()
                actions.home()
            }
        }

        PlayerCardAction.SignIn -> {
            PageButton(stringResource(Res.string.player_np_sign_in), act)
        }

        // Looking after the library is not for a television.
        PlayerCardAction.OpenInbox -> {
            null
        }

        PlayerCardAction.Resume -> {
            PageButton(stringResource(Res.string.player_mini_resume), act)
        }

        PlayerCardAction.TapToPlay -> {
            PageButton(stringResource(Res.string.player_play), act)
        }

        PlayerCardAction.ListenAgain -> {
            PageButton(stringResource(Res.string.player_mini_listen_again), act)
        }

        PlayerCardAction.PlayNextBook -> {
            PageButton(stringResource(Res.string.home_play_next_book), act)
        }

        PlayerCardAction.KeepListening -> {
            PageButton(stringResource(Res.string.player_mini_keep_listening), act)
        }
    }
}

internal data class PageButton(
    val text: String,
    val onClick: () -> Unit,
)

@Composable
private fun MessagePage(
    state: PlayerUiState.Loaded,
    part: PlayingPart?,
    progress: () -> PlayerProgress,
    title: String,
    lines: List<String>,
    buttons: List<PageButton>,
    isCovered: Boolean,
) {
    PlayerPage {
        PlayerBookWords(state, part, progress)
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 36.dp).widthIn(max = 720.dp),
        ) {
            Text(
                text = title,
                style = TvText.title,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
            for (line in lines) Text(line, style = TvText.body, color = quietColor())
        }
        Spacer(Modifier.weight(1f))
        Buttons(buttons, Modifier.align(Alignment.CenterHorizontally), takesFocus = !isCovered)
    }
}

/** The first of them has the focus, as soon as the page [takesFocus]. */
@Composable
internal fun Buttons(
    buttons: List<PageButton>,
    modifier: Modifier = Modifier,
    first: FocusRequester = remember { FocusRequester() },
    takesFocus: Boolean = true,
    apart: Dp = 16.dp,
) {
    LaunchedEffect(takesFocus) { if (takesFocus && buttons.isNotEmpty()) first.requestFocus() }
    Row(horizontalArrangement = Arrangement.spacedBy(apart), modifier = modifier) {
        buttons.forEachIndexed { index, button ->
            RemoteButton(
                text = button.text,
                onClick = button.onClick,
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

/**
 * The end of the book. It never goes on by itself: whoever was listening may be asleep. With a book to go on to, that
 * is what OK does and the stars are above it; without one the stars come first.
 */
@Composable
internal fun TvPlayerFinished(
    book: PlayerBook,
    card: PlayerCard.Finished,
    actions: TvPlayerActions,
    isCovered: Boolean,
) {
    val next = card.info.nextBook
    val finished = book.onTelevision()
    val home = PageButton(stringResource(Res.string.common_home), actions.home)
    val listenAgain = remember { FocusRequester() }
    PlayerPage {
        if (next == null) {
            FinishedBook(book = finished, cover = playerCover(), titleStyle = TvText.hero, authors = book.authorLine)
            Text(
                stringResource(Res.string.home_how_was_it),
                style = TvText.title,
                modifier = Modifier.padding(top = 34.dp, bottom = 10.dp),
            )
            Stars(
                yours = card.info.yourHalfStars,
                onRate = actions.rate,
                takesFocus = !isCovered,
                modifier = Modifier.focusProperties { down = listenAgain },
            )
            Spacer(Modifier.weight(1f))
            Buttons(
                [
                    PageButton(stringResource(Res.string.player_mini_listen_again)) {
                        actions.card(PlayerCardAction.ListenAgain)
                    },
                    home,
                ],
                first = listenAgain,
                takesFocus = false,
            )
        } else {
            FinishedBook(book = finished, cover = FinishedCover, titleStyle = TvText.title, authors = null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.home_how_was_it), style = TvText.body)
                    Stars(card.info.yourHalfStars, onRate = actions.rate, takesFocus = false)
                }
            }
            Spacer(Modifier.weight(1f))
            val playNext = if (next.part == null) Res.string.home_play_next_book else Res.string.part_play_next
            NextBook(next) {
                Buttons(
                    [
                        PageButton(stringResource(playNext)) {
                            actions.card(PlayerCardAction.PlayNextBook)
                        },
                        home,
                    ],
                    takesFocus = !isCovered,
                )
            }
        }
    }
}

internal val FinishedCover = 130.dp
internal val NextCover = 220.dp

/** @param spoken What a screen reader says as the page comes up, or null for the words that are there. */
@Composable
internal fun FinishedBook(
    book: TvBook,
    cover: Dp,
    titleStyle: TextStyle,
    authors: String?,
    spoken: String? = null,
    under: @Composable () -> Unit = {},
) {
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
        TvCover(book, size = cover, isFocused = false)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = stringResource(Res.string.tv_finished_label),
                style = TvText.body,
                color = quietColor(),
                modifier =
                    Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (spoken != null) contentDescription = spoken
                    },
            )
            Text(text = book.name, style = titleStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (authors != null) Text(authors, style = TvText.lead, color = quietColor())
            under()
        }
    }
}

@Composable
private fun NextBook(
    next: NextInSeries,
    buttons: @Composable () -> Unit,
) {
    // The number is the book's, so a story of it says which book instead.
    val place =
        next.fromLine() ?: next.sequenceLabel?.let { stringResource(Res.string.player_np_next_in_series_book, it) }
    NextUp(
        book = next.onTelevision(),
        cover = NextCover,
        follows = next.order?.name ?: next.seriesName,
        about = listOfNotNull(place, shortDuration(next.durationMs)),
        buttons = buttons,
    )
}

/**
 * What to go on to, large.
 *
 * @param follows The series or the reading order that it is the next of.
 * @param about What else there is to say, on one line.
 */
@Composable
internal fun NextUp(
    book: TvBook,
    cover: Dp,
    follows: String,
    about: List<String>,
    buttons: @Composable () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
        TvCover(book = book, size = cover, isFocused = false)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(Res.string.home_next_in_order, follows), style = TvText.label, color = quietColor())
            Text(text = book.name, style = TvText.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(about.joinToString(" · "), style = TvText.body, color = quietColor())
            Spacer(Modifier.size(6.dp))
            buttons()
        }
    }
}

private const val STARS = 5

/** Five stars for a remote: Left and Right change them by half a star, and OK keeps them. */
@Composable
private fun Stars(
    yours: Int?,
    onRate: (halfStars: Int) -> Unit,
    takesFocus: Boolean,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    var shown by remember(yours) { mutableIntStateOf(yours ?: 0) }
    LaunchedEffect(takesFocus) { if (takesFocus) focus.requestFocus() }
    val question = stringResource(Res.string.home_how_was_it)
    val hint = stringResource(Res.string.tv_stars_hint_a11y)
    val spoken =
        if (shown == 0) {
            stringResource(Res.string.rating_stars_unrated)
        } else {
            stringResource(Res.string.rating_stars_a11y, ListenerRatingLimits.starsLabel(shown.toDouble()))
        }
    Row(
        modifier =
            modifier
                .focusRequester(focus)
                // Going on without OK keeps nothing.
                .onFocusChanged { if (!it.isFocused) shown = yours ?: 0 }
                .onKeyEvent { event ->
                    val by =
                        when (event.key) {
                            Key.DirectionLeft -> RatingKeyStep.Decrease
                            Key.DirectionRight -> RatingKeyStep.Increase
                            else -> return@onKeyEvent false
                        }
                    if (event.type == KeyEventType.KeyDown) shown = by.applyTo(shown)
                    true
                }.background(focusContainer(isFocused), CircleShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button) {
                    if (shown > 0) onRate(shown)
                }.semantics {
                    contentDescription = "$question $hint"
                    stateDescription = spoken
                }.padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        repeat(STARS) { index ->
            Icon(
                imageVector = starGlyph(shown, index),
                contentDescription = null,
                tint = focusedContent(isFocused),
                modifier = Modifier.padding(horizontal = 4.dp).size(28.dp),
            )
        }
    }
}
