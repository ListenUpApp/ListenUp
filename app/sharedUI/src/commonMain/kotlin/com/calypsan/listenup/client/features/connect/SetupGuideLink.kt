package com.calypsan.listenup.client.features.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.devicesignin.withBold
import com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_ADDRESS
import com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_URL
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.connect_setup_guide_open
import listenup.composeapp.generated.resources.connect_setup_guide_question
import org.jetbrains.compose.resources.stringResource

/** The quiet way to the setup guide, under everything someone who has a server would use. */
@Composable
internal fun SetupGuideLine() {
    val haptics = LocalHaptics.current
    SetupGuideLink { open ->
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.connect_setup_guide_question),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    haptics.press()
                    open()
                },
            ) {
                Text(stringResource(Res.string.connect_setup_guide_open))
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Icon(
                    imageVector = ListenUpIcons.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        }
    }
}

/** The way to the setup guide as the one thing to do. */
@Composable
internal fun SetupGuideButton() {
    SetupGuideLink { open ->
        ListenUpButton(
            text = stringResource(Res.string.connect_setup_guide_open),
            onClick = open,
            leadingIcon = ListenUpIcons.OpenInNew,
        )
    }
}

/**
 * A [link] that opens the setup guide in the browser. Dedicated audio players often have none; there the link gives way
 * to the address, to be opened somewhere else.
 */
@Composable
private fun SetupGuideLink(link: @Composable (open: () -> Unit) -> Unit) {
    val uriHandler = LocalUriHandler.current
    var hasNoBrowser by rememberSaveable { mutableStateOf(false) }
    if (hasNoBrowser) {
        Text(
            text = setupGuideElsewhere().withBold(SETUP_GUIDE_ADDRESS),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    } else {
        link {
            try {
                uriHandler.openUri(SETUP_GUIDE_URL)
            } catch (_: IllegalArgumentException) {
                hasNoBrowser = true
            }
        }
    }
}
