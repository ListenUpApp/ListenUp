package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.design.theme.Spacing
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_tv_server
import org.jetbrains.compose.resources.stringResource

/*
 * What the screens of a shared room are built of: words on the left, one panel on the right, in sizes that read from a
 * sofa. The edges stay clear of what a television may cut off.
 */

internal val PanelWidth = 334.dp
internal val PanelHeight = 385.dp
internal val PanelCorner = 24.dp
internal val RoomEdges = PaddingValues(start = 58.dp, top = 28.dp, end = 68.dp, bottom = 28.dp)

/** Room under the panel for its hint, so that nothing moves when that comes and goes. */
private val ContentHeight = 423.dp

/** Dark whatever the device's setting: these are looked at in a living room, and the code must be the light in it. */
@Composable
internal fun RoomTheme(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    ListenUpTheme(darkTheme = true, dynamicColor = false) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
    }
}

/** [words] and, at the bottom of the same column, [buttons]; beside them a [panel]. */
@Composable
internal fun RoomColumns(
    modifier: Modifier = Modifier,
    words: @Composable ColumnScope.() -> Unit,
    buttons: @Composable () -> Unit,
    panel: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxSize().padding(RoomEdges),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).heightIn(min = ContentHeight),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(content = words)
            Row(
                modifier = Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { buttons() }
        }
        // What is written under the panel may grow past the words, with the text size, without moving the panel.
        Box(Modifier.height(ContentHeight).wrapContentHeight(Alignment.Top, unbounded = true)) { panel() }
    }
}

@Composable
internal fun RoomServer(
    name: String?,
    modifier: Modifier = Modifier,
) {
    if (name.isNullOrBlank()) return
    Row(
        modifier = modifier.heightIn(min = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ListenUpIcons.Dns, contentDescription = null, modifier = Modifier.size(19.dp))
        Text(
            stringResource(Res.string.device_sign_in_tv_server, name),
            style = roomText(size = 16.sp, line = 22.sp, weight = FontWeight.SemiBold),
        )
    }
}

@Composable
internal fun RoomTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = roomText(size = 38.sp, line = 46.sp, weight = FontWeight.Bold),
        modifier = modifier.padding(top = 20.dp).semantics { heading() },
    )
}

@Composable
internal fun RoomLead(text: String) {
    Text(text, style = roomText(size = 22.sp, line = 29.sp), modifier = Modifier.padding(top = 12.dp))
}

/** A panel with words in it, where the code would be. */
@Composable
internal fun RoomPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .size(PanelWidth, PanelHeight)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(PanelCorner))
                .padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** What a panel says when it has no code: an [icon], a few words, and perhaps why. */
@Composable
internal fun ColumnScope.PanelMessage(
    title: String,
    text: String? = null,
    icon: ImageVector? = null,
) {
    if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp))
    Text(title, style = roomText(24.sp, 30.sp, FontWeight.Bold), textAlign = TextAlign.Center)
    if (text != null) Text(text, style = roomText(17.sp, 23.sp), textAlign = TextAlign.Center)
}

@Composable
internal fun roomText(
    size: TextUnit,
    line: TextUnit,
    weight: FontWeight = FontWeight.Normal,
): TextStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = size, lineHeight = line, fontWeight = weight)

/** This text with each of [parts] in bold wherever it stands in it. */
internal fun String.withBold(vararg parts: String): AnnotatedString =
    buildAnnotatedString {
        append(this@withBold)
        for (part in parts) {
            val start = indexOf(part)
            if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + part.length)
        }
    }
