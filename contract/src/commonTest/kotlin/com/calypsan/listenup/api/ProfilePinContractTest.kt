package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.profile.PinProof
import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private val record = PinRecord(salt = "0f".repeat(16), iterations = 50_000, verifier = "a1".repeat(32))

class ProfilePinContractTest :
    FunSpec({
        [PinProof.AccountPassword("a password"), PinProof.CurrentPin("b2".repeat(32))].forEach { proof ->
            test("a request proven by ${proof::class.simpleName.orEmpty()} survives the wire") {
                val request = SetPinRequest(pin = record, proof = proof)
                val wire = contractJson.encodeToString(SetPinRequest.serializer(), request)

                contractJson.decodeFromString(SetPinRequest.serializer(), wire) shouldBe request
            }
        }

        test("a record that isn't well formed, or would hang a device, is refused") {
            shouldThrow<IllegalArgumentException> { record.copy(salt = "0f") }
            shouldThrow<IllegalArgumentException> { record.copy(verifier = "Z".repeat(64)) }
            shouldThrow<IllegalArgumentException> { record.copy(iterations = 1) }
            shouldThrow<IllegalArgumentException> { record.copy(iterations = Int.MAX_VALUE) }
            shouldThrow<IllegalArgumentException> { PinProof.CurrentPin("1234") }
        }
    })
