package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize

/** Finding the stories of a collection in its chapter names. A story reads "first-last name". */
class StoryFinderTest :
    FunSpec({
        // ── Collections whose chapters have names ───────────────────────────────

        test("nine stories, without their postscripts and the essays between them") {
            storiesIn(NINE_LANTERNS) shouldContainExactly
                """
                3-19 The Glassblower's Debt
                21-21 The Light at Carrow
                24-24 The Seventh Thread
                26-26 Captain Bram and the Caves of Osk, Episodes Fourteen Through Sixteen
                28-60 Ashfall: The Untold Year
                63-65 Black Dunes
                68-68 Lanterns for Patience on the Roads of Night
                71-71 Third of the Morning
                74-94 Ropewalker
                """.trimIndent().lines()
        }

        test("fourteen one-chapter stories, one of them called by a number") {
            storiesIn(FOURTEEN_DOORS) shouldContainExactly
                """
                2-2 Waiting Room Nine
                3-3 Mending the Patient Gate at the Orchard
                4-4 The Hidden Ladder and the Cellar
                5-5 The Pale Garden and the Orchard
                6-6 The Wooden Market
                7-7 The Amber Harbour and the Clock
                8-8 The Orchard
                9-9 L.B.’s Catalogue of Moths
                10-10 The Amber Gate and the Gate
                11-11 The Gentle Ribbon and the Candle
                12-12 The Amber Orchard and the Clock
                13-13 2209
                14-14 The Distant Market
                15-15 Hidden Ladder
                """.trimIndent().lines()
        }

        test("numbered parts are stories when each counts its chapters from 1") {
            storiesIn(PAPER_KITES) shouldContainExactly
                """
                2-13 Tall Men in Paper Hats
                14-58 Kites over Avalon
                59-72 Lucky Tom
                73-73 Why We Left the Island
                74-74 The Last Bus Is Leaving
                """.trimIndent().lines()
        }

        test("three stories with numbers for chapters") {
            storiesIn(THREE_SEXTONS) shouldContainExactly
                """
                3-23 Counting Lighthouses
                24-71 Trading the Patient Candle at the Ladder
                72-109 The Narrow Garden
                """.trimIndent().lines()
        }

        test("three stories, one of them in parts") {
            storiesIn(THE_TENANT) shouldContainExactly
                """
                3-11 Tenant
                12-37 Tenant: Paper Walls
                38-53 The Landlord's Eye
                """.trimIndent().lines()
        }

        test("five novels by H.G. Wells, one with an introduction of its own") {
            storiesIn(WELLS) shouldContainExactly
                """
                3-32 The War of the Worlds
                33-59 The First Men in the Moon
                60-73 The Time Machine
                74-103 The Invisible Man: A Grotesque Romance
                104-127 The Island of Doctor Moreau
                """.trimIndent().lines()
        }

        test("six stories, each with its author") {
            storiesIn(HARBOUR_TALES) shouldContainExactly
                """
                5-5 "Mending the Ladder" by Ines Lowe
                6-6 "The Hollow Lantern" by Rosa Fenn
                7-7 "A Ladder for the Cellar" by Rosa Marsh
                8-8 "The Crooked Anchor" by Paul Fenn
                9-9 "A Mirror for the Cellar" by Rosa Holt
                10-16 "Leaving the Ladder" by Paul Birch
                """.trimIndent().lines()
        }

        test("Lovecraft: 69 of 74 stories. Five under five minutes are missed, and an essay is taken for a story") {
            val stories =
                """
                2-2 The Alchemist
                3-15 At the Mountains of Madness
                16-16 Azathoth
                17-17 The Beast in the Cave
                18-18 Beyond the Wall of Sleep
                19-19 The Book
                20-23 The Call of Cthulhu
                24-54 The Case of Charles Dexter Ward
                55-55 The Cats of Ulthar
                56-56 Celephaïs
                57-57 The Colour out of Space
                58-58 Cool Air
                59-59 Dagon
                60-60 The Descendant
                61-61 Discarded Draft of “The Shadow Over Innsmouth”
                62-62 The Doom that Came to Sarnath
                63-63 The Dream-Quest of Unknown Kadath
                64-64 The Dreams in the Witch House
                65-75 The Dunwich Horror
                76-76 The Evil Clergyman
                77-77 Ex Oblivione
                78-80 Facts Concerning the Late Arthur Jermyn and His Family
                81-81 The Festival
                82-82 From Beyond
                83-83 The Haunter of the Dark
                84-84 He
                85-91 Herbert West—Reanimator
                92-92 History of the Necronomicon
                93-100 The Horror at Red Hook
                101-101 The Hound
                102-102 Hypnos
                103-103 Ibid
                104-104 In the Vault
                105-105 The Little Glass Bottle
                106-110 The Lurking Fear
                111-111 Memory
                112-112 The Moon-Bog
                113-113 The Music of Erich Zann
                114-124 The Mysterious Ship - Long Version
                125-134 The Mysterious Ship - Short Version
                135-147 The Mystery of the Grave-Yard
                148-148 The Nameless City
                149-149 Nyarlathotep
                150-150 Old Bugs
                151-151 The Other Gods
                152-152 The Outsider
                153-153 Pickman’s Model
                154-154 The Picture in the House
                155-155 Polaris
                156-156 The Quest of Iranon
                157-157 The Rats in the Walls
                158-158 A Reminiscence of Dr. Samuel Johnson
                159-159 The Secret Cave
                160-168 The Shadow out of Time
                169-174 The Shadow Over Innsmouth
                175-180 The Shunned House
                181-181 The Silver Key
                182-182 The Statement of Randolph Carter
                183-183 The Strange High House in the Mist
                184-184 The Street
                185-185 Sweet Ermengarde
                186-186 The Temple
                187-187 The Terrible Old Man
                188-195 The Thing on the Doorstep
                196-204 Through the Gates of the Silver Key
                205-205 The Tomb
                206-206 The Transition of Juan Romero
                207-207 The Tree
                208-210 Under the Pyramids
                211-211 The Unnamable
                212-212 The Very Old Folk
                213-213 What the Moon Brings
                214-222 The Whisperer in Darkness
                223-223 The White Ship
                """.trimIndent().lines()
            val found = storiesIn(LOVECRAFT)

            stories shouldHaveSize 74
            stories - found shouldContainExactly
                """
                16-16 Azathoth
                105-105 The Little Glass Bottle
                111-111 Memory
                125-134 The Mysterious Ship - Short Version
                159-159 The Secret Cave
                """.trimIndent().lines()
            found - stories shouldContainExactly ["224-224 The Life and Times of H. P. Lovecraft"]
        }

        // ── Collections it can't read ───────────────────────────────────────────

        test("fables as short as a novel's chapters") {
            storiesIn(MILLERS_FABLES).shouldBeEmpty()
        }

        test("collections whose chapters are only numbered") {
            for (book in [THREE_CHAPTERS, THIRTEEN_CHAPTERS, FORTY_THREE_CHAPTERS]) storiesIn(book).shouldBeEmpty()
        }

        // ── Novels ──────────────────────────────────────────────────────────────

        test("novels in parts, with numbered or named chapters, have no stories") {
            for (book in [THE_SALT_ROAD, THE_LONG_WINTER, THE_IRON_COURT]) storiesIn(book).shouldBeEmpty()
        }

        test("a novel whose long chapters are called after the same few people has no stories") {
            storiesIn(NINE_HEIRS).shouldBeEmpty()
            storiesIn("2400 Maren | 2400 Odile | 2400 “MAREN”").shouldBeEmpty()
        }

        test("a repeated name says nothing when it is on a short note, or when the stories have chapters") {
            storiesIn("60 Note | 2400 The Lake | 60 Note | 2400 The Mast") shouldContainExactly ["2-2 The Lake", "4-4 The Mast"]
            storiesIn("900 Tom | 900 1 | 900 2 | 900 Tom | 900 1") shouldContainExactly ["1-3 Tom", "4-5 Tom"]
        }

        test("wrongly, the titled parts of a novel are taken for stories") {
            storiesIn(THE_CARD_TABLE) shouldHaveSize 6
            storiesIn(THE_STORM_CELLAR) shouldHaveSize 5
        }

        // ── The rules one by one ────────────────────────────────────────────────

        test("a number that continues the count is a chapter, with or without a name after it") {
            storiesIn("9 The Lake | 900 1 Out | 900 2 Back | 9 1922 | 900 1 | 900 2") shouldContainExactly
                ["1-3 The Lake", "4-6 1922"]
        }

        test("initials are not a Roman numeral, and eighty chapters are not too many for one") {
            storiesIn("9 The Mast | 900 XLIX | 900 L | 900 LXXX: Home | 900 L.T.'s Theory") shouldContainExactly
                ["1-4 The Mast", "5-5 L.T.'s Theory"]
        }

        test("numbered parts are not stories when the count goes on, or when they have no name") {
            storiesIn("9 Part 1: Sea | 900 Chapter 1 | 9 Part 2: Land | 900 Chapter 2").shouldBeEmpty()
            storiesIn("9 Part 1 | 900 Chapter 1 | 9 Part 2 | 900 Chapter 1").shouldBeEmpty()
        }

        test("a dash or a bracket can follow the number of a chapter") {
            for (after in ["—Out", "–Out", ") Out", "] Out", "” Out"]) {
                storiesIn(
                    "9 Part 1: Sea | 900 Chapter 1$after | 900 Chapter 2$after | " +
                        "9 Part 2: Land | 900 Chapter 1$after | 900 Chapter 2$after",
                ) shouldContainExactly ["1-3 Sea", "4-6 Land"]
            }
        }

        test("a hyphen makes a word of a number, so it counts no chapter") {
            val chapters =
                chaptersOf("900 One-Eyed Tom | 900 One-Armed Ann").mapIndexed { index, chapter ->
                    chapter.copy(partTitle = ["Part 1: Sea", "Part 2: Land"][index])
                }

            // Not "Sea" and "Land": without a count, only the chapters' own names are left, and those are a novel's.
            findStories(chapters).shouldBeEmpty()
        }

        test("numbered parts are not stories when only one of them has chapters to count") {
            storiesIn("9 Part 1: Sea | 2400 Chapter 1 | 2400 Part 2: Land").shouldBeEmpty()
        }

        test("numbered chapters are not stories in a language with other letters, or with other spaces") {
            storiesIn("2400 Capítulo 1 | 2400 Capítulo 2 | 2400 Capítulo 3").shouldBeEmpty()
            storiesIn("2400 Глава 1 | 2400 Глава 2 | 2400 Глава 3").shouldBeEmpty()
            storiesIn("2400 Chapter\u00a01 | 2400 Chapter\u00a02").shouldBeEmpty()
            storiesIn("2400 1\u00a0Out | 2400 2\u00a0Back | 2400 3\u00a0Home").shouldBeEmpty()
        }

        test("what is around the book is no story, and ends the one before it") {
            val around =
                [
                    "Foreword",
                    "Title Page",
                    "Epigraph",
                    "Map",
                    "Maps",
                    "Author's Note",
                    "Author’s Note",
                    "About the Author",
                    "Appendix A",
                    "Appendices",
                ]
            for (name in around) {
                storiesIn("600 $name | 2400 The Lake | 600 $name | 2400 The Mast | 600 $name") shouldContainExactly
                    ["2-2 The Lake", "4-4 The Mast"]
            }
        }

        test("a word that only begins like one of those is a title") {
            storiesIn("2400 Mapmaker | 2400 Forewordly | 2400 Chapterhouse | 2400 One-Eyed Tom") shouldContainExactly
                ["1-1 Mapmaker", "2-2 Forewordly", "3-3 Chapterhouse", "4-4 One-Eyed Tom"]
        }

        test("a story can be in numbered books, and its chapters in quotes") {
            storiesIn("9 The Lake | 9 Book One | 900 “1 Out” | 9 Book Two: Back | 900 \"2 In\" | 2400 The Mast") shouldContainExactly
                ["1-5 The Lake", "6-6 The Mast"]
        }

        test("a story's numbered books can have names") {
            storiesIn("900 The Lake | 900 Book One Harbour | 900 Book Two Shore | 2400 The Mast") shouldContainExactly
                ["1-3 The Lake", "4-4 The Mast"]
        }

        test("nothing for one story, or for stories that are less than half the book") {
            storiesIn("2400 The Lake").shouldBeEmpty()
            storiesIn("9000 Chapter 1 | 2400 The Lake | 2400 The Mast").shouldBeEmpty()
        }

        test("a book without chapters, or without names for them, has no stories") {
            findStories([]).shouldBeEmpty()
            findStories(List(20) { Chapter(id = "$it", title = "", duration = 1_800_000, startTime = it * 1_800_000L) }).shouldBeEmpty()
        }

        // ── Headings from the chapter editor ────────────────────────────────────

        test("headings come before the chapter names, however short the stories under them") {
            val chapters =
                chaptersOf("60 Credits | 480 A Pot | 420 On the Pot | 660 A Fountain | 360 On the Fountain | 60 End Credits")
                    .mapIndexed { index, chapter ->
                        when (index) {
                            1 -> chapter.copy(partTitle = "The Pot")
                            3 -> chapter.copy(partTitle = "The Fountain")
                            else -> chapter
                        }
                    }

            findStories(chapters).asText() shouldContainExactly ["2-3 The Pot", "4-5 The Fountain"]
        }

        test("the books of an omnibus come before the parts inside them") {
            val chapters =
                chaptersOf("900 Chapter 1 | 900 Chapter 2 | 900 Chapter 1 | 900 Chapter 2").mapIndexed { index, chapter ->
                    chapter.copy(bookTitle = ["Dawn", null, "Dusk", null][index], partTitle = "Side $index")
                }

            findStories(chapters).asText() shouldContainExactly ["1-2 Dawn", "3-4 Dusk"]
        }

        test("a heading around the book ends the story before it and starts none") {
            val chapters = chaptersOf("900 1 | 900 2 | 900 3 | 900 4 | 900 5 | 900 6")
            val headings = ["Dawn", null, "Dusk", null, "Afterword", null]
            val expected = ["1-2 Dawn", "3-4 Dusk"]

            findStories(chapters.mapIndexed { index, chapter -> chapter.copy(partTitle = headings[index]) }).asText() shouldContainExactly
                expected
            findStories(chapters.mapIndexed { index, chapter -> chapter.copy(bookTitle = headings[index]) }).asText() shouldContainExactly
                expected
        }

        test("a heading around the book doesn't end a story that goes on after it") {
            val chapters = chaptersOf("900 1 | 900 2 | 900 3 | 900 4 | 900 5 | 900 6")

            fun storiesUnder(vararg headings: String?) =
                findStories(chapters.mapIndexed { index, chapter -> chapter.copy(partTitle = headings[index]) }).asText()

            storiesUnder("Dawn", "Introduction", "Part One", null, "Dusk", null) shouldContainExactly ["1-4 Dawn", "5-6 Dusk"]
            storiesUnder("Dawn", "Map", "Introduction", "Part One", "Dusk", null) shouldContainExactly ["1-4 Dawn", "5-6 Dusk"]
            storiesUnder("Dawn", "Part One", "Afterword", null, "Dusk", null) shouldContainExactly ["1-2 Dawn", "5-6 Dusk"]
            storiesUnder("Dawn", null, "Dusk", null, "Afterword", " ") shouldContainExactly ["1-2 Dawn", "3-4 Dusk"]
        }

        test("a blank heading is no heading") {
            val chapters = chaptersOf("900 1 | 900 2 | 900 3 | 900 4")
            val headings = ["Dawn", " ", "Dusk", ""]
            val expected = ["1-2 Dawn", "3-4 Dusk"]

            findStories(chapters.mapIndexed { index, chapter -> chapter.copy(partTitle = headings[index]) }).asText() shouldContainExactly
                expected
            findStories(chapters.mapIndexed { index, chapter -> chapter.copy(bookTitle = headings[index]) }).asText() shouldContainExactly
                expected
        }

        test("two headings with the same name are two stories") {
            val chapters = chaptersOf("2400 1 | 2400 2").map { it.copy(partTitle = "Tom") }

            findStories(chapters).asText() shouldContainExactly ["1-1 Tom", "2-2 Tom"]
        }

        test("the headed parts of a novel are not stories") {
            val chapters =
                chaptersOf(THE_SALT_ROAD).map { it.copy(partTitle = it.title.takeIf { title -> title.startsWith("Part") }) }

            findStories(chapters).shouldBeEmpty()
        }
    })

private fun storiesIn(book: String): List<String> = findStories(chaptersOf(book)).asText()

private fun List<Story>.asText(): List<String> = map { "${it.firstChapter}-${it.lastChapter} ${it.name}" }
