package com.calypsan.listenup.client.presentation.settings.search

import com.lemonappdev.konsist.api.Konsist
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Web has no string catalogue, so it copies the search keywords by hand. This holds the copy to en.json, so a word
 * added there reaches a listener searching in a browser too.
 */
class WebSettingsSearchKeywordsTest :
    FunSpec({
        test("every keyword line web copied is the catalogue's own") {
            val strings = Json.parseToJsonElement(File(Konsist.projectRootPath, CATALOGUE).readText()).jsonObject
            val catalogue = strings.getValue("settings_search").jsonObject
            val copied =
                COPIED_LINE
                    .findAll(File(Konsist.projectRootPath, WEB_COPY).readText().replace(LINE_BREAK, ""))
                    .associate { it.groupValues[1] to it.groupValues[2] }
            copied.keys.shouldNotBeEmpty()

            val drifted =
                copied.mapNotNull { [id, words] ->
                    val expected = catalogue.getValue("keywords_${id.lowercase()}").jsonPrimitive.content
                    if (words == expected) null else "SettingId.$id to \"$expected\","
                }

            withClue(drifted.joinToString("\n", prefix = "\nCopy into $WEB_COPY:\n")) { drifted.shouldBeEmpty() }
        }
    })

private const val CATALOGUE = "app/sharedLogic/src/commonMain/resources/strings/en.json"

private const val WEB_COPY =
    "app/webApp/src/jsMain/kotlin/com/calypsan/listenup/web/features/settings/SettingsSearchKeywords.kt"

/** Where a string too long for one line goes on in the next. */
private val LINE_BREAK = Regex(""""\s*\+\s*"""")

/** `SettingId.THEME to "theme, dark mode",` */
private val COPIED_LINE = Regex("""SettingId\.(\w+)\s+to\s+"([^"]*)"""")
