package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.DownloadFailureReason
import com.calypsan.listenup.client.features.bookdetail.DownloadSplitTrailingButton
import com.calypsan.listenup.client.features.bookdetail.DownloadLabelledButton
import com.calypsan.listenup.client.features.bookdetail.shortDownloadLabel
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_add_to_shelf
import listenup.composeapp.generated.resources.book_detail_listen_again
import listenup.composeapp.generated.resources.book_detail_play
import listenup.composeapp.generated.resources.book_detail_preparing
import listenup.composeapp.generated.resources.book_detail_resume
import listenup.composeapp.generated.resources.book_detail_unavailable_offline
import listenup.composeapp.generated.resources.downloads_cancel
import listenup.composeapp.generated.resources.downloads_reason_no_space
import listenup.composeapp.generated.resources.downloads_reason_server
import listenup.composeapp.generated.resources.book_download_status_downloading
import listenup.composeapp.generated.resources.book_download_status_failed
import listenup.composeapp.generated.resources.downloads_status_failed_plain
import listenup.composeapp.generated.resources.book_download_status_paused
import listenup.composeapp.generated.resources.downloads_status_queued
import listenup.composeapp.generated.resources.book_download_row_resumes_automatically
import listenup.composeapp.generated.resources.downloads_status_waiting_for_wifi
import org.jetbrains.compose.resources.stringResource

/**
 * Height of every button in the group: M3E size M (56 dp), the same Resume size as Home's hero, so the two screens
 * share one Resume. The rev 7 board drew 72 dp, which is not an M3E size.
 */
private val ActionHeight = 56.dp

/** Between the labelled buttons. */
private val GroupSpacing = 8.dp

/** What stands beside the label in one of them: its two edges, the icon and the gap after it, and a little to spare. */
private val BesideLabel = 24.dp * 2 + 24.dp + 8.dp + 2.dp

/**
 * Book Detail's action row. On a tablet ([labelled]) it is an M3E **standard** button group (spec A15, M3E addendum):
 * Resume filled and dominant, Download and Add to shelf labelled tonal buttons. On a phone, Resume and Download are
 * one **split pair** as main had before the redesign (Simon, 2026-10-11): M3E split-button halves with small inner
 * corners and a 2 dp seam, the download half its own action (no chevron, no menu), and Add to shelf a separate tonal
 * icon button beside it. A resting download has no caption under the row (Simon, 2026-10-11): its size is in its
 * accessible name and in Details. An active, held or failed one has the status line ([DownloadStatusRow], canvas
 * decision 1, 2026-11-21).
 */
@Suppress("LongParameterList")
@Composable
internal fun ListenActionGroup(
    primaryAction: PrimaryAction,
    isPreparing: Boolean,
    downloadStatus: BookDownloadStatus,
    isWaitingForWifi: Boolean,
    downloadSizeBytes: Long,
    supportsDownloads: Boolean,
    canDownload: Boolean,
    labelled: Boolean,
    onPrimaryClick: () -> Unit,
    onDownload: () -> Unit,
    onPauseDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onAddToShelf: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val download = downloadActionFor(downloadStatus, isWaitingForWifi, downloadSizeBytes)
    val actions =
        ListenActions(
            label = primaryLabelFor(primaryAction, isPreparing),
            primaryEnabled = isPrimaryEnabled(primaryAction),
            download = download.takeIf { supportsDownloads },
            downloadEnabled = canDownload || download.tap != DownloadTap.Start,
            onPrimary = {
                haptics.press()
                onPrimaryClick()
            },
            onDownloadTap = { tap ->
                when (tap) {
                    DownloadTap.Start -> onDownload()
                    DownloadTap.Pause -> onPauseDownload()
                    DownloadTap.Cancel -> onCancelDownload()
                    DownloadTap.Remove -> onRemoveDownload()
                }
            },
            onAddToShelf = onAddToShelf,
        )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (labelled) {
            TabletActionGroup(actions, Modifier)
        } else {
            PhoneActionRow(actions, Modifier)
        }
        actions.download?.statusLine?.let { line -> DownloadStatusRow(line, onCancel = onCancelDownload) }
    }
}

/**
 * The line under the action row while a download is active, held or failed (canvas decision 1): where it stands, in
 * the quiet body colour (the error colour once it failed), with Cancel whenever the button does something else. A
 * polite live region, so a screen reader hears "Waiting for Wi-Fi" without moving focus.
 */
