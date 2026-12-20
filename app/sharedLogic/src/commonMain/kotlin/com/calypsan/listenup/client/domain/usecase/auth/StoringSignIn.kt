package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.core.SecureStorageUnavailableException

/**
 * Runs [store], the part of a sign-in that writes to this device, and turns a secure-storage outage into a
 * failure the screen can show. Thrown on into a ViewModel's `launch`, it would end the app on Kotlin/Native.
 */
internal inline fun <T> storingSignIn(store: () -> AppResult<T>): AppResult<T> =
    try {
        store()
    } catch (e: SecureStorageUnavailableException) {
        AppResult.Failure(ErrorMapper.map(e))
    }
