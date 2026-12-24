package com.calypsan.listenup.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * What Android keeps for as long as the process lives must not keep one profile's objects: after a switch it would go on
 * answering as the previous person. So a content provider, a messaging service, a worker factory and the assistant's
 * service ask `openProfileGraph()` at each use, and hold no `by inject()` and no `Lazy`.
 */
class ProcessLongHoldersAskTheOpenProfileRule :
    FunSpec({
        test("nothing the system keeps for the process keeps a profile's objects") {
            val holders = productionScope().files.filter { extendsHolder(stripComments(it.text)) }
            assertScopeNotEmpty(holders, expectedMin = 4, why = "one file for each kind of holder")
            val offenders = holders.filter { keepsWhatItAsksFor(stripComments(it.text)) }.map { it.path }
            withClue("Ask openProfileGraph() at each use instead:\n" + offenders.joinToString("\n")) {
                offenders.shouldBeEmpty()
            }
        }

        test("the rule tells keeping from asking") {
            extendsHolder("class A : ContentProvider() {") shouldBe true
            extendsHolder("class A :\n    FirebaseMessagingService(),\n    KoinComponent {") shouldBe true
            extendsHolder("class A(\n    val b: B,\n) : WorkerFactory() {") shouldBe true
            extendsHolder("class A : BroadcastReceiver() {") shouldBe false
            keepsWhatItAsksFor("private val a: A by inject()") shouldBe true
            keepsWhatItAsksFor("private val a: A by lazy { get() }") shouldBe true
            keepsWhatItAsksFor("private val a: Lazy<A>,") shouldBe true
            keepsWhatItAsksFor("private val a: A? get() = openProfileGraph()?.get()") shouldBe false
        }
    })

private val HOLDER = Regex("""[:,]\s*(ContentProvider|FirebaseMessagingService|WorkerFactory|AppFunctionService)\(\)""")
private val KEEPS = Regex("""by\s+(inject\b|lazy\b)|:\s*Lazy<""")

private fun extendsHolder(source: String): Boolean = HOLDER.containsMatchIn(source)

private fun keepsWhatItAsksFor(source: String): Boolean = KEEPS.containsMatchIn(source)
