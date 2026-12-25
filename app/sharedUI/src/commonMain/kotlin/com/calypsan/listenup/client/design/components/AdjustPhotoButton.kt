package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.edit_adjust_photo
import org.jetbrains.compose.resources.stringResource

/**
 * "Adjust photo", under a photo that can be framed. While the server can't keep a frame it is grayed with the reason
 * under it, and a tap explains.
 *
 * @param availability Whether the server can keep how a photo is framed.
 * @param enabled Whether the button can be used now, apart from the server.
 */
@Composable
internal fun AdjustPhotoButton(
    onClick: () -> Unit,
    availability: FeatureAvailability,
    enabled: Boolean,
) {
    val label = stringResource(Res.string.edit_adjust_photo)
    val button: @Composable () -> Unit = {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled && availability.isAvailable,
            border = ButtonDefaults.outlinedButtonBorder(enabled = enabled),
        ) {
            Icon(ListenUpIcons.CropFilled, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(label)
        }
    }
    if (availability.isAvailable) {
        button()
    } else {
        UnavailableControl(name = label, availability = availability, control = button)
    }
}
