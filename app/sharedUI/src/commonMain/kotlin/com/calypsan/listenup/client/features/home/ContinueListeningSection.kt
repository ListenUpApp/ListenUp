package com.calypsan.listenup.client.features.home

import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.design.components.narratorLine
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.design.components.BrowseCarousel
import com.calypsan.listenup.client.design.components.SectionTitle
import com.calypsan.listenup.client.design.components.toCoverModel
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.features.library.BookCard
import com.calypsan.listenup.client.presentation.library.BookCardStatus
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.needsConnection
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.home_needs_connection
import listenup.composeapp.generated.resources.home_needs_connection_a11y
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.home_continue_listening
import listenup.composeapp.generated.resources.home_card_by_author
import listenup.composeapp.generated.resources.home_in_library
import listenup.composeapp.generated.resources.library_card_progress_a11y
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.presentation.home.upNextPlaces

/** A phone rail card's width (board `Main`). */
private val RailCardWidth = 156.dp

/** The narrowest column a wide row gives a card before it drops to fewer columns. */
private val RowCardMinWidth = 140.dp

/** A wide row shows one line of at most this many cards (Android tablet 6). */
private const val ROW_CARD_CAP = 6

/**
 * "Continue listening": the next book in each reading order the reader follows ([upNext]), then every book in
 * progress, the loaded one first (Simon, 2026-10-27; Home has no Resume hero). Absent entirely when there are none
 * (the caller drops the block). The header ends with In Library, which opens the Library filtered to In progress.
 */
@Composable
internal fun ContinueListeningSection(
    items: List<ContinueListeningItem>,
    upNext: List<UpNextCard>,
    width: HomeWidth,
    selection: HomeSelection,
    onOpenBook: (String) -> Unit,
    onOpenInProgress: () -> Unit,
    modifier: Modifier = Modifier,
    connectivity: HomeConnectivity = HomeConnectivity.Online,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionTitle(
            title = stringResource(Res.string.home_continue_listening),
            modifier = Modifier.padding(horizontal = Spacing.screenMargin),
            trailing = {
                TextButton(onClick = onOpenInProgress) { Text(stringResource(Res.string.home_in_library)) }
            },
        )
        Spacer(Modifier.height(Spacing.titleGap))
        if (width == HomeWidth.Compact) {
            BrowseCarousel(
                items = upNext.map(RowCard::UpNext) + items.map(RowCard::InProgress),
                itemWidth = RailCardWidth,
                itemSpacing = Spacing.itemGap,
                contentPadding = PaddingValues(horizontal = Spacing.screenMargin),
                key = { it.key },
            ) { card ->
                RowCardContent(
                    card = card,
                    isWide = false,
                    selection = selection,
                    onOpenBook = onOpenBook,
                    cardWidth = RailCardWidth,
                    connectivity = connectivity,
                )
            }
        } else {
            AdaptiveCardRow(
                items = items,
                upNext = upNext,
                selection = selection,
                onOpenBook = onOpenBook,
                connectivity = connectivity,
            )
        }
    }
}

/** One card in the row, with a key that stays its own as the row changes. */
private sealed interface RowCard {
    val key: String

    /** The next book in a followed reading order. */
    data class UpNext(
        val card: UpNextCard,
    ) : RowCard {
        override val key get() = card.orderId
    }

    /** A book in progress. */
    data class InProgress(
        val item: ContinueListeningItem,
    ) : RowCard {
        override val key get() = item.bookId
    }
}

@Composable
private fun RowCardContent(
    card: RowCard,
    isWide: Boolean,
    selection: HomeSelection,
    onOpenBook: (String) -> Unit,
    cardWidth: Dp?,
    connectivity: HomeConnectivity,
) {
    when (card) {
        is RowCard.UpNext -> {
            HomeUpNextCard(
                card = card.card,
                isWide = isWide,
                selection = selection,
                onOpenBook = onOpenBook,
                cardWidth = cardWidth,
                connectivity = connectivity,
            )
        }

        is RowCard.InProgress -> {
            HomeBookCard(
                item = card.item,
                isWide = isWide,
                selection = selection,
                onOpenBook = onOpenBook,
                cardWidth = cardWidth,
                connectivity = connectivity,
            )
        }
    }
}

/**
 * One row of equal columns; the count flows with the width (rule 11), capped at [ROW_CARD_CAP]. Up next always
 * leaves a column for a book in progress.
 */
