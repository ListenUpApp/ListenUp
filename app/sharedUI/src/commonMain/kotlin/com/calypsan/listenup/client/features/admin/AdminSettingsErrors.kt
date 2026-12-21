package com.calypsan.listenup.client.features.admin

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.presentation.admin.AdminSettingsUiState

/**
 * The failure only this screen can tell the reader about: settings that didn't load. A change that failed is on the
 * error bus as well, and the app-wide snackbar shows it.
 */
internal fun AdminSettingsUiState.unreportedError(): AppError? = (this as? AdminSettingsUiState.Error)?.error
