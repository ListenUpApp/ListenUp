package com.calypsan.listenup.client.data.profile

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class Pbkdf2Test :
    FunSpec({
        // Published vectors for PBKDF2-HMAC-SHA256: RFC 7914 section 11 (its first 32 bytes), and the RFC 6070 inputs.
        test("matches the published answers") {
            hashed("passwd", "salt", 1) shouldBe "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
            hashed("Password", "NaCl", 80_000) shouldBe
                "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56"
            hashed("password", "salt", 2) shouldBe "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"
            hashed("password", "salt", 4096) shouldBe "c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a"
        }
    })

private fun hashed(
    password: String,
    salt: String,
    iterations: Int,
): String = pbkdf2HmacSha256(password.encodeToByteArray(), salt.encodeToByteArray(), iterations).toHexString()
