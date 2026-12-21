package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.design.components.ForwardEdits
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.util.rememberIsChangingConfigurations
import com.calypsan.listenup.client.presentation.error.localized
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_name_label
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.setValue

/**
 * The order's name while it is typed. It is saved when the reader is done with it, never per keystroke: when the field
 * is let go of ([commit]), on the way out ([finish]), and as the screen goes some other way ([commitOnLeaving]).
 *
 * @property text what the field shows.
 * @param settled the name the field last agreed with the order on: what it started from, or what it last sent.
 */
@Stable
internal class OrderNameDraft(
    val text: TextFieldState,
    private val settled: MutableState<String>,
    private val actions: ReadingOrderEditorActions,
) {
    private val typed: String get() = text.text.toString()

    /** Save what is typed, if it is news. A refused name shows under the field. */
    fun commit() {
        if (typed == settled.value) return
        settled.value = typed
        actions.onCommitName(typed)
    }

    /** The reader is done: save what is typed, then close, unless the name is refused. */
    fun finish() {
        settled.value = typed
        actions.onFinish(typed)
    }

    /** The screen is going without [finish]. The view model knows whether there is anything left to save. */
    fun commitOnLeaving() {
        actions.onCommitNameOnLeaving(typed)
    }

    /** The order is now called [saved], here or elsewhere. Anything typed since and not yet sent stays. */
    fun follow(saved: String) {
        if (text.text.toString() != settled.value) return
        settled.value = saved
        text.setTextAndPlaceCursorAtEnd(saved)
    }
}

/**
 * The draft of the order's name, started from [savedName]. It saves itself when the screen closes or the app goes to
 * the background, so that no way out loses what was typed: but not on a rotation, which brings the screen and the
 * text back, and not once the order has gone.
 */
@Composable
internal fun rememberOrderNameDraft(
    savedName: String,
    isGone: Boolean,
    actions: ReadingOrderEditorActions,
): OrderNameDraft {
    val text = rememberTextFieldState(savedName)
    val settled = rememberSaveable { mutableStateOf(savedName) }
    val draft = remember(text, settled, actions) { OrderNameDraft(text, settled, actions) }
    val isRotating = rememberIsChangingConfigurations()
    val hasGone by rememberUpdatedState(isGone)
    val lastSaved = rememberSaveable { mutableStateOf(savedName) }
    LaunchedEffect(savedName) {
        // Only a change: the screen coming back after a rotation brings the same name again.
        if (lastSaved.value != savedName) {
            lastSaved.value = savedName
            draft.follow(savedName)
        }
    }
    text.ForwardEdits { actions.onClearNameError() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!isRotating() && !hasGone) draft.commit() }
    DisposableEffect(draft) { onDispose { if (!isRotating() && !hasGone) draft.commitOnLeaving() } }
    return draft
}

/** The name field: saves on Done and on losing focus, and says under itself why a name was refused. */
@Composable
internal fun OrderNameField(
    draft: OrderNameDraft,
    error: AppError?,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    // Focus is lost as the screen goes too, which saves the name its own way: a save started here only after the
    // frame, when a screen that has gone has nothing left to start it, can't show an error on it.
    val afterFrame = rememberCoroutineScope()
    // The field says it has no focus as it appears too, as it does after a rotation: nothing was left, so nothing saves.
    var hadFocus by remember { mutableStateOf(false) }
    ListenUpTextField(
        state = draft.text,
        label = stringResource(Res.string.series_order_name_label),
        shape = OutlinedTextFieldDefaults.shape,
        isError = error != null,
        supportingText = error?.localized(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        onKeyboardAction = {
            draft.commit()
            focus.clearFocus()
        },
        modifier =
            modifier.fillMaxWidth().onFocusChanged { focusNow ->
                if (hadFocus && !focusNow.hasFocus) afterFrame.launch { draft.commit() }
                hadFocus = focusNow.hasFocus
            },
    )
}
