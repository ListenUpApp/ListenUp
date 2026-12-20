package com.calypsan.listenup.domain.readingorder

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly

/** How a request that names some of an order's entries rearranges all of them. Entries `h…` are never named. */
class ReadingOrderArrangementTest :
    FunSpec({
        [
            Arranged("nothing asked for", "a h1 b", "", "a h1 b"),
            Arranged("an empty order", "", "x", ""),
            Arranged("every entry named", "a b c", "c a b", "c a b"),
            Arranged("strangers and repeats are ignored", "a b c", "c x c a", "c a b"),
            Arranged("only strangers", "a b", "x y", "a b"),
            Arranged("an unnamed entry goes with the one it follows", "a h1 b c", "c b a", "c b a h1"),
            Arranged("a run stays together, in order", "a h1 h2 b", "b a", "b a h1 h2"),
            Arranged("unnamed entries at the front stay there", "h1 h2 a b", "b a", "h1 h2 b a"),
            Arranged("at the front, between and at the end", "h1 a h2 b h3", "b a", "h1 b h3 a h2"),
            Arranged("the sequence it already has", "h1 a h2 b h3", "a b", "h1 a h2 b h3"),
            Arranged("a book put back, from the end to behind b", "a h1 b h2 d c", "a b c d", "a h1 b h2 c d"),
        ].forEach { case ->
            test(case.name) {
                ReadingOrderArrangement.arrange(case.current.ids(), case.requested.ids()) shouldContainExactly
                    case.expected.ids()
            }
        }
    })

private data class Arranged(
    val name: String,
    val current: String,
    val requested: String,
    val expected: String,
)

private fun String.ids(): List<String> = split(" ").filter { it.isNotEmpty() }
