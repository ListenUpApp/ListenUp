package com.calypsan.listenup.client.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.launch

/**
 * Saves a choice made on screen. This device's storage can refuse (a full disk, a Keystore outage): the listener then
 * hears of it through [errorBus], and [onRefused] puts back what the screen showed before.
 */
internal fun ViewModel.savePreference(
    errorBus: ErrorBus,
    onRefused: () -> Unit = {},
    save: suspend () -> Unit,
) {
    val _ =
        viewModelScope.launch {
            suspendRunCatching { save() }.onFailure { error ->
                onRefused()
                errorBus.emit(error)
            }
        }
}
