package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionNotSupportedException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult

/**
 * What an assistant is told for this error: the one translation from ListenUp's typed errors to the exceptions an
 * assistant function may throw (anything else reaches the assistant as an unexplained failure).
 *
 * Something that isn't there (or a loaded book that left the library) is not found; a request ListenUp can't take as
 * asked (a book held for review, a bad value) is an invalid argument; a command the player can't take right now
 * (nothing loaded, no chapters, a book not started or still starting, a finished book) is not supported; a listener
 * who must sign in again needs a permission the app has lost; one the server won't let do this, or who hasn't let
 * assistants in, is denied; anything else is an app failure. The message is always the error's own, written for a
 * person; its debug detail stays here.
 */
internal fun AppError.toAppFunctionException(): AppFunctionException =
    when (this) {
        is BookError.NotFound,
        is ShelfError.NotFound,
        is PlaybackError.NoLongerAvailable,
        -> AppFunctionElementNotFoundException(message)

        is BookError.HeldForReview,
        is BookError.InvalidInput,
        is ShelfError.InvalidName,
        is ValidationError,
        -> AppFunctionInvalidArgumentException(message)

        is PlaybackError.NothingLoaded,
        is PlaybackError.NoChapters,
        is PlaybackError.NotStarted,
        is PlaybackError.BookFinished,
        is PlaybackError.StillStarting,
        -> AppFunctionNotSupportedException(message)

        is AuthError.SessionExpired,
        is AuthError.SessionNotFound,
        is AuthError.InvalidRefreshToken,
        is AuthError.ServerInstanceChanged,
        is AuthError.NoProfileOpen,
        -> AppFunctionPermissionRequiredException(message)

        is ShelfError.Forbidden,
        is AuthError.PermissionDenied,
        is AuthError.AssistantAccessOff,
        is AuthError.NotYourProfile,
        -> AppFunctionDeniedException(message)

        else -> AppFunctionAppUnknownException(message)
    }

/** This result's value, or its error thrown as what an assistant is told for it ([toAppFunctionException]). */
internal fun <T> AppResult<T>.valueForAssistant(): T =
    when (this) {
        is AppResult.Success -> data
        is AppResult.Failure -> throw error.toAppFunctionException()
    }
