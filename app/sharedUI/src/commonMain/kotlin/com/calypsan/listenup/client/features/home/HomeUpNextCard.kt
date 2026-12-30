package com.calypsan.listenup.client.features.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.design.components.toCoverModel
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.features.library.BookCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.needsConnection
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.home_needs_connection
import listenup.composeapp.generated.resources.home_needs_connection_a11y
import listenup.composeapp.generated.resources.home_up_next_a11y
import listenup.composeapp.generated.resources.home_up_next_place
import org.jetbrains.compose.resources.stringResource

private val PlaceIcon = 14.dp

/**
 * The next book in a reading order the reader follows: "Up next · 8 of 12", its title and the order. A story of a book
 * goes by its own name, over the book it is from. It opens, selects and dims out of reach as every other Home card does.
 */
@Composable
internal fun HomeUpNextCard(
    card: UpNextCard,
    selection: HomeSelection,
    onOpenBook: (String) -> Unit,
    cardWidth: Dp?,
    connectivity: HomeConnectivity,
) {
    val blocked = card.needsConnection(connectivity)
    val story = card.part?.name
    val from = story?.let { fromBook(part = it, book = card.title) }
    val spokenName = listOfNotNull(story ?: card.title, from).joinToString(", ")
    val label = stringResource(Res.string.home_up_next_a11y, card.orderName, spokenName, card.number, card.total)
    BookCard(
        cover = card.toCoverModel(),
        onClick = { if (selection.isActive) selection.onToggle(card.bookId) else onOpenBook(card.bookId) },
        title = story ?: card.title,
        byline = from ?: card.orderName,
        coverCaption = { PlaceLabel(number = card.number, total = card.total) },
        isInSelectionMode = selection.isActive,
        isSelected = card.bookId in selection.selectedIds,
        onLongPress = { selection.onEnter(card.bookId) },
        cardWidth = cardWidth,
        accessibilityLabel =
            if (blocked) "$label, ${stringResource(Res.string.home_needs_connection_a11y)}" else label,
        unavailableReason = if (blocked) stringResource(Res.string.home_needs_connection) else null,
    )
}

/** "Up next · 8 of 12". Its corners are fixed, not fully round, so it can wrap at large text. */
@Composable
private fun PlaceLabel(
    number: Int,
    total: Int,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.padding(bottom = Spacing.xs),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ListenUpIcons.FormatListNumbered, contentDescription = null, modifier = Modifier.size(PlaceIcon))
            Text(
                text = stringResource(Res.string.home_up_next_place, number, total),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
