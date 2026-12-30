package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.text.LayoutEnd
import com.calypsan.listenup.client.design.text.LayoutStart
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_ok
import listenup.composeapp.generated.resources.device_sign_in_row_admin
import listenup.composeapp.generated.resources.device_sign_in_row_connect
import listenup.composeapp.generated.resources.device_sign_in_row_option
import listenup.composeapp.generated.resources.server_support_ai_narration_admin
import listenup.composeapp.generated.resources.server_support_ai_narration_connect
import listenup.composeapp.generated.resources.server_support_ai_narration_option
import listenup.composeapp.generated.resources.server_support_book_parts_admin
import listenup.composeapp.generated.resources.server_support_book_parts_connect
import listenup.composeapp.generated.resources.server_support_book_parts_option
import listenup.composeapp.generated.resources.server_support_explain_admin
import listenup.composeapp.generated.resources.server_support_explain_connect
import listenup.composeapp.generated.resources.server_support_explain_connect_title
import listenup.composeapp.generated.resources.server_support_explain_member
import listenup.composeapp.generated.resources.server_support_explain_newer
import listenup.composeapp.generated.resources.server_support_explain_title
import listenup.composeapp.generated.resources.server_support_explain_version
import listenup.composeapp.generated.resources.server_support_learn_more
import listenup.composeapp.generated.resources.server_support_needs_connection
import listenup.composeapp.generated.resources.server_support_needs_newer
import listenup.composeapp.generated.resources.server_support_needs_version
import listenup.composeapp.generated.resources.server_support_outside_books_admin
import listenup.composeapp.generated.resources.server_support_outside_books_connect
import listenup.composeapp.generated.resources.server_support_outside_books_option
import listenup.composeapp.generated.resources.server_support_part_opening_admin
import listenup.composeapp.generated.resources.server_support_part_opening_connect
import listenup.composeapp.generated.resources.server_support_part_opening_option
import listenup.composeapp.generated.resources.server_support_titles_admin
import listenup.composeapp.generated.resources.server_support_titles_connect
import listenup.composeapp.generated.resources.server_support_titles_newer
import listenup.composeapp.generated.resources.server_support_titles_title
import listenup.composeapp.generated.resources.server_support_titles_version
import org.jetbrains.compose.resources.stringResource

/** The height Material gives anything that can be tapped. */
private val MIN_TOUCH_HEIGHT = 48.dp

/**
 * The one line under an option the connected server can't do yet, "Needs ListenUp server 0.9.21 or newer"; null
 * when it can.
 */
@Composable
fun FeatureAvailability.reason(): String? =
    when (this) {
        FeatureAvailability.Available -> {
            null
        }

        FeatureAvailability.ServerUnknown -> {
            stringResource(Res.string.server_support_needs_connection)
        }

        is FeatureAvailability.NeedsNewerServer -> {
            neededVersion?.let { stringResource(Res.string.server_support_needs_version, it) }
                ?: stringResource(Res.string.server_support_needs_newer)
        }
    }

/** What the explanation calls an option. */
sealed interface ExplainedName {
    /** By its own [label], as the screen shows it. */
    data class Label(
        val label: String,
    ) : ExplainedName

    /** The chapter editor's titles. Plural, so they have sentences of their own for a translation to follow. */
    data object PartAndBookTitles : ExplainedName

    /** Signing another device in with a code. Something to do, rather than something to use. */
    data object SigningInDevice : ExplainedName

    /** Marking a book as narrated by AI. Something to do, too. */
    data object MarkingAiNarration : ExplainedName

    /** Choosing by hand what becomes of the track that opens a part. Something to do as well. */
    data object MergingByHand : ExplainedName

    /** Adding part of a book to a reading order. */
    data object AddingBookParts : ExplainedName

    /** Adding books to a reading order that aren't in its series. */
    data object AddingOutsideBooks : ExplainedName
}

/**
 * Asks the server again what it supports, when the listener taps an option it couldn't do. An app root that forgets to
 * provide it fails on the first option that is grayed out, rather than leaving it gray for good.
 */
val LocalAskServerAgain = staticCompositionLocalOf<() -> Unit> { error("No LocalAskServerAgain provided") }

/** Hosts the explanation of the option its own label calls [name]. */
@Composable
fun ExplainedOption(
    name: String,
    availability: FeatureAvailability,
    content: @Composable (explain: (() -> Unit)?) -> Unit,
) {
    ExplainedOption(name = ExplainedName.Label(name), availability = availability, content = content)
}

/**
 * Hosts the explanation of an option the connected server may not support.
 *
 * [content] gets what a tap does while the option is unavailable, open the explanation, or null while the option works.
 * It is drawn at one place either way, so an option that comes alive while it is on screen keeps its place and its
 * focus. An explanation still open then closes: what it says is no longer true. Opening it also asks the server again,
 * so it can turn out to be out of date.
 */
