package com.calypsan.listenup.domain.readingorder

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReadingOrderPartNameTest :
    FunSpec({
        test("a name is trimmed") {
            ReadingOrderPartName.validate("  Glass Harbour ") shouldBe "Glass Harbour"
        }

        test("a blank name is none") {
            ReadingOrderPartName.validate("  ") shouldBe null
        }

        test("a name may be as long as the limit after trimming, and no longer") {
            val longest = "x".repeat(ReadingOrderPartName.MAX_LENGTH)
            ReadingOrderPartName.validate(" $longest ") shouldBe longest
            ReadingOrderPartName.validate(longest + "x") shouldBe null
        }
    })