@Composable
private fun DownloadStatusRow(
    line: DownloadStatusLine,
    onCancel: () -> Unit,
) {
    val failed = line is DownloadStatusLine.Failed
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = downloadStatusText(line),
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (line.offersCancel) {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.downloads_cancel)) }
        }
    }
}

/** The status line's words, from the approved canvas. */
@Composable
internal fun downloadStatusText(line: DownloadStatusLine): String =
    when (line) {
        is DownloadStatusLine.Downloading -> stringResource(Res.string.book_download_status_downloading, line.progress)
        DownloadStatusLine.Queued -> stringResource(Res.string.downloads_status_queued)
        DownloadStatusLine.WaitingForWifi -> stringResource(Res.string.downloads_status_waiting_for_wifi)
        DownloadStatusLine.Waiting -> stringResource(Res.string.book_download_row_resumes_automatically)
        is DownloadStatusLine.Paused -> stringResource(Res.string.book_download_status_paused, line.progress)
        is DownloadStatusLine.Failed -> downloadFailureText(line.reason)
    }

/** "Couldn’t download · not enough space on this device", or just "Couldn’t download" when no reason is known. */
@Composable
internal fun downloadFailureText(reason: DownloadFailureReason): String =
    when (reason) {
        DownloadFailureReason.NOT_ENOUGH_SPACE -> {
            stringResource(Res.string.book_download_status_failed, stringResource(Res.string.downloads_reason_no_space))
        }

        DownloadFailureReason.SERVER_STOPPED_ANSWERING -> {
            stringResource(Res.string.book_download_status_failed, stringResource(Res.string.downloads_reason_server))
        }

        DownloadFailureReason.UNKNOWN -> {
            stringResource(Res.string.downloads_status_failed_plain)
        }
    }

/** What both layouts draw: the primary's label and state, the download's (null where downloads are unsupported). */
private data class ListenActions(
    val label: PrimaryLabel,
    val primaryEnabled: Boolean,
    val download: DownloadAction?,
    val downloadEnabled: Boolean,
    val onPrimary: () -> Unit,
    val onDownloadTap: (DownloadTap) -> Unit,
    val onAddToShelf: () -> Unit,
)

/** Phone: Resume and Download joined as a split pair, Add to shelf apart. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhoneActionRow(
    actions: ListenActions,
    modifier: Modifier,
) {
    val shelfName = stringResource(Res.string.book_detail_add_to_shelf)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val download = actions.download
        if (download != null) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(SplitButtonDefaults.Spacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SplitButtonDefaults.LeadingButton(
                    onClick = actions.onPrimary,
                    enabled = actions.primaryEnabled,
                    shapes = SplitButtonDefaults.leadingButtonShapesFor(ActionHeight),
                    contentPadding = SplitButtonDefaults.leadingButtonContentPaddingFor(ActionHeight),
                    modifier = Modifier.weight(1f).height(ActionHeight),
                ) { PrimaryContent(actions.label) }
                DownloadSplitTrailingButton(
                    action = download,
                    enabled = actions.downloadEnabled,
                    onTap = actions.onDownloadTap,
                    size = ActionHeight,
                )
            }
        } else {
            Button(
                onClick = actions.onPrimary,
                enabled = actions.primaryEnabled,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f).heightIn(min = ActionHeight),
            ) { PrimaryContent(actions.label) }
        }
        FilledTonalIconButton(
            onClick = actions.onAddToShelf,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(ActionHeight).semantics { contentDescription = shelfName },
        ) { Icon(ListenUpIcons.PlaylistAdd, contentDescription = null) }
    }
}

/**
 * Tablet: an M3E standard button group on one row, every segment labelled. Download and Add to shelf take their own
 * width so their labels are never cut short; Resume takes the rest. A downloaded book's segment reads "Remove" so the
 * row still fits. Where the labels are too long for one row, as at large text, Resume has a row of its own.
 */
@Composable
private fun TabletActionGroup(
    actions: ListenActions,
    modifier: Modifier,
) {
    val needed = widthOfOneRow(actions)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // A ButtonGroup crashes when its buttons don't fit in one row.
        if (needed <= maxWidth) TabletButtonGroup(actions) else WrappedButtons(actions)
    }
}

/** The width that the labelled buttons take side by side, with every label whole. */
@Composable
private fun widthOfOneRow(actions: ListenActions): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelLarge
    val labels =
        listOfNotNull(
            primaryText(actions.label) to primaryTextStyle(),
            actions.download?.let { shortDownloadLabel(it.kind) to labelStyle },
            stringResource(Res.string.book_detail_add_to_shelf) to labelStyle,
        )
    val words =
        labels.sumOf { [label, style] ->
            measurer.measure(text = label, style = style, maxLines = 1, softWrap = false).size.width
        }
    return with(density) { words.toDp() } + BesideLabel * labels.size + GroupSpacing * (labels.size - 1)
}