@Composable
fun ExplainedOption(
    name: ExplainedName,
    availability: FeatureAvailability,
    content: @Composable (explain: (() -> Unit)?) -> Unit,
) {
    var isExplaining by rememberSaveable(availability.isAvailable) { mutableStateOf(false) }
    val askServerAgain = if (availability.isAvailable) null else LocalAskServerAgain.current
    content(
        askServerAgain?.let { ask ->
            {
                isExplaining = true
                ask()
            }
        },
    )
    if (isExplaining) {
        ServerSupportDialog(name = name, availability = availability, onDismiss = { isExplaining = false })
    }
}

/** Says why [name] can't be used on the connected server, and who can change that. Draws nothing when it can. */
@Composable
internal fun ServerSupportDialog(
    name: ExplainedName,
    availability: FeatureAvailability,
    onDismiss: () -> Unit,
) {
    val title: String
    val paragraphs: List<String>
    when (availability) {
        FeatureAvailability.Available -> {
            return
        }

        FeatureAvailability.ServerUnknown -> {
            title = stringResource(Res.string.server_support_explain_connect_title)
            paragraphs = [name.unknown()]
        }

        is FeatureAvailability.NeedsNewerServer -> {
            title = name.title()
            paragraphs = [availability.fact(name), availability.remedy(name)]
        }
    }
    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmText = stringResource(Res.string.common_ok),
        onConfirm = onDismiss,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            paragraphs.forEach { Text(it) }
        }
    }
}

/** At the start of a sentence it reads like any other option. */
@Composable
private fun signingInDeviceLabel() = ExplainedName.Label(stringResource(Res.string.device_sign_in_row_option))

/** The same, for marking a book as narrated by AI. */
@Composable
private fun markingAiNarrationLabel() =
    ExplainedName.Label(stringResource(Res.string.server_support_ai_narration_option))

/** The same, for merging a part's track by hand. */
@Composable
private fun mergingByHandLabel() = ExplainedName.Label(stringResource(Res.string.server_support_part_opening_option))

/** The same, for adding part of a book to a reading order. */
@Composable
private fun addingBookPartsLabel() = ExplainedName.Label(stringResource(Res.string.server_support_book_parts_option))

/** The same, for adding books from outside a reading order's series. */
@Composable
private fun addingOutsideBooksLabel() =
    ExplainedName.Label(stringResource(Res.string.server_support_outside_books_option))

/** "Bedtime needs a newer server" */
@Composable
private fun ExplainedName.title(): String =
    when (this) {
        is ExplainedName.Label -> stringResource(Res.string.server_support_explain_title, label)
        ExplainedName.PartAndBookTitles -> stringResource(Res.string.server_support_titles_title)
        ExplainedName.SigningInDevice -> signingInDeviceLabel().title()
        ExplainedName.MarkingAiNarration -> markingAiNarrationLabel().title()
        ExplainedName.MergingByHand -> mergingByHandLabel().title()
        ExplainedName.AddingBookParts -> addingBookPartsLabel().title()
        ExplainedName.AddingOutsideBooks -> addingOutsideBooksLabel().title()
    }

/** That the app can't tell yet whether the option works. */
@Composable
private fun ExplainedName.unknown(): String =
    when (this) {
        is ExplainedName.Label -> stringResource(Res.string.server_support_explain_connect, label)
        ExplainedName.PartAndBookTitles -> stringResource(Res.string.server_support_titles_connect)
        ExplainedName.SigningInDevice -> stringResource(Res.string.device_sign_in_row_connect)
        ExplainedName.MarkingAiNarration -> stringResource(Res.string.server_support_ai_narration_connect)
        ExplainedName.MergingByHand -> stringResource(Res.string.server_support_part_opening_connect)
        ExplainedName.AddingBookParts -> stringResource(Res.string.server_support_book_parts_connect)
        ExplainedName.AddingOutsideBooks -> stringResource(Res.string.server_support_outside_books_connect)
    }

