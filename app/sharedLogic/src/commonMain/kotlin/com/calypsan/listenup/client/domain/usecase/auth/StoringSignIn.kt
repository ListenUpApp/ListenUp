package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.model.toDomain
import com.calypsan.listenup.client.domain.repository.AuthSession as AuthSessionStore
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * Runs [store], the part of a sign-in that writes to this device, and turns a secure-storage outage into a
 * failure the screen can show. Thrown on into a ViewModel's `launch`, it would end the app on Kotlin/Native.
 *
 * @param accountExists where the request the server just accepted can't be repeated, such as creating an account:
 *   what tells the listener where that account stands, since "try again" wouldn't help. Null where it can.
 */
internal suspend fun <T> storingSignIn(
    accountExists: AppError? = null,
    store: suspend () -> AppResult<T>,
): AppResult<T> =
    try {
        store()
    } catch (e: SecureStorageUnavailableException) {
        logger.warn(e) { "The server accepted, but this device couldn't store the result" }
        AppResult.Failure(accountExists ?: ErrorMapper.map(e))
    } catch (e: NotYourProfileException) {
        logger.info(e) { "Someone else's profile was left alone" }
        AppResult.Failure(AuthError.NotYourProfile())
    } catch (e: ServerUnclearException) {
        logger.info(e) { "The library here was left alone" }
        AppResult.Failure(accountExists ?: TransportError.NetworkUnavailable(debugInfo = e.message))
    }

/**
 * Makes [session] this device's own, in the one order that works. Run it inside [storingSignIn].
 *
 * Whoever owned the local copy must be gone ([beforeSignIn]) before this user is written into it. The user is saved
 * before the tokens, because [AuthSessionStore.saveAuthTokens] moves the app to signed in, and the startup check that
 * follows reads the current user at once: on an empty database it would send an admin to the shell instead of the
 * Create Library wizard.
 */
internal suspend fun keepSession(
    session: AuthSession,
    beforeSignIn: suspend (incomingUserId: String) -> Unit,
    userRepository: UserRepository,
    authSession: AuthSessionStore,
): User {
    beforeSignIn(session.user.id.value)
    val user = session.user.toDomain()
    userRepository.saveUser(user)
    authSession.saveAuthTokens(
        access = session.accessToken,
        refresh = session.refreshToken,
        sessionId = session.sessionId.value,
        userId = session.user.id.value,
    )
    return user
}
