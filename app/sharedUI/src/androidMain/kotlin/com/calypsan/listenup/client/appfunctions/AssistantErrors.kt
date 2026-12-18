package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.result.AppResult

/**
 * What an assistant is told for this error: the one translation from ListenUp's typed errors to the exceptions an
 * assistant function may throw (anything else reaches the assistant as an unexplained failure).
 *
 * Something that isn't there is not found; a request ListenUp can't take as asked (a book held for review, a bad
 * value) is an invalid argument; a listener who must sign in again needs a permission the app has lost; anything
 * else is an app failure. The message is always the error's own, written for a person; its debug detail stays here.
 */
internal fun AppError.toAppFunctionException(): AppFunctionException =
    when (this) {
        is BookError.NotFound,
        is ShelfError.NotFound,
        -> AppFunctionElementNotFoundException(message)

        is BookError.HeldForReview,
        is BookError.InvalidInput,
        is ShelfError.InvalidName,
        -> AppFunctionInvalidArgumentException(message)

        is AuthError.SessionExpired,
        is AuthError.SessionNotFound,
        is AuthError.InvalidRefreshToken,
        is AuthError.ServerInstanceChanged,
        -> AppFunctionPermissionRequiredException(message)

        else -> AppFunctionAppUnknownException(message)
    }

/** This result's value, or its error thrown as what an assistant is told for it ([toAppFunctionException]). */
internal fun <T> AppResult<T>.valueForAssistant(): T =
    when (this) {
        is AppResult.Success -> data
        is AppResult.Failure -> throw error.toAppFunctionException()
    }
