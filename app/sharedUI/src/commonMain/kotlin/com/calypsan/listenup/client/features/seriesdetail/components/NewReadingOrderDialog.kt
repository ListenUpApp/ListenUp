package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.calypsan.listenup.client.design.components.ForwardEdits
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.error.localized
import com.calypsan.listenup.client.presentation.seriesdetail.NewOrderUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_create
import listenup.composeapp.generated.resources.series_order_name_label
import listenup.composeapp.generated.resources.series_order_new
import listenup.composeapp.generated.resources.series_order_new_note
import listenup.composeapp.generated.resources.series_order_new_note_flat
import org.jetbrains.compose.resources.stringResource

/**
 * Names a new reading order for [seriesName]. The order is made at once, and its editor opens; a refused name stays
 * here with the reason under it.
 */
@Composable
internal fun NewReadingOrderDialog(
    state: NewOrderUi,
    seriesName: String,
    hasSubSeries: Boolean,
    onCreate: (name: String) -> Unit,
    onNameEdited: () -> Unit,
    onDismiss: () -> Unit,
) {
    val name = rememberTextFieldState()
    name.ForwardEdits { onNameEdited() }
    val canCreate = name.text.isNotBlank() && !state.isCreating
    val create = { onCreate(name.text.toString()) }
    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.series_order_new),
        confirmText = stringResource(Res.string.common_create),
        onConfirm = create,
        confirmEnabled = canCreate,
        confirmBusy = state.isCreating,
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismiss,
        dismissEnabled = !state.isCreating,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ListenUpTextField(
                state = name,
                label = stringResource(Res.string.series_order_name_label),
                shape = OutlinedTextFieldDefaults.shape,
                isError = state.nameError != null,
                supportingText = state.nameError?.localized(),
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                onKeyboardAction = { if (canCreate) create() },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text =
                    stringResource(
                        if (hasSubSeries) Res.string.series_order_new_note else Res.string.series_order_new_note_flat,
                        seriesName,
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
