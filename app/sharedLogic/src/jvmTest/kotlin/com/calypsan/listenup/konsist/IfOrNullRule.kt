package com.calypsan.listenup.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * A block that yields a value or null is written `ifOrNull(condition) { … }`, not with a three-line `else { null }`.
 *
 * Left alone: a one-line `if (a) b else null`, a chain with `else if`, and a block whose value is itself a lambda,
 * which would read as doubled braces.
 */
class IfOrNullRule :
    FunSpec({
        test("a block that may yield null is written with ifOrNull") {
            val files = productionScope().files.filterNot { file -> PLAIN_ANDROID_MODULES.any { it in file.path } }
            assertScopeNotEmpty(files, expectedMin = 1_500, why = "every production Kotlin file")
            val offenders = files.flatMap { file -> elseNullBlocks(file.text).map { "${file.path}: $it" } }
            withClue("Write these with ifOrNull:\n" + offenders.joinToString("\n")) {
                offenders.shouldBeEmpty()
            }
        }

        test("the rule names an else-null block, and leaves the forms ifOrNull does not improve") {
            val source =
                """
                val a =
                    if (
                        one && two
                    ) {
                        first()
                    } else {
                        null
                    }
                val b = if (one) first() else null
                val c =
                    if (one) {
                        { first() }
                    } else {
                        null
                    }
                val d =
                    if (one) {
                        first()
                    } else if (two) {
                        second()
                    } else {
                        null
                    }
                """.trimIndent()
            elseNullBlocks(source) shouldBe ["if ("]
        }
    })

/** The line that opens each `if` block in [source] whose only other branch is `null`. */
private fun elseNullBlocks(source: String): List<String> {
    val lines = stripComments(source).lines()
    return lines.indices.mapNotNull { index ->
        val closing = lines[index]
        val indent = closing.takeWhile { it == ' ' }
        val endsInNull =
            closing == "$indent} else {" &&
                lines.getOrNull(index + 1)?.trim() == "null" &&
                lines.getOrNull(index + 2)?.startsWith("$indent}") == true
        if (!endsInNull) return@mapNotNull null
        val block = lines.subList(0, index).takeLastWhile { !it.opensAt(indent) }
        val opening = lines[index - block.size - 1]
        val body =
            (listOf(opening) + block)
                .dropWhile { !it.endsWith("{") }
                .getOrNull(1)
                ?.trim()
                .orEmpty()
        opening.trim().takeIf { "if (" in it && !it.startsWith("}") && !body.startsWith("{") }
    }
}

/** Whether this line starts something at [indent] or further out: code there, and not the `) {` ending a header. */
private fun String.opensAt(indent: String): Boolean =
    isNotBlank() && !startsWith("$indent ") && !trimStart().startsWith(")")
