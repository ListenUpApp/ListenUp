package com.calypsan.listenup.konsist

import com.calypsan.listenup.api.rpcNeeds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly

/**
 * The first code that edits Story World declares the `ServerFeature` it needs.
 *
 * Story World's services are newer than the oldest server considered, and a server never answers a call to a service it
 * doesn't have. `WhatClientsSendTest` (`contract/src/jvmTest`) lets them be recorded without a feature only because no
 * app offers them. This notices the first one that does.
 */
class StoryWorldIsNotOfferedYetRule :
    FunSpec({
        test("nothing edits Story World before its services name a ServerFeature") {
            withClue(
                "Servers from before Story World never answer these edits. Declare a ServerFeature for its service, name it " +
                    "in RpcNeeds.kt, take the service off NOT_CALLED_YET in WhatClientsSendTest, and offer the edit only " +
                    "while the server supports it.",
            ) {
                storyWorldEditsIn(productionScope().files.map { it.path to it.text }).shouldBeEmpty()
            }
        }

        test("every file excused is there and still holds one of the repositories") {
            val holders =
                productionScope().files.filter { file -> SERVICE_OF.keys.any { it in stripComments(file.text) } }

            WHERE_THEY_LIVE.filterNot { home -> holders.any { it.path.endsWith(home) } }.shouldBeEmpty()
        }

        test("any code that uses either repository is found, wherever it is, and a comment or the repository isn't") {
            val viewModel = "$CLIENT/presentation/world/A.kt"
            val useCase = "$CLIENT/domain/usecase/world/B.kt"
            val assistant = "/app/sharedLogic/src/androidMain/kotlin/com/calypsan/listenup/client/assistant/C.kt"
            val screen = "/app/sharedUI/src/commonMain/kotlin/com/calypsan/listenup/client/features/world/D.kt"

            storyWorldEditsIn(
                [
                    viewModel to "class A(private val entities: EntityEditRepository)",
                    useCase to "class B(private val events: WorldEventEditRepository)",
                    assistant to "class C(private val entities: EntityEditRepository)",
                    screen to "val events = koinInject<WorldEventEditRepository>()",
                    screen to "/** Like [EntityEditRepository]. */ class D",
                    "$CLIENT/data/repository/EntityEditRepositoryImpl.kt" to "class Impl : EntityEditRepository",
                ],
            ) shouldContainExactly [viewModel, useCase, assistant, screen]
        }
    })

private const val CLIENT = "/app/sharedLogic/src/commonMain/kotlin/com/calypsan/listenup/client"

/** The repositories themselves, and the modules that provide them: these offer nothing to anybody. */
private val WHERE_THEY_LIVE =
    [
        "$CLIENT/domain/repository/EntityEditRepository.kt",
        "$CLIENT/domain/repository/WorldEventEditRepository.kt",
        "$CLIENT/data/repository/EntityEditRepositoryImpl.kt",
        "$CLIENT/data/repository/WorldEventEditRepositoryImpl.kt",
        "$CLIENT/di/EntityModule.kt",
        "$CLIENT/di/WorldEventModule.kt",
    ]

/** Each Story World repository, with the service its edits go to. */
private val SERVICE_OF =
    mapOf(
        "EntityEditRepository" to "EntityService",
        "WorldEventEditRepository" to "WorldEventService",
    )

/** Which of [files] (`path` to `text`) could edit Story World through a service without a feature. */
private fun storyWorldEditsIn(files: List<Pair<String, String>>): List<String> {
    val unnamed = SERVICE_OF.filterValues { service -> rpcNeeds(service, method = "") == null }.keys
    return files
        .asSequence()
        .filterNot { [path, _] -> WHERE_THEY_LIVE.any { path.endsWith(it) } }
        .filter { [_, text] -> unnamed.any { it in text } }
        .filter { [_, text] ->
            val code = stripComments(text)
            unnamed.any { it in code }
        }.map { [path, _] -> path }
        .toList()
}
