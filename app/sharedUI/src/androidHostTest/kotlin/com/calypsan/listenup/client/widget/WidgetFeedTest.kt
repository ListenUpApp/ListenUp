package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.client.presentation.player.ChapterName
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetFeedTest :
    FunSpec({
        test("nothing is drawn or watched while no widget is placed") {
            runTest {
                val rig = Rig(this, placed = false)
                rig.content.value = listening(isPlaying = true)
                rig.host.drawn.shouldBeEmpty()
                rig.feed.model.value shouldBe null
                rig.host.isWatched shouldBe false
            }
        }

        test("placing a widget draws what is on now, and each change after it") {
            runTest {
                val rig = Rig(this, placed = false)
                rig.content.value = listening()
                rig.host.placed.value = true
                rig.content.value = listening(isPlaying = true)
                rig.host.drawn shouldContainExactly [listening(), listening(isPlaying = true)]
            }
        }

        test("signing out replaces the book, and its cover goes with it") {
            runTest {
                val rig = Rig(this)
                rig.content.value = listening()
                rig.content.value = NowListening.SignedOut
                rig.host.drawn.last() shouldBe NowListening.SignedOut
                rig.feed.model.value
                    ?.covers shouldBe emptyMap()
                rig.covers.askedFor
                    .last()
                    .shouldBeEmpty()
            }
        }

        test("with the screen off time passes undrawn, and the screen coming on catches up") {
            runTest {
                val rig = Rig(this)
                val start = listening(isPlaying = true)
                val later = start.copy(book = orbit.copy(progress = 0.5f, timeLeftMs = 1L))
                rig.content.value = start
                rig.host.screenOn.value = false
                rig.content.value = later
                rig.host.drawn shouldContainExactly [start]
                rig.host.screenOn.value = true
                rig.host.drawn shouldContainExactly [start, later]
            }
        }

        test("with the screen off a pause, another chapter and a sign-out are still drawn") {
            runTest {
                val rig = Rig(this)
                rig.content.value = listening(isPlaying = true)
                rig.host.screenOn.value = false
                val steps =
                    listOf(
                        listening(isPlaying = true, chapter = ChapterName.Untitled(2)),
                        listening(chapter = ChapterName.Untitled(2)),
                        NowListening.SignedOut,
                    )
                steps.forEach { rig.content.value = it }
                rig.host.drawn.drop(1) shouldContainExactly steps
            }
        }

        test("a playing widget is watched over until it pauses or is removed") {
            runTest {
                val rig = Rig(this)
                rig.content.value = listening(isPlaying = true)
                rig.host.isWatched shouldBe true
                rig.content.value = listening()
                rig.host.isWatched shouldBe false
                rig.content.value = listening(isPlaying = true)
                rig.host.placed.value = false
                rig.host.isWatched shouldBe false
                rig.feed.model.value shouldBe null
            }
        }

        test("drawing on request draws again and keeps a playing widget watched") {
            runTest {
                val rig = Rig(this)
                rig.content.value = listening(isPlaying = true)
                rig.host.isWatched = false
                rig.feed.drawNow()
                rig.host.drawn.size shouldBe 2
                rig.host.isWatched shouldBe true
            }
        }

        test("a cover that arrives later is drawn in") {
            runTest {
                val rig = Rig(this)
                rig.covers.arrivals = 1
                rig.content.value = listening()
                rig.host.drawn shouldContainExactly [listening(), listening()]
            }
        }

        test("a change of language or of the colour setting draws the same content again") {
            runTest {
                val rig = Rig(this)
                rig.content.value = listening()
                rig.strings = testStrings.copy(playBook = "Speel %1\$s")
                rig.host.redraws.update { it + 1 }
                rig.model().strings.playBook shouldBe "Speel %1\$s"
                rig.wallpaper.value = false
                rig.model().usesWallpaperColors shouldBe false
            }
        }

        test("a drawing that fails does not stop the next") {
            runTest {
                val rig = Rig(this)
                rig.host.failNext = true
                rig.content.value = listening()
                rig.content.value = NowListening.NothingPlayed
                rig.host.drawn shouldContainExactly [NowListening.NothingPlayed]
            }
        }
    })

@OptIn(ExperimentalCoroutinesApi::class)
private class Rig(
    scope: TestScope,
    placed: Boolean = true,
) {
    val content = MutableStateFlow<NowListening?>(null)
    val wallpaper = MutableStateFlow(true)
    val covers = FakeCovers()
    var strings = testStrings
    val host = FakeHost(placed)
    val feed: WidgetFeed =
        WidgetFeed(
            nowListening = content.filterNotNull(),
            usesWallpaperColors = wallpaper,
            covers = covers,
            host = host,
            loadStrings = { strings },
        )

    fun model(): WidgetModel = checkNotNull(feed.model.value)

    init {
        host.shown = { feed.model.value?.content }
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { feed.run() }
    }
}

private class FakeHost(
    isPlaced: Boolean,
) : WidgetHost {
    var shown: () -> NowListening? = { null }
    override val placed = MutableStateFlow(isPlaced)
    override val screenOn = MutableStateFlow(true)
    override val redraws = MutableStateFlow(0)
    val drawn = mutableListOf<NowListening?>()
    var isWatched = false
    var failNext = false

    override suspend fun draw() {
        if (failNext) {
            failNext = false
            error("the system refused")
        }
        drawn += shown()
    }

    override fun watchOver(isPlaying: Boolean) {
        isWatched = isPlaying
    }
}

private class FakeCovers : CoverSource {
    val askedFor = mutableListOf<List<String>>()
    var arrivals = 0

    override suspend fun load(books: List<NowListeningBook>): Map<String, Bitmap> {
        askedFor += listOf(books.map { it.bookId })
        return emptyMap()
    }

    override suspend fun fetchMissing(books: List<NowListeningBook>): Boolean = arrivals-- > 0
}