@Composable
private fun WrappedButtons(actions: ListenActions) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(GroupSpacing),
        verticalArrangement = Arrangement.spacedBy(GroupSpacing),
        modifier = Modifier.fillMaxWidth(),
    ) {
        PrimaryButton(actions, Modifier.fillMaxWidth(), maxLines = 2)
        LabelledDownloadButton(actions)
        LabelledShelfButton(actions)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TabletButtonGroup(actions: ListenActions) {
    val resumeSource = remember { MutableInteractionSource() }
    val downloadSource = remember { MutableInteractionSource() }
    val shelfSource = remember { MutableInteractionSource() }
    ButtonGroup(
        overflowIndicator = {},
        horizontalArrangement = Arrangement.spacedBy(GroupSpacing),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        customItem(
            buttonGroupContent = {
                PrimaryButton(actions, Modifier.weight(1f).animateWidth(resumeSource), resumeSource)
            },
            menuContent = {},
        )
        if (actions.download != null) {
            customItem(
                buttonGroupContent = {
                    LabelledDownloadButton(actions, Modifier.animateWidth(downloadSource), downloadSource)
                },
                menuContent = {},
            )
        }
        customItem(
            buttonGroupContent = {
                LabelledShelfButton(actions, Modifier.animateWidth(shelfSource), shelfSource)
            },
            menuContent = {},
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrimaryButton(
    actions: ListenActions,
    modifier: Modifier = Modifier,
    interactions: MutableInteractionSource? = null,
    maxLines: Int = 1,
) {
    Button(
        onClick = actions.onPrimary,
        enabled = actions.primaryEnabled,
        shapes = ButtonDefaults.shapes(),
        interactionSource = interactions,
        modifier = modifier.heightIn(min = ActionHeight),
    ) { PrimaryContent(actions.label, maxLines) }
}

/** Nothing where downloads are unsupported. */
@Composable
private fun LabelledDownloadButton(
    actions: ListenActions,
    modifier: Modifier = Modifier,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val download = actions.download ?: return
    DownloadLabelledButton(
        action = download,
        enabled = actions.downloadEnabled,
        onTap = actions.onDownloadTap,
        minHeight = ActionHeight,
        interactionSource = interactions,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LabelledShelfButton(
    actions: ListenActions,
    modifier: Modifier = Modifier,
    interactions: MutableInteractionSource? = null,
) {
    FilledTonalButton(
        onClick = actions.onAddToShelf,
        shapes = ButtonDefaults.shapes(),
        interactionSource = interactions,
        modifier = modifier.heightIn(min = ActionHeight),
    ) {
        Icon(ListenUpIcons.PlaylistAdd, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.book_detail_add_to_shelf), maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrimaryContent(
    label: PrimaryLabel,
    maxLines: Int = 1,
) {
    when (label) {
        // M3E's contained wait indicator, the audit's replacement for an indeterminate circular spinner.
        PrimaryLabel.Preparing -> {
            LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
        }

        PrimaryLabel.UnavailableOffline -> {
            Icon(ListenUpIcons.CloudOff, contentDescription = null, modifier = Modifier.size(24.dp))
        }

        PrimaryLabel.Play, PrimaryLabel.Resume, PrimaryLabel.ListenAgain -> {
            Icon(ListenUpIcons.PlayArrowFilled, contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
    Spacer(Modifier.width(8.dp))
    // The Button merges its children into one accessible node and the icon is decorative, so this Text is the
    // whole announced name: "Preparing…" replaces "Resume" so a screen reader never says Resume while it loads.
    Text(text = primaryText(label), style = primaryTextStyle(), maxLines = maxLines, textAlign = TextAlign.Center)
}

@Composable
private fun primaryTextStyle(): TextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)

@Composable
private fun primaryText(label: PrimaryLabel): String =
    stringResource(
        when (label) {
            PrimaryLabel.Play -> Res.string.book_detail_play
            PrimaryLabel.Resume -> Res.string.book_detail_resume
            PrimaryLabel.ListenAgain -> Res.string.book_detail_listen_again
            PrimaryLabel.UnavailableOffline -> Res.string.book_detail_unavailable_offline
            PrimaryLabel.Preparing -> Res.string.book_detail_preparing
        },
    )
