package com.calypsan.listenup.client

import com.calypsan.listenup.api.result.AppResult
import io.kotest.assertions.withClue
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Type assertion that doesn't return a value.
 *
 * Use this instead of [shouldBeInstanceOf] when you only need to verify the type
 * without using the returned cast value. This avoids "Unused return value"
 * compiler warnings.
 *
 * @param T The expected type
 * @param value The value to check
 * @param message Optional assertion message
 */
inline fun <reified T : Any> checkIs(
    value: Any?,
    message: String? = null,
) {
    if (message != null) {
        withClue(message) { value.shouldBeInstanceOf<T>() }
    } else {
        value.shouldBeInstanceOf<T>()
    }
}

/**
 * The success value, failing the test with the typed error's code when the call did not succeed.
 *
 * Use it on a fixture write whose result the test does not otherwise read: an ignored
 * [AppResult.Failure] would leave the fixture silently broken and the test asserting on nothing.
 */
fun <T> AppResult<T>.shouldSucceed(): T =
    when (this) {
        is AppResult.Success -> data
        is AppResult.Failure -> throw AssertionError("expected success but failed with ${error.code}: ${error.message}")
    }
