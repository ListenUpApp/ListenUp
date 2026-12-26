package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatMap
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.UserRepository

/**
 * Signs this device in once somebody has approved its code on another one. From there on it is a sign-in like any
 * other: [LoginUseCase] with an approval in place of the password.
 */
internal class CollectDeviceSignInUseCase(
    private val deviceSignIn: DeviceSignInRepository,
    private val authSession: AuthSession,
    private val userRepository: UserRepository,
    private val beforeSignIn: suspend (incomingUserId: String) -> Unit,
) {
    suspend operator fun invoke(deviceSecret: String): AppResult<User> =
        deviceSignIn.collect(deviceSecret).flatMap { session ->
            storingSignIn {
                AppResult.Success(
                    keepSession(
                        session = session,
                        beforeSignIn = beforeSignIn,
                        userRepository = userRepository,
                        authSession = authSession,
                    ),
                )
            }
        }
}
