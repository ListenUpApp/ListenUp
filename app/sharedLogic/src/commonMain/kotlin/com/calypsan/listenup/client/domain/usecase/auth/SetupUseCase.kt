package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.dto.auth.EMAIL_MAX
import com.calypsan.listenup.api.dto.auth.PASSWORD_MIN
import com.calypsan.listenup.api.dto.auth.RegisterRequest
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatMap
import com.calypsan.listenup.client.core.ValidationField
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession as AuthSessionStore
import com.calypsan.listenup.client.domain.repository.UserRepository

/**
 * Bootstrap the root user on a fresh server. Same orchestration shape as
 * [LoginUseCase]: validate inputs, call [AuthRepository.setup], persist
 * the returned session, save the user locally. Symmetric pre-flight
 * validation surfaces typed [ValidationError] values that the VM matches
 * against fields.
 */
open class SetupUseCase(
    private val authRepository: AuthRepository,
    private val authSession: AuthSessionStore,
    private val userRepository: UserRepository,
    private val deviceInfoProvider: DeviceInfoProvider,
    private val beforeSignIn: suspend (incomingUserId: String) -> Unit,
) {
    open suspend operator fun invoke(
        email: String,
        password: String,
        firstName: String,
        lastName: String,
    ): AppResult<User> {
        val trimmedEmail = email.trim()
        val trimmedFirstName = firstName.trim()
        val trimmedLastName = lastName.trim()
        validate(
            email = trimmedEmail,
            password = password,
            firstName = trimmedFirstName,
            lastName = trimmedLastName,
        )?.let { return it }

        val displayName = "$trimmedFirstName $trimmedLastName".trim()
        val request =
            RegisterRequest(
                email = trimmedEmail,
                password = password,
                displayName = displayName,
                deviceInfo = deviceInfoProvider.current(),
            )

        return authRepository
            .setup(request)
            .flatMap { session ->
                storingSignIn(AuthError.SetupAlreadyComplete()) {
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

    private fun validate(
        email: String,
        password: String,
        firstName: String,
        lastName: String,
    ): AppResult.Failure? =
        when {
            firstName.isBlank() -> {
                AppResult.Failure(ValidationError("First name is required", field = ValidationField.FIRST_NAME))
            }

            lastName.isBlank() -> {
                AppResult.Failure(ValidationError("Last name is required", field = ValidationField.LAST_NAME))
            }

            "$firstName $lastName".length > UpdateProfileRequest.MAX_DISPLAY_NAME -> {
                AppResult.Failure(ValidationError("Name is too long", field = ValidationField.FIRST_NAME))
            }

            !isValidEmail(email) -> {
                AppResult.Failure(ValidationError("Please enter a valid email address", field = ValidationField.EMAIL))
            }

            password.length < PASSWORD_MIN -> {
                AppResult.Failure(
                    ValidationError(
                        "Password must be at least $PASSWORD_MIN characters",
                        field = ValidationField.PASSWORD,
                    ),
                )
            }

            else -> {
                null
            }
        }

    private fun isValidEmail(email: String): Boolean {
        if (email.length > EMAIL_MAX) return false
        return EMAIL_REGEX.matches(email)
    }

    private companion object {
        val EMAIL_REGEX = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""")
    }
}
