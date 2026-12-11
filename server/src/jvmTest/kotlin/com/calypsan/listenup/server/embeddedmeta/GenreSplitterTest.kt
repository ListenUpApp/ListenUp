package com.calypsan.listenup.server.embeddedmeta

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class GenreSplitterTest :
    FunSpec({
        test("single genre passes through") {
            GenreSplitter.split("Fantasy") shouldBe ["Fantasy"]
        }
        test("splits on semicolons, slashes, and commas") {
            GenreSplitter.split("Sci-Fi; Fantasy") shouldBe ["Sci-Fi", "Fantasy"]
            GenreSplitter.split("Mystery / Thriller") shouldBe ["Mystery", "Thriller"]
            GenreSplitter.split("Horror, Suspense") shouldBe ["Horror", "Suspense"]
        }
        test("trims, drops blanks, and dedupes preserving order") {
            GenreSplitter.split("Fantasy;  ; Fantasy ; Epic") shouldBe ["Fantasy", "Epic"]
        }
        test("blank input yields empty list") {
            GenreSplitter.split("   ") shouldBe []
        }
        test("hyphenated genre is not split (hyphen is not a separator)") {
            GenreSplitter.split("Sci-Fi") shouldBe ["Sci-Fi"]
        }
        test("handles mixed separator types in one value") {
            GenreSplitter.split("Fantasy; Sci-Fi / Horror, Epic") shouldBe
                ["Fantasy", "Sci-Fi", "Horror", "Epic"]
        }
    })