/** "This server runs ListenUp 0.9.1. Bedtime needs 0.9.21 or newer." */
@Composable
private fun FeatureAvailability.NeedsNewerServer.fact(name: ExplainedName): String {
    val needed = neededVersion
    return when (name) {
        is ExplainedName.Label if needed != null -> {
            stringResource(Res.string.server_support_explain_version, serverVersion, name.label, needed)
        }

        is ExplainedName.Label -> {
            stringResource(Res.string.server_support_explain_newer, serverVersion, name.label)
        }

        ExplainedName.PartAndBookTitles if needed != null -> {
            stringResource(Res.string.server_support_titles_version, serverVersion, needed)
        }

        ExplainedName.PartAndBookTitles -> {
            stringResource(Res.string.server_support_titles_newer, serverVersion)
        }

        ExplainedName.SigningInDevice -> {
            fact(signingInDeviceLabel())
        }

        ExplainedName.MarkingAiNarration -> {
            fact(markingAiNarrationLabel())
        }

        ExplainedName.MergingByHand -> {
            fact(mergingByHandLabel())
        }

        ExplainedName.AddingBookParts -> {
            fact(addingBookPartsLabel())
        }

        ExplainedName.AddingOutsideBooks -> {
            fact(addingOutsideBooksLabel())
        }
    }
}

/** What to do about it: an admin can update the server, anyone else can ask. */
@Composable
private fun FeatureAvailability.NeedsNewerServer.remedy(name: ExplainedName): String =
    when {
        !isAdmin -> stringResource(Res.string.server_support_explain_member)
        name is ExplainedName.Label -> stringResource(Res.string.server_support_explain_admin, name.label)
        name == ExplainedName.SigningInDevice -> stringResource(Res.string.device_sign_in_row_admin)
        name == ExplainedName.MarkingAiNarration -> stringResource(Res.string.server_support_ai_narration_admin)
        name == ExplainedName.MergingByHand -> stringResource(Res.string.server_support_part_opening_admin)
        name == ExplainedName.AddingBookParts -> stringResource(Res.string.server_support_book_parts_admin)
        name == ExplainedName.AddingOutsideBooks -> stringResource(Res.string.server_support_outside_books_admin)
        else -> stringResource(Res.string.server_support_titles_admin)
    }

/**
 * A button or field the connected server can't do anything with yet: [control] as it is, disabled, and the reason
 * under it. Together they are one button that explains, for a finger and for TalkBack alike.
 *
 * @param name What the option is called, as its own label says it.
 * @param control The control, drawn disabled; it is only a picture here, so its own semantics are left out.
 * @param value The option's value, when the control shows one.
 * @param alignment The side of the screen the control sits at, which the reason under it, usually wider, keeps to.
 * @param explainedAs What the explanation calls the option, when its label is a command and reads oddly in a sentence.
 */
@Composable
fun UnavailableControl(
    name: String,
    availability: FeatureAvailability,
    modifier: Modifier = Modifier,
    value: String? = null,
    alignment: Alignment.Horizontal = Alignment.Start,
    explainedAs: String = name,
    control: @Composable () -> Unit,
) {
    val haptics = LocalHaptics.current
    ExplainedOption(name = explainedAs, availability = availability) { explain ->
        Column(
            modifier =
                modifier
                    .heightIn(min = MIN_TOUCH_HEIGHT)
                    .clickable(
                        enabled = explain != null,
                        onClickLabel = stringResource(Res.string.server_support_learn_more),
                        role = Role.Button,
                    ) {
                        haptics.press()
                        explain?.invoke()
                    },
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            horizontalAlignment = alignment,
        ) {
            Box(
                Modifier.clearAndSetSemantics {
                    text = AnnotatedString(name)
                    value?.let { stateDescription = it }
                },
            ) {
                control()
                // A disabled button swallows the tap it ignores, so nothing under the finger may be the control itself.
                Box(Modifier.matchParentSize().pointerInput(Unit) {})
            }
            UnavailableReason(
                availability = availability,
                textAlign = if (alignment == Alignment.End) TextAlign.LayoutEnd else TextAlign.LayoutStart,
            )
        }
    }
}

/** The one line that says why, under a grayed control. Draws nothing when the option works. */
@Composable
internal fun UnavailableReason(
    availability: FeatureAvailability,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.LayoutStart,
) {
    Text(
        text = availability.reason() ?: return,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = textAlign,
        modifier = modifier,
    )
}

/**
 * The reason as a menu item, right under the grayed items it belongs to: those can't be tapped, so this one explains
 * for them.
 *
 * @param onExplain Closes the menu and opens the explanation.
 */
@Composable
fun UnavailableReasonMenuItem(
    availability: FeatureAvailability,
    onExplain: () -> Unit,
) {
    val reason = availability.reason() ?: return
    val haptics = LocalHaptics.current
    DropdownMenuItem(
        text = { Text(reason) },
        leadingIcon = { Icon(ListenUpIcons.Info, contentDescription = null) },
        onClick = {
            haptics.press()
            onExplain()
        },
    )
}

/** The colours of a grayed field in [UnavailableControl]: the value and the outline fade, the label stays readable. */
@Composable
fun unavailableFieldColors(): TextFieldColors =
    OutlinedTextFieldDefaults.colors(disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant)
