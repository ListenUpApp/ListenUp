package com.calypsan.listenup.client.data.profile

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.kotlincrypto.hash.sha2.SHA256

class ProfilePinHashTest :
    FunSpec({
        test("a record opens for its own PIN and no other") {
            val record = newPinRecord("4071")

            record.matches("4071") shouldBe true
            record.matches("4072") shouldBe false
            record.matches("") shouldBe false
        }

        test("the same PIN twice gives two different records") {
            val one = newPinRecord("4071")
            val other = newPinRecord("4071")

            one.salt shouldNotBe other.salt
            one.verifier shouldNotBe other.verifier
        }

        test("the server can check the key against the record, and the record doesn't contain it") {
            val record = newPinRecord("4071")
            val key = record.keyFor("4071")

            SHA256().digest(key.hexToByteArray()).toHexString() shouldBe record.verifier
            key shouldNotBe record.verifier
        }

        ["", "123", "12345", "12a4", "١٢٣٤"].forEach { notAPin ->
            test("'$notAPin' is not a PIN") {
                shouldThrow<IllegalArgumentException> { newPinRecord(notAPin) }
            }
        }
    })
