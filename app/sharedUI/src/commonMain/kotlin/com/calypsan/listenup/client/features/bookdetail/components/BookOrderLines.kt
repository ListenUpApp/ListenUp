package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_order_also_in
import listenup.composeapp.generated.resources.book_order_also_in_one
import listenup.composeapp.generated.resources.book_order_in
import listenup.composeapp.generated.resources.book_order_in_one
import listenup.composeapp.generated.resources.book_order_parts_more
import listenup.composeapp.generated.resources.book_order_parts_two
import listenup.composeapp.generated.resources.book_order_parts_in
import listenup.composeapp.generated.resources.book_order_place
import org.jetbrains.compose.resources.stringResource

private val LineMinHeight = 48.dp
private val LineIcon = 20.dp

/**
 * The reading orders that hold the book, under its series path: one line for each order the reader follows, "Book 4
 * of 12 in Ultimate Read Order", which opens the series page in that order, then one quiet line that counts the
 * [others] and opens the list of them. Draws nothing when no order holds the book.
 */
@Composable
internal fun BookOrderLines(
    lines: List<BookOrderLine>,
    others: List<BookOrderRow>,
    onSeriesClick: (seriesId: String) -> Unit,
    onOpenOthers: () -> Unit,
    centered: Boolean,
) {
    if (lines.isEmpty() && others.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        lines.forEach { line -> FollowedOrderLine(line, onClick = { onSeriesClick(line.seriesId) }) }
        if (others.isNotEmpty()) {
            OtherOrdersLine(count = others.size, isBelowFollowed = lines.isNotEmpty(), onClick = onOpenOthers)
        }
    }
}

/** A tonal button. Its corners are fixed, not fully round, so a name that wraps never runs into them. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FollowedOrderLine(
    line: BookOrderLine,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes =
            ButtonDefaults.shapes(
                shape = MaterialTheme.shapes.extraLarge,
                pressedShape = MaterialTheme.shapes.medium,
            ),
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
        modifier = Modifier.heightIn(min = LineMinHeight),
    ) {
        Icon(
            imageVector = ListenUpIcons.FormatListNumbered,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(LineIcon),
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = placeInOrder(line),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/**
 * "Book 4 of 12 in Ultimate Read Order", with the number and the order's name standing out; or, of an order that holds
 * parts of the book instead, their names: "The Ferry and Lucky Tom in Winter, in order".
 */
@Composable
private fun placeInOrder(line: BookOrderLine): AnnotatedString {
    val names = partNames(line.parts)
    val plain =
        if (names == null) {
            stringResource(Res.string.book_order_place, line.number, line.total, line.orderName)
        } else {
            stringResource(Res.string.book_order_parts_in, names, line.orderName)
        }
    val number = line.number.toString()
    val numberAt = plain.indexOf(number)
    val nameAt = plain.lastIndexOf(line.orderName)
    val numberStyle = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    return buildAnnotatedString {
        append(plain)
        if (names == null) addStyle(numberStyle, numberAt, numberAt + number.length)
        addStyle(
            SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic),
            nameAt,
            nameAt + line.orderName.length,
        )
    }
}

/** "The Ferry, Lucky Tom and 7 more": the [parts] of a book that an order holds, or null when it holds the book. */
@Composable
internal fun partNames(parts: List<String>): String? =
    when (parts.size) {
        0 -> null
        1 -> parts.first()
        2 -> stringResource(Res.string.book_order_parts_two, parts[0], parts[1])
        else -> stringResource(Res.string.book_order_parts_more, parts[0], parts[1], parts.size - 2)
    }

/** "Also in 2 reading orders" below a followed line, "In 2 reading orders" on its own. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OtherOrdersLine(
    count: Int,
    isBelowFollowed: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val label =
        when {
            isBelowFollowed && count == 1 -> stringResource(Res.string.book_order_also_in_one)
            isBelowFollowed -> stringResource(Res.string.book_order_also_in, count)
            count == 1 -> stringResource(Res.string.book_order_in_one)
            else -> stringResource(Res.string.book_order_in, count)
        }
    TextButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes =
            ButtonDefaults.shapes(
                shape = MaterialTheme.shapes.extraLarge,
                pressedShape = MaterialTheme.shapes.medium,
            ),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
        modifier = Modifier.heightIn(min = LineMinHeight),
    ) {
        Icon(ListenUpIcons.FormatListNumbered, contentDescription = null, modifier = Modifier.size(LineIcon))
        Spacer(Modifier.width(Spacing.sm))
        Text(text = label, modifier = Modifier.weight(1f, fill = false))
    }
}
