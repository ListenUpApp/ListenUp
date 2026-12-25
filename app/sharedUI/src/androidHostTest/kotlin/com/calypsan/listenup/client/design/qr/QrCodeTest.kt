package com.calypsan.listenup.client.design.qr

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class QrCodeTest :
    FunSpec({
        // The expected squares are another encoder's, `qrencode -8 -l M`, for the same text. It chose mask 3.
        test("a link makes the same squares as another encoder makes") {
            val link =
                "https://link.example.com/signin#code=K7QF-2M9X&server=Home&at=https://home.example.com:8080" +
                    "&id=00000000-made-up-example-only-not-a-real-server"

            QrCode.of(link, masks = [3]).asText() shouldBe resource("/qr/level-m-142-bytes.txt")
        }

        test("a code is only as large as its text needs") {
            // What level M holds of bytes, from table 7 of the standard.
            mapOf(1 to 21, 14 to 21, 15 to 25, 122 to 45, 123 to 49, 180 to 53, 181 to 57, 213 to 57, 2331 to 177)
                .forEach { [bytes, size] -> QrCode.of("a".repeat(bytes)).size shouldBe size }
        }

        test("a text no code can hold is refused") {
            shouldThrow<IllegalArgumentException> { QrCode.of("a".repeat(2332)) }
        }
    })

private fun QrCode.asText(): String =
    (0 until size).joinToString("\n") { y ->
        (0 until size).joinToString("") { x -> if (isDark(x, y)) "1" else "0" }
    }

private fun resource(path: String): String = requireNotNull(QrCodeTest::class.java.getResource(path)).readText().trim()
