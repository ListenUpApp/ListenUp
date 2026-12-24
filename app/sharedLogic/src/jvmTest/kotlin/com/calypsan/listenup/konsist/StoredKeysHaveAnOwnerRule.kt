package com.calypsan.listenup.konsist

import com.calypsan.listenup.client.data.profile.StoredKey
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

private val keyConstant = Regex("""const val \w*KEY\w*\s*(?::\s*String\s*)?=\s*"([^"]+)"""")
private val keyLiteral = Regex("""\.(?:save|read|readCredential|delete)\(\s*"([^"]+)"""")

/** The secure-storage keys written in [source], or none when it never mentions secure storage. */
private fun storedKeysIn(source: String): Set<String> =
    if ("SecureStorage" !in source) {
        emptySet()
    } else {
        (keyConstant.findAll(source) + keyLiteral.findAll(source)).map { it.groupValues[1] }.toSet()
    }

/**
 * Every key the app stores says whether it belongs to the profile or the device. One nobody assigned is how one
 * person's state would reach another.
 */
class StoredKeysHaveAnOwnerRule :
    FunSpec({
        test("StoredKey lists exactly the keys the shared code stores") {
            val used =
                walkKotlinSources()
                    .filter { it.relativePath.startsWith("app/sharedLogic/src/commonMain/") }
                    .flatMap { storedKeysIn(it.text) }
                    .toSet()

            StoredKey.entries.map { it.key } shouldContainExactlyInAnyOrder used
        }

        test("the scan sees a constant, a typed constant and a literal, and skips unrelated files") {
            storedKeysIn(
                """
                class A(private val storage: SecureStorage) {
                    const val KEY_ONE = "one"
                    const val TWO_KEY: String = "two"
                    suspend fun f() = storage.readCredential("three")
                }
                """.trimIndent(),
            ) shouldBe setOf("one", "two", "three")
            storedKeysIn("""const val KEY_X = "x"""") shouldBe emptySet()
        }
    })
