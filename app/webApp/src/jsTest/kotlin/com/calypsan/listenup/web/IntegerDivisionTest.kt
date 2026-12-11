package com.calypsan.listenup.web

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec

/**
 * JavaScript divides by zero without complaint, so shared code that throws on the JVM would carry on with a wrong
 * number in the browser. The compiler's division check makes both fail alike.
 */
class IntegerDivisionTest :
    FunSpec({
        test("dividing an integer by zero throws") {
            val none = emptyArray<Int>().size
            shouldThrow<ArithmeticException> { 1 / none }
            shouldThrow<ArithmeticException> { 1 % none }
            shouldThrow<ArithmeticException> { 1L / none }
        }
    })
