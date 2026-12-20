package com.calypsan.listenup.client.features.readingorder.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.presentation.readingorder.OrderDeletionUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_delete
import listenup.composeapp.generated.resources.series_order_delete_body_nobody
import listenup.composeapp.generated.resources.series_order_delete_body_one_person
import listenup.composeapp.generated.resources.series_order_delete_body_only_you
import listenup.composeapp.generated.resources.series_order_delete_body_people
import listenup.composeapp.generated.resources.series_order_delete_body_people_with_you
import listenup.composeapp.generated.resources.series_order_delete_body_unknown
import listenup.composeapp.generated.resources.series_order_delete_title
import listenup.composeapp.generated.resources.series_order_deleting
import org.jetbrains.compose.resources.stringResource

/**
 * Asks before deleting an order, saying who follows it and that they will stop. Once the reader says yes it stays,
 * its buttons off, until the order is gone.
 */
@Composable
internal fun DeleteOrderDialog(
    orderName: String,
    deletion: OrderDeletionUi,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ListenUpAlertDialog(
        onDismissRequest = { if (!deletion.isDeleting) onDismiss() },
        title = stringResource(Res.string.series_order_delete_title, orderName),
        icon = ListenUpIcons.Delete,
        confirmText =
            stringResource(if (deletion.isDeleting) Res.string.series_order_deleting else Res.string.common_delete),
        confirmColor = MaterialTheme.colorScheme.error,
        confirmEnabled = !deletion.isDeleting,
        onConfirm = onConfirm,
        dismissText = stringResource(Res.string.common_cancel),
        dismissEnabled = !deletion.isDeleting,
        onDismiss = onDismiss,
        focusDismissFirst = true,
    ) {
        Text(
            text = deletion.followers.consequence(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun OrderFollowersUi.consequence(): String =
    when (this) {
        // Not drawn while counting: the editor waits for the count before opening the dialog.
        is OrderFollowersUi.Counting,
        is OrderFollowersUi.Unknown,
        -> {
            stringResource(Res.string.series_order_delete_body_unknown)
        }

        is OrderFollowersUi.Nobody -> {
            stringResource(Res.string.series_order_delete_body_nobody)
        }

        is OrderFollowersUi.OnlyYou -> {
            stringResource(Res.string.series_order_delete_body_only_you)
        }

        is OrderFollowersUi.OnePerson -> {
            stringResource(Res.string.series_order_delete_body_one_person)
        }

        is OrderFollowersUi.People -> {
            stringResource(
                if (includesYou) {
                    Res.string.series_order_delete_body_people_with_you
                } else {
                    Res.string.series_order_delete_body_people
                },
                count,
            )
        }
    }
