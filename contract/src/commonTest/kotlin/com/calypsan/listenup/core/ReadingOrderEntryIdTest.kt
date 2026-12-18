package com.calypsan.listenup.core

import com.calypsan.listenup.api.contractJson
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReadingOrderEntryIdTest :
    FunSpec({
        test("an entry id prints as its raw value, so it can never corrupt a column") {
            ReadingOrderEntryId("e-1").toString() shouldBe "e-1"
        }

        test("a blank id is refused") {
            shouldThrow<IllegalArgumentException> { ReadingOrderEntryId(" ") }
        }

        test("it serializes as a bare string") {
            contractJson.encodeToString(ReadingOrderEntryId.serializer(), ReadingOrderEntryId("e-1")) shouldBe "\"e-1\""
        }
    })
