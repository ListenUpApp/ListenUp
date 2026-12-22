package com.calypsan.listenup.client.presentation.settings.search

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

private fun setting(
    id: SettingId,
    title: String,
    description: String? = null,
    section: String = "Playback",
    pages: List<String> = [],
    keywords: List<String> = [],
) = SearchableSetting(
    entry =
        SettingEntry(
            id = id,
            title = title,
            description = description,
            section = section,
            pages = pages,
            keywords = "",
        ),
    keywords = keywords,
)

private fun List<SearchableSetting>.find(query: String): List<SettingMatch> =
    searchSettings(this, query).shouldBeInstanceOf<SettingsSearchUiState.Results>().groups.flatMap { it.matches }

private fun SearchableSetting.findOne(query: String): SettingMatch = [this].find(query).single()

/** The parts of the title that are emphasised, read back out of the title. */
private fun SettingMatch.emphasisedTitle(): List<String> = titleEmphasis.map { title.substring(it.start, it.end) }

private fun SettingMatch.emphasisedDescription(): List<String> =
    descriptionEmphasis.map { description.orEmpty().substring(it.start, it.end) }

class SettingsSearchTest :
    FunSpec({
        val theme =
            setting(
                id = SettingId.THEME,
                title = "Theme",
                description = "Choose light, dark, or follow system",
                section = "Appearance",
                keywords = ["dark mode", "night mode"],
            )
        val speed = setting(SettingId.DEFAULT_SPEED, "Default speed", keywords = ["playback speed", "faster"])
        val signOut = setting(SettingId.SIGN_OUT, "Sign out", section = "Account", keywords = ["log out"])
        val signOutOthers =
            setting(
                id = SettingId.SIGN_OUT_OTHER_DEVICES,
                title = "Sign out all other devices",
                section = "Account",
                pages = ["Devices"],
            )
        val wifi = setting(SettingId.WIFI_ONLY_DOWNLOADS, "Download on Wi-Fi only", section = "Downloads")

        context("a query with nothing to look for") {
            mapOf(
                "an empty one" to "",
                "spaces" to "   ",
                "a line break and a tab" to "\n\t",
                "an ellipsis" to "…",
                "punctuation between spaces" to " - , . ",
            ).forEach { [name, query] ->
                test("$name is idle, not a failed search") {
                    searchSettings([theme], query) shouldBe SettingsSearchUiState.Idle
                }
            }
        }

        context("what matches") {
            test("nothing matching says so, with the query as typed but for the spaces around it") {
                searchSettings([theme, speed], "  Pod cast ") shouldBe SettingsSearchUiState.NoMatches("Pod cast")
            }

            test("the title and the description both match, and both are emphasised") {
                val timer =
                    setting(SettingId.DEFAULT_SLEEP_TIMER, "Default sleep timer", "Where the sleep timer starts")
                val match = timer.findOne("sle")
                match.emphasisedTitle() shouldBe ["sle"]
                match.emphasisedDescription() shouldBe ["sle"]
                match.matchedKeyword shouldBe null
            }

            test("Swift reads the description under a name it can see") {
                theme.findOne("theme").descriptionText shouldBe "Choose light, dark, or follow system"
                speed.findOne("speed").descriptionText shouldBe null
            }

            test("a word matches from its start, after a space or a hyphen") {
                wifi.findOne("fi").emphasisedTitle() shouldBe ["Fi"]
                wifi.findOne("wi-fi").emphasisedTitle() shouldBe ["Wi", "Fi"]
            }

            test("inside a word counts only when no setting at all matches at the start of one") {
                val unload = setting(SettingId.LOGS, "Unload")
                val load = setting(SettingId.MANAGE_STORAGE, "Load")
                [unload, load].find("load").map { it.id } shouldContainExactly [SettingId.MANAGE_STORAGE]
                [unload, wifi].find("load").map { it.id } shouldContainExactly
                    [SettingId.LOGS, SettingId.WIFI_ONLY_DOWNLOADS]
                wifi.findOne("load").emphasisedTitle() shouldBe ["load"]
            }

            test("every word typed has to match, in any order") {
                speed.findOne("speed def").emphasisedTitle() shouldBe ["Def", "speed"]
                searchSettings([speed], "default theme") shouldBe SettingsSearchUiState.NoMatches("default theme")
            }

            test("words may be split between the title and the description") {
                val match = theme.findOne("theme dark")
                match.emphasisedTitle() shouldBe ["Theme"]
                match.emphasisedDescription() shouldBe ["dark"]
                match.matchedKeyword shouldBe null
            }
        }

        context("keywords") {
            test("a keyword that says it all explains the match by itself: nothing is emphasised") {
                val match = theme.findOne("dark mode")
                match.matchedKeyword shouldBe "dark mode"
                match.titleEmphasis shouldBe []
                match.descriptionEmphasis shouldBe []
            }

            test("a keyword can supply the words the title lacks, and the rest stays emphasised") {
                val match = speed.findOne("speed fast")
                match.matchedKeyword shouldBe "faster"
                match.emphasisedTitle() shouldBe ["speed"]
            }

            test("no keyword is named when the title was enough") {
                speed.findOne("speed").matchedKeyword shouldBe null
            }

            test("the missing words must come from one keyword, not from several") {
                searchSettings([speed], "playback faster") shouldBe SettingsSearchUiState.NoMatches("playback faster")
            }
        }

        context("groups") {
            test("groups and matches keep the order Settings shows them in, and count every match") {
                val results =
                    searchSettings([theme, signOut, speed, signOutOthers], "s")
                        .shouldBeInstanceOf<SettingsSearchUiState.Results>()
                results.groups.map { group -> group.section to group.matches.map { it.id } } shouldContainExactly
                    [
                        "Appearance" to [SettingId.THEME],
                        "Account" to [SettingId.SIGN_OUT, SettingId.SIGN_OUT_OTHER_DEVICES],
                        "Playback" to [SettingId.DEFAULT_SPEED],
                    ]
                results.count shouldBe 4
            }

            test("only a row on a deeper page has a path, starting from its section") {
                [signOut, signOutOthers].find("sign out").map { it.path } shouldContainExactly
                    [[], ["Account", "Devices"]]
            }
        }

        context("emphasis stays on the right letters of the text as it is shown") {
            test("neighbouring words are emphasised as one run, spaces included") {
                signOutOthers.findOne("sign out").titleEmphasis shouldBe [EmphasisRange(start = 0, end = 8)]
            }

            test("every match in one text is emphasised, not only the first") {
                setting(SettingId.BEDTIME, "Sleep timer, sleep hours, asleep")
                    .findOne("sleep")
                    .emphasisedTitle() shouldContainExactly ["Sleep", "sleep"]
            }

            test("words that overlap are emphasised as far as the longer one goes, whichever is typed first") {
                val sleepTimer = setting(SettingId.DEFAULT_SLEEP_TIMER, "Sleep timer")
                ["sleep sle", "sle sleep"].forEach { query ->
                    sleepTimer.findOne(query).emphasisedTitle() shouldContainExactly ["Sleep"]
                }
            }

            test("case and accents don't matter, whichever side has them") {
                setting(SettingId.THEME, "Thème").findOne("THEME").emphasisedTitle() shouldBe ["Thème"]
                theme.findOne("thémé").emphasisedTitle() shouldBe ["Theme"]
            }

            test("a letter that reads as two doesn't shift what follows") {
                val match = setting(SettingId.THEME, "Große Übersicht").findOne("uber")
                match.titleEmphasis shouldBe [EmphasisRange(start = 6, end = 10)]
                setting(SettingId.THEME, "Große Übersicht").findOne("gros").emphasisedTitle() shouldBe ["Groß"]
            }

            test("an accent written as its own character stays with its letter") {
                val decomposed = setting(SettingId.THEME, "Cafe\u0301 time")
                decomposed.findOne("café").emphasisedTitle() shouldBe ["Cafe\u0301"]
                decomposed.findOne("time").emphasisedTitle() shouldBe ["time"]
            }

            test("text after an emoji is counted in UTF-16 units") {
                setting(SettingId.THEME, "🎧 Theme").findOne("theme").titleEmphasis shouldBe
                    [EmphasisRange(start = 3, end = 8)]
            }
        }
    })
