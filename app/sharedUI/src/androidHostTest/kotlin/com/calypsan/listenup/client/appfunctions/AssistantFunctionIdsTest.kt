package com.calypsan.listenup.client.appfunctions

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder

/**
 * [AssistantAccess] can only turn on the functions it is told about: a function added to
 * [ListenUpAppFunctionEntryPoint] but missing from [ASSISTANT_FUNCTION_IDS] would stay disabled for good. And what the
 * compiler generated is what the system indexes, so the declarations' shape is pinned here too.
 */
class AssistantFunctionIdsTest :
    FunSpec({
        val generated = `$ListenUpAppFunctionEntryPoint_AppFunctionInventory`().functionIdToMetadataMap

        test("the switch names every function the compiler generated, and nothing else") {
            ASSISTANT_FUNCTION_IDS shouldContainExactlyInAnyOrder generated.keys
        }

        test("every function is declared off, so none is reachable until the listener lets assistants in") {
            generated.values
                .filter { it.isEnabledByDefault }
                .map { it.id }
                .shouldBeEmpty()
        }

        test("a parameter that may be null is one an assistant may leave out") {
            generated.values
                .flatMap { function -> function.parameters.map { function.id to it } }
                .filter { [_, parameter] -> parameter.dataType.isNullable && parameter.isRequired }
                .map { [id, parameter] -> "$id(${parameter.name})" }
                .shouldBeEmpty()
        }
    })
