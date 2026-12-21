package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.presentation.seriesdetail.NewBooksNudgeUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_new_books
import listenup.composeapp.generated.resources.series_order_new_books_add
import listenup.composeapp.generated.resources.series_order_new_books_add_one
import listenup.composeapp.generated.resources.series_order_new_books_one
import org.jetbrains.compose.resources.stringResource

/**
 * Tells an order's maker that the series has books the order hasn't, and opens its editor. At a large font the button
 * goes under the sentence, which needs the width.
 */
@Composable
internal fun NewBooksNote(
    nudge: NewBooksNudgeUi,
    onEditOrder: (orderId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val card =
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.xs, bottom = Spacing.xs)
    if (isLargeFontScale()) {
        Column(card) {
            NoteText(nudge, Modifier.padding(end = Spacing.sm))
            AddThem(nudge, onEditOrder, Modifier.align(Alignment.End))
        }
    } else {
        Row(card, verticalAlignment = Alignment.CenterVertically) {
            NoteText(nudge, Modifier.weight(1f))
            AddThem(nudge, onEditOrder)
        }
    }
}

@Composable
private fun NoteText(
    nudge: NewBooksNudgeUi,
    modifier: Modifier = Modifier,
) {
    Text(
        text =
            if (nudge.count == 1) {
                stringResource(Res.string.series_order_new_books_one, nudge.seriesName)
            } else {
                stringResource(Res.string.series_order_new_books, nudge.count, nudge.seriesName)
            },
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.padding(vertical = Spacing.sm),
    )
}

@Composable
private fun AddThem(
    nudge: NewBooksNudgeUi,
    onEditOrder: (orderId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    TextButton(
        onClick = {
            haptics.press()
            onEditOrder(nudge.orderId)
        },
        modifier = modifier,
    ) {
        Text(
            stringResource(
                if (nudge.count == 1) {
                    Res.string.series_order_new_books_add_one
                } else {
                    Res.string.series_order_new_books_add
                },
            ),
        )
    }
}
