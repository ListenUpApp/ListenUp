package com.calypsan.listenup.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * No `companion { … }` blocks: Konsist reports nothing declared inside one, so code there escapes every
 * architecture rule. Companion extensions (`companion val Type.Name`) are fine, since Konsist sees those.
 * Delete this rule once Konsist reads companion blocks.
 */
class NoCompanionBlocksRule :
    FunSpec({
        test("no class declares a companion block") {
            val files = productionScope().files
            assertScopeNotEmpty(files, expectedMin = 1_500, why = "every production Kotlin file")
            val offenders = files.filter { declaresCompanionBlock(it.text) }.map { it.path }
            withClue("Use a companion object, or a companion extension:\n" + offenders.joinToString("\n")) {
                offenders.shouldBeEmpty()
            }
        }

        test("the rule tells a companion block from the other companions") {
            declaresCompanionBlock("    companion {") shouldBe true
            declaresCompanionBlock("    companion\n    {") shouldBe true
            declaresCompanionBlock("    companion object {") shouldBe false
            declaresCompanionBlock("companion val A.Zero: Int get() = 0") shouldBe false
            declaresCompanionBlock("// companion { }") shouldBe false
        }
    })

private val COMPANION_BLOCK = Regex("""^\s*companion\s*\{""", RegexOption.MULTILINE)

private fun declaresCompanionBlock(source: String): Boolean = COMPANION_BLOCK.containsMatchIn(stripComments(source))
