package com.calypsan.listenup.client.profile

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class PerProfileTest :
    FunSpec({
        test("a value is made once, at its first use") {
            val made = mutableListOf<String>()
            val holder = Holder { "anna".also { made += it } }

            made shouldContainExactly []
            holder.name shouldBe "anna"
            holder.name shouldBe "anna"
            made shouldContainExactly ["anna"]
        }

        test("after letting go, the next use makes it again, and so do the values built on it") {
            var open = "anna"
            val holder = Holder { open }
            holder.greeting shouldBe "Hello anna"

            open = "ben"
            holder.greeting shouldBe "Hello anna"
            holder.profile.letGo()

            holder.greeting shouldBe "Hello ben"
        }
    })

private class Holder(
    whoIsOpen: () -> String,
) {
    val profile = PerProfile()
    val name: String by profile.held { whoIsOpen() }
    val greeting: String by profile.held { "Hello $name" }
}
