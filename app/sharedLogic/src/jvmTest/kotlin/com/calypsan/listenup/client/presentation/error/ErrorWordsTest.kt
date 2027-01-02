package com.calypsan.listenup.client.presentation.error

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.UnknownError
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import kotlin.reflect.KClass
import kotlin.reflect.full.createInstance
import kotlin.reflect.full.primaryConstructor

/** Nobody is shown an error's code: each has words, or gets the general sentence. */
class ErrorWordsTest :
    FunSpec({
        test("every error that needs no details is told in its own words, never by its code") {
            val errors =
                AppError::class.leaves().filter { type ->
                    type.primaryConstructor
                        ?.parameters
                        .orEmpty()
                        .all { it.isOptional }
                }
            errors.size shouldBeGreaterThan 100
            assertSoftly {
                for (error in errors.map { it.createInstance() }) {
                    withClue(error.code) {
                        errorWords(error.code) shouldBe error.message
                        error.message shouldNotContain error.code
                        error.message shouldEndWith "."
                    }
                }
            }
        }

        test("an edit somebody else's reading order refused says who can make it") {
            errorWords("READING_ORDER_FORBIDDEN") shouldBe ReadingOrderError.Forbidden().message
        }

        test("a code nobody knows, and an exception's name, get the general sentence") {
            for (code in ["A_CODE_FROM_2035", "SenderException", "AUTH_RATE_LIMITED", ""]) {
                errorWords(code) shouldBe UnknownError().message
            }
        }
    })

private fun <T : Any> KClass<out T>.leaves(): List<KClass<out T>> = if (isSealed) sealedSubclasses.flatMap { it.leaves() } else [this]
