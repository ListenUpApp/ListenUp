package com.calypsan.listenup.konsist

import com.calypsan.listenup.api.rpcNeeds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly

/**
 * The first screen that edits Story World declares the `ServerFeature` it needs.
 *
 * Story World's services are newer than the oldest server considered, and a server never answers a call to a service it
 * doesn't have. `WhatClientsSendTest` (`contract/src/jvmTest`) lets them be recorded without a feature only because no
 * app offers them. This notices the first one that does.
 */
class StoryWorldIsNotOfferedYetRule :
    FunSpec({
        test("nothing that a screen is made of edits Story World before its services name a ServerFeature") {
            withClue(
                "Servers from before Story World never answer these edits. Declare a ServerFeature for its service, name it " +
                    "in RpcNeeds.kt, take the service off NOT_CALLED_YET in WhatClientsSendTest, and offer the edit only " +
                    "while the server supports it.",
            ) {
                storyWorldEditsIn(productionScope().files.map { it.path to it.text }).shouldBeEmpty()
            }
        }

        test("a view model or a screen that uses either repository is found, and a comment or the data layer isn't") {
            val viewModel = "/app/sharedLogic/src/commonMain/kotlin/com/calypsan/listenup/client/presentation/world/A.kt"
            val screen = "/app/sharedUI/src/commonMain/kotlin/com/calypsan/listenup/client/features/world/B.kt"
            val repository = "/app/sharedLogic/src/commonMain/kotlin/com/calypsan/listenup/client/data/repository/C.kt"

            storyWorldEditsIn(
                [
                    viewModel to "class A(private val entities: EntityEditRepository)",
                    screen to "val events = koinInject<WorldEventEditRepository>()",
                    screen to "/** Like [EntityEditRepository]. */ class B",
                    repository to "internal class C : EntityEditRepository",
                ],
            ) shouldContainExactly [viewModel, screen]
        }
    })

/** Each Story World repository, with the service its edits go to. */
private val SERVICE_OF =
    mapOf(
        "EntityEditRepository" to "EntityService",
        "WorldEventEditRepository" to "WorldEventService",
    )

/** Which of [files] (`path` to `text`) are part of a screen and edit Story World through a service without a feature. */
private fun storyWorldEditsIn(files: List<Pair<String, String>>): List<String> {
    val unnamed = SERVICE_OF.filterValues { service -> rpcNeeds(service, method = "") == null }.keys
    return files
        .asSequence()
        .filter { [path, _] -> "/presentation/" in path || ("/app/" in path && "/app/sharedLogic/" !in path) }
        .filter { [_, text] -> unnamed.any { it in text } }
        .filter { [_, text] ->
            val code = stripComments(text)
            unnamed.any { it in code }
        }.map { [path, _] -> path }
        .toList()
}
