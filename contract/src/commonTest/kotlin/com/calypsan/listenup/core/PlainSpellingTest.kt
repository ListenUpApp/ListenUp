package com.calypsan.listenup.core

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** What a character reads as once case and accents are set aside. */
class PlainSpellingTest :
    FunSpec({
        mapOf(
            'A' to "a",
            'É' to "e",
            'ł' to "l",
            'İ' to "i",
            'Æ' to "ae",
            'ß' to "ss",
            '\u0301' to "",
            '東' to "東",
            '-' to "-",
        ).forEach { [char, plain] ->
            test("U+${char.code.toString(16).padStart(4, '0')} reads as '$plain'") {
                char.plainSpelling() shouldBe plain
            }
        }
    })