@Composable
private fun AdaptiveCardRow(
    items: List<ContinueListeningItem>,
    upNext: List<UpNextCard>,
    selection: HomeSelection,
    onOpenBook: (String) -> Unit,
    connectivity: HomeConnectivity,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin)) {
        val gap = Spacing.lg
        val columns = ((maxWidth + gap) / (RowCardMinWidth + gap)).toInt().coerceIn(1, ROW_CARD_CAP)
        val next = upNext.take(upNextPlaces(columns, upNext = upNext.size, inProgress = items.size))
        val cards = next.map(RowCard::UpNext) + items.take(columns - next.size).map(RowCard::InProgress)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            cards.forEach { card ->
                key(card.key) {
                    Box(Modifier.weight(1f)) {
                        RowCardContent(
                            card = card,
                            isWide = true,
                            selection = selection,
                            onOpenBook = onOpenBook,
                            cardWidth = null,
                            connectivity = connectivity,
                        )
                    }
                }
            }
            // Keep the cards at their column width when there are fewer books than columns.
            repeat(columns - cards.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * A Home card: Library's card with Home's one label. A `Loading` item is a same-size skeleton. Out of reach
 * ([connectivity]), a book that is not downloaded dims and reads "Needs a connection"; it stays tappable.
 */
@Composable
internal fun HomeBookCard(
    item: ContinueListeningItem,
    isWide: Boolean,
    selection: HomeSelection,
    onOpenBook: (String) -> Unit,
    cardWidth: Dp?,
    connectivity: HomeConnectivity = HomeConnectivity.Online,
) {
    when (item) {
        is ContinueListeningItem.Loading -> {
            Box(
                Modifier
                    .then(if (cardWidth != null) Modifier.width(cardWidth) else Modifier.fillMaxWidth())
                    .aspectRatio(1f)
                    .background(MaterialTheme.colorScheme.surfaceVariant, ContentShapes.card),
            )
        }

        is ContinueListeningItem.Ready -> {
            val book = item.book
            val blocked = book.needsConnection(connectivity)
            BookCard(
                cover = book.toCoverModel(),
                title = book.shownTitle,
                byline = book.fromLine() ?: book.authorNames,
                onClick = { if (selection.isActive) selection.onToggle(book.bookId) else onOpenBook(book.bookId) },
                narratorLine = if (isWide) narratorLine(book.narratorNames, book.narratedByAi) else null,
                libraryStatus =
                    BookCardStatus.InProgress(
                        fraction = book.shownProgress,
                        percent = book.shownPercent,
                        timeLeftMs = book.shownRemainingMs,
                    ),
                progressUnderTitle = !isWide,
                isInSelectionMode = selection.isActive,
                isSelected = book.bookId in selection.selectedIds,
                onLongPress = { selection.onEnter(book.bookId) },
                cardWidth = cardWidth,
                accessibilityLabel = homeCardLabel(book, withNarrator = isWide, needsConnection = blocked),
                unavailableReason = if (blocked) stringResource(Res.string.home_needs_connection) else null,
            )
        }
    }
}

/** Under a story's name: the book it is from. Null for a book. */
@Composable
private fun ContinueListeningBook.fromLine(): String? = part?.let { fromBook(part = it.part.name, book = title) }

/**
 * "Babel, by R. F. Kuang, 11 percent listened, 18h 40m left"; wide windows add "Read by …". The time left
 * is Library's wording on every card, whatever its length (no "Almost done"). A card that
 * [needsConnection] ends "not downloaded, needs a connection" instead. A story says the book it is from in the author's
 * place: "The Ferryman's Bell, from Low Water, 45 percent listened, 1h 39m left".
 */
@Composable
internal fun homeCardLabel(
    book: ContinueListeningBook,
    withNarrator: Boolean,
    needsConnection: Boolean = false,
): String =
    listOfNotNull(
        book.shownTitle,
        book.fromLine()
            ?: book.authorNames.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.home_card_by_author, it) },
        if (withNarrator) narratorLine(book.narratorNames, book.narratedByAi) else null,
        stringResource(Res.string.library_card_progress_a11y, book.shownPercent),
        if (needsConnection) {
            stringResource(Res.string.home_needs_connection_a11y)
        } else {
            val timeLeft = DurationFormatter.hoursMinutes(book.shownRemainingMs.milliseconds)
            stringResource(Res.string.book_time_left, timeLeft)
        },
    ).joinToString(", ")
