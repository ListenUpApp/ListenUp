package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.seriesdetail.JustLookingUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_follow
import listenup.composeapp.generated.resources.series_order_follow_a11y
import listenup.composeapp.generated.resources.series_order_just_looking
import listenup.composeapp.generated.resources.series_order_just_looking_following
import org.jetbrains.compose.resources.stringResource

/**
 * "Just looking. You follow Ultimate Read Order here.", with Follow: the page shows [orderName], which the reader
 * doesn't follow on it. When nobody chose an order here, it is only "Just looking."
 */
@Composable
internal fun JustLookingNote(
    look: JustLookingUi,
    orderName: String,
    onFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val followLabel = stringResource(Res.string.series_order_follow_a11y, orderName)
    val followedName = look.followed?.name(userMade = look.followedName)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text =
                if (followedName == null) {
                    stringResource(Res.string.series_order_just_looking)
                } else {
                    stringResource(Res.string.series_order_just_looking_following, followedName)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false).padding(start = Spacing.xs),
        )
        TextButton(
            onClick = {
                haptics.press()
                onFollow()
            },
            modifier = Modifier.semantics { contentDescription = followLabel },
        ) {
            Text(stringResource(Res.string.series_order_follow), modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/**
 * The series above whose choice the order the reader follows here is: during a look, the followed order's, not the one
 * shown. Null when the page chose itself, or nobody chose.
 */
internal fun SeriesOrderUi.followedInheritedFrom(): SeriesCrumb? {
    val look = justLooking ?: return inheritedFrom
    return look.followedInheritedFrom
}

/** The order the reader follows on the page, which is not the one it shows while they are just looking. */
internal fun SeriesOrderUi.followed(): SeriesOrderChoiceUi {
    val look = justLooking ?: return selected
    return look.followed ?: SeriesOrderChoiceUi.Series
}
