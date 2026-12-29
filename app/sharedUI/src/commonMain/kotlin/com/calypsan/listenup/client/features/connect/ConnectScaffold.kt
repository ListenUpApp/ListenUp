package com.calypsan.listenup.client.features.connect

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.qr.QrImage
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.auth.components.AuthPitch
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.features.devicesignin.withBold
import com.calypsan.listenup.client.features.tv.ClearOfEdges
import com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_ADDRESS
import com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_URL
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.connect_setup_guide_elsewhere
import listenup.composeapp.generated.resources.connect_setup_guide_qr_a11y
import listenup.composeapp.generated.resources.connect_setup_guide_scan
import org.jetbrains.compose.resources.stringResource

/** How near an edge a remote's focus may come before the page moves: enough to bring the title back with Rescan. */
private val ScrollMargin = 160.dp

private val PlateWidth = 270.dp
private val PlateCorner = 24.dp

/** The code with its light margin, in whole pixels on a full HD television: 11 to a square, 37 squares across. */
private val CodeSize = 203.5.dp

/** What is written under the code, which stays on white whatever the theme. */
private val CodeInk = Color(0xFF1A1110)

/**
 * [AuthScaffold] for the screens that look for a server. A television can't open the setup guide, so its brand panel
 * says where to find it: in a sentence, or with a code to scan once the search has [foundNothing]. Neither is a stop
 * for the remote.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConnectScaffold(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    foundNothing: Boolean = false,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalDeviceContext.current.isLeanback) {
        AuthScaffold(title = title, modifier = modifier, subtitle = subtitle, onBack = onBack, content = content)
        return
    }
    val margin = with(LocalDensity.current) { ScrollMargin.toPx() }
    val type = MaterialTheme.typography
    // Small print one step larger, to be read from a sofa.
    MaterialTheme(
        typography =
            type.copy(labelMedium = type.labelLarge, bodySmall = type.bodyMedium, bodyMedium = type.bodyLarge),
    ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
            AuthScaffold(
                title = title,
                modifier = modifier,
                // There is nothing to choose from, and the room goes to what to do about that.
                subtitle = subtitle.takeUnless { foundNothing },
                onBack = onBack,
                panel = { if (foundNothing) SetupGuideCode() else SetupGuidePitch() },
                content = content,
            )
        }
    }
}

@Composable
private fun ColumnScope.SetupGuidePitch() {
    AuthPitch(
        detail = setupGuideElsewhere().withBold(SETUP_GUIDE_ADDRESS),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
}

/** Where the guide is, for a device that can't open it itself. */
@Composable
internal fun setupGuideElsewhere(): String =
    stringResource(Res.string.connect_setup_guide_elsewhere, SETUP_GUIDE_ADDRESS)

@Composable
private fun ColumnScope.SetupGuideCode() {
    val body = MaterialTheme.typography.bodyLarge
    Text(
        text = stringResource(Res.string.connect_setup_guide_scan),
        // Shrinks before the code beneath it would be cut off.
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = body.fontSize),
        style = body.copy(lineHeight = 1.5.em),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.weight(1f, fill = false).padding(top = 18.dp, bottom = 16.dp),
    )
    Column(
        modifier =
            Modifier
                .width(PlateWidth)
                .background(Color.White, RoundedCornerShape(PlateCorner))
                .padding(bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val description = stringResource(Res.string.connect_setup_guide_qr_a11y, SETUP_GUIDE_ADDRESS)
        QrImage(
            link = SETUP_GUIDE_URL,
            modifier = Modifier.size(CodeSize).semantics { contentDescription = description },
        )
        Text(
            text = SETUP_GUIDE_ADDRESS,
            style = body.copy(fontSize = 18.sp, lineHeight = 1.2.em, fontWeight = FontWeight.Bold),
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 18.sp),
            color = CodeInk,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Spacing.lg),
        )
    }
}
