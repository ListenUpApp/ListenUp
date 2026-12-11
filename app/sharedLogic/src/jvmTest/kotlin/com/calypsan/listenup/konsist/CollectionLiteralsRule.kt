package com.calypsan.listenup.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * A list is written as a literal: `[a, b]` and `[]`, not `listOf(a, b)` and `emptyList()`.
 *
 * The call forms stay where the literal does not compile: an operand of `+` or `-`, which cannot tell
 * adding a list from adding an element, and a spread (`listOf(*names)`). A call with a type argument
 * (`listOf<Book>()`) is left alone too, since it says something the literal cannot.
 */
class CollectionLiteralsRule :
    FunSpec({
        test("a list is written as a literal") {
            val files = productionScope().files.filterNot { file -> PLAIN_ANDROID_MODULES.any { it in file.path } }
            assertScopeNotEmpty(files, expectedMin = 1_500, why = "every production Kotlin file")
            val offenders =
                files.flatMap { file -> listCallLines(file.text).map { "${file.path}: $it" } }
            withClue("Write these as collection literals:\n" + offenders.joinToString("\n")) {
                offenders.shouldBeEmpty()
            }
        }

        test("the rule names a list call, and leaves the forms a literal cannot replace") {
            val source =
                """
                val a = listOf(1, 2)
                val b = x ?: emptyList()
                val c = a + listOf(3)
                val d = a + if (more) listOf(3) else emptyList()
                val e = listOf(*names)
                val f = listOf<Int>()
                val g = [1, 2]
                val h = a + // the rest
                    listOf(3)
                // listOf(1)
                """.trimIndent()
            listCallLines(source) shouldBe ["val a = listOf(1, 2)", "val b = x ?: emptyList()"]
        }
    })

/** Android app and test-tool modules compiled without the project's Kotlin flags and opt-ins, so its newest syntax does not compile there. */
internal val PLAIN_ANDROID_MODULES = ["/app/androidApp/", "/app/baselineprofile/", "/app/storeshots/"]

private val LIST_CALL = Regex("""(?<![\w.:"])(?:listOf\((?!\s*\*)|emptyList\()""")

/** What comes before a call that is an operand of `+` or `-`, directly or as a branch of an `if`. */
private val OPERAND =
    Regex("""[+\-]=?\s*(?:if\s*\((?:[^{}\n])*\)\s*\{?\s*(?:\w+\([^{}]*\)\s*}?\s*else\s*\{?\s*)?)?$""")

/** Each line of [source] that calls `listOf` or `emptyList` where a literal would do, trimmed. */
private fun listCallLines(source: String): List<String> {
    val code = stripComments(source)
    return LIST_CALL
        .findAll(code)
        .filterNot { OPERAND.containsMatchIn(code.substring(0, it.range.first).takeLast(OPERAND_WINDOW)) }
        .map { call ->
            code.substring(0, call.range.first).substringAfterLast('\n').let { start ->
                (start + code.substring(call.range.first).substringBefore('\n')).trim()
            }
        }.toList()
}

/** Far enough back to see the start of an `if` whose second branch is the call. */
private const val OPERAND_WINDOW = 400
