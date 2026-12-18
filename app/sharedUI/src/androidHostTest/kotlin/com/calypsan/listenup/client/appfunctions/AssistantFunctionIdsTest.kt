package com.calypsan.listenup.client.appfunctions

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder

/**
 * [AssistantAccess] can only turn on the functions it is told about: a function added to
 * [ListenUpAppFunctionEntryPoint] but missing from [ASSISTANT_FUNCTION_IDS] would stay disabled for good.
 */
class AssistantFunctionIdsTest :
    FunSpec({
        test("the switch names every function the compiler generated, and nothing else") {
            val generated = `$ListenUpAppFunctionEntryPoint_AppFunctionInventory`().functionIdToMetadataMap.keys

            ASSISTANT_FUNCTION_IDS shouldContainExactlyInAnyOrder generated
        }
    })
