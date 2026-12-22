package com.calypsan.listenup.client.features.settings.search

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.settings.search.SettingId

/**
 * Whether Settings is being searched, and for what. Both are saved with the Settings entry, so a page opened from a
 * result, or Android closing the app in the background, leads back to the same results.
 */
@Stable
internal class SettingsSearchState(
    val text: TextFieldState,
    open: MutableState<Boolean>,
) {
    /** Whether the results have taken the place of the settings. */
    var isOpen by open
        private set

    /** Whether the field still has to take the keyboard: only when the listener opened it, not on the way back to it. */
    var wantsKeyboard by mutableStateOf(false)
        private set

    /** The setting on this page chosen last. */
    var landing by mutableStateOf<SettingLanding?>(null)
        private set

    fun open() {
        isOpen = true
        wantsKeyboard = true
    }

    fun keyboardTaken() {
        wantsKeyboard = false
    }

    /** Empties the field, with the search still open. */
    fun clear() = text.clearText()

    /** Ends the search. */
    fun close() {
        isOpen = false
        wantsKeyboard = false
        clear()
    }

    /** Ends the search at [setting], on this page. */
    fun landOn(setting: SettingId) {
        close()
        landing = SettingLanding.on(setting)
    }
}

@Composable
internal fun rememberSettingsSearchState(): SettingsSearchState {
    val text = rememberTextFieldState()
    val open = rememberSaveable { mutableStateOf(false) }
    return remember(text, open) { SettingsSearchState(text, open) }
}
