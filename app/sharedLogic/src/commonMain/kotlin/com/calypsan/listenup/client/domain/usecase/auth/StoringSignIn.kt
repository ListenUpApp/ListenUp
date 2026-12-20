package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * Runs [store], the part of a sign-in that writes to this device, and turns a secure-storage outage into a
 * failure the screen can show. Thrown on into a ViewModel's `launch`, it would end the app on Kotlin/Native.
 *
 * @param retryAnswer what the server would answer if the listener tried again. Where the request it just accepted
 *   can't be repeated, such as creating an account, that and not "try again" is what helps. Null where it can.
 */
internal suspend fun <T> storingSignIn(
    retryAnswer: AppError? = null,
    store: suspend () -> AppResult<T>,
): AppResult<T> =
    try {
        store()
    } catch (e: SecureStorageUnavailableException) {
        logger.warn(e) { "The server accepted, but this device couldn't store the result" }
        AppResult.Failure(retryAnswer ?: ErrorMapper.map(e))
    }
