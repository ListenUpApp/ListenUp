package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionNotSupportedException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The one translation from ListenUp's typed errors to what an assistant is told. Robolectric, because an assistant
 * exception carries an Android `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantErrorsTest {
    @Test
    fun `an error the caller can do nothing about but report is told as an unknown app failure`() {
        val errors: List<AppError> =
            [TransportError.NetworkUnavailable(), PlaybackError.UnsupportedFormat(), SyncError.SyncFailed()]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionAppUnknownException>() }
    }

    @Test
    fun `something that isn't there is told as not found`() {
        val errors: List<AppError> = [BookError.NotFound(), ShelfError.NotFound(), PlaybackError.NoLongerAvailable()]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionElementNotFoundException>() }
    }

    @Test
    fun `a request ListenUp can't take as asked is told as an invalid argument`() {
        val errors: List<AppError> =
            [
                BookError.HeldForReview(),
                BookError.InvalidInput(),
                ShelfError.InvalidName(),
                ValidationError(message = "The speed must be from 0.5 to 3.0.", field = "speed"),
            ]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionInvalidArgumentException>() }
    }

    @Test
    fun `a command the player can't take right now is told as not supported`() {
        val errors: List<AppError> =
            [
                PlaybackError.NothingLoaded(),
                PlaybackError.NoChapters(),
                PlaybackError.NotStarted(),
                PlaybackError.BookFinished(),
                PlaybackError.StillStarting(),
            ]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionNotSupportedException>() }
    }

    @Test
    fun `a listener who has to sign in again is told so`() {
        val errors: List<AppError> =
            [
                AuthError.SessionExpired(),
                AuthError.SessionNotFound(),
                AuthError.InvalidRefreshToken(familyRevoked = false),
                AuthError.ServerInstanceChanged(),
            ]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionPermissionRequiredException>() }
    }

    @Test
    fun `a listener the server won't let do this is told the request was denied`() {
        val errors: List<AppError> = [ShelfError.Forbidden(), AuthError.PermissionDenied()]

        errors.forAll { it.toAppFunctionException().shouldBeInstanceOf<AppFunctionDeniedException>() }
    }

    @Test
    fun `a listener who hasn't let assistants in is told the request was denied, and how to allow it`() {
        val error = AuthError.AssistantAccessOff(debugInfo = "switch off")

        val told = error.toAppFunctionException().shouldBeInstanceOf<AppFunctionDeniedException>()
        told.errorMessage shouldBe "Assistants can't use ListenUp. Turn on Let assistants use ListenUp in Settings."
    }

    @Test
    fun `the assistant is told the error's own message, never its debug detail`() {
        val error = BookError.HeldForReview(debugInfo = "bookId=b1")

        error.toAppFunctionException().errorMessage shouldBe error.message
    }

    @Test
    fun `a success hands back its value`() {
        AppResult.Success(3).valueForAssistant() shouldBe 3
    }

    @Test
    fun `a failure is thrown as the assistant's exception for it`() {
        shouldThrow<AppFunctionElementNotFoundException> {
            AppResult.Failure(ShelfError.NotFound()).valueForAssistant()
        }
    }
}
