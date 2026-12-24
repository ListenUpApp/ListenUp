package com.calypsan.listenup.client.core.logging

import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.di.loggingModule
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import kotlinx.io.files.Path
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Contract of the [LogSinkRegistry] bridge: pre-attach lines are buffered and replayed
 * strictly ahead of post-attach lines, and the pre-attach buffer drops oldest at capacity.
 */
class LogSinkRegistryTest :
    FunSpec({

        beforeTest { LogSinkRegistry.resetForTests() }
        afterTest { LogSinkRegistry.resetForTests() }

        fun tempDir(): File = Files.createTempDirectory("log-sink-registry-").toFile()

        fun File.currentLog(): File = File(this, FileLogSink.FILE_NAME)

        fun File.submittedLines(): List<String> = currentLog().readLines().filterNot { "FileLogSink" in it }

        test("pre-attach lines replay in order ahead of post-attach lines") {
            val dir = tempDir()
            val sink = FileLogSink(directory = Path(dir.absolutePath), dispatcher = Dispatchers.IO)

            ["pre 1", "pre 2", "pre 3"].forEach(LogSinkRegistry::append)
            LogSinkRegistry.attach(sink)
            LogSinkRegistry.append("post 1")
            sink.close()

            dir.submittedLines() shouldBe ["pre 1", "pre 2", "pre 3", "post 1"]

            // The started marker sits between the replayed history and live appends.
            val allLines = dir.currentLog().readLines()
            val startedIndex = allLines.indexOfFirst { "app log sink started" in it }
            startedIndex shouldBeGreaterThan allLines.indexOf("pre 3")
            (startedIndex < allLines.indexOf("post 1")).shouldBeTrue()
        }

        test("pre-attach buffer drops oldest beyond its capacity") {
            val dir = tempDir()
            val sink = FileLogSink(directory = Path(dir.absolutePath), dispatcher = Dispatchers.IO)

            repeat(300) { LogSinkRegistry.append("line $it") }
            LogSinkRegistry.attach(sink)
            sink.close()

            // Capacity 256: the oldest 44 of 300 lines are silently discarded.
            dir.submittedLines() shouldBe (44..299).map { "line $it" }
        }

        // The crash path: the process is about to die, so nothing will ever call close(). Every
        // line handed over before the crash has to be on disk by the time flushBlocking returns.
        test("flushBlocking returns once every appended line is on disk, without closing") {
            val dir = tempDir()
            val sink = FileLogSink(directory = Path(dir.absolutePath), dispatcher = Dispatchers.IO)
            LogSinkRegistry.attach(sink)

            repeat(500) { LogSinkRegistry.append("line $it") }
            val flushed = LogSinkRegistry.flushBlocking(5.seconds) { pause -> Thread.sleep(pause.inWholeMilliseconds) }

            flushed.shouldBeTrue()
            dir.submittedLines() shouldBe (0..499).map { "line $it" }
            sink.close()
        }

        test("the next profile's graph keeps writing to the sink the first one started") {
            val dir = tempDir()
            val device =
                object : StoragePaths {
                    override val filesDir = Path(dir.absolutePath)
                }

            fun openGraph() = koinApplication { modules(module { single<StoragePaths> { device } }, loggingModule) }

            val first = openGraph()
            val sink = first.koin.get<FileLogSink>()
            LogSinkRegistry.attach(sink)
            LogSinkRegistry.append("first")
            first.close()

            val second = openGraph()
            second.koin.get<FileLogSink>() shouldBeSameInstanceAs sink
            LogSinkRegistry.attach(second.koin.get())
            LogSinkRegistry.append("second")
            second.close()
            sink.close()

            val lines = File(dir, FileLogSink.DIRECTORY_NAME).currentLog().readLines()
            lines.filter { it == "first" || it == "second" } shouldBe ["first", "second"]
            lines.count { "app log sink started" in it } shouldBe 1
        }

        test("flushBlocking reports false when no sink is attached to flush into") {
            LogSinkRegistry.append("held in the pre-attach buffer")

            LogSinkRegistry.flushBlocking(50.milliseconds) { pause -> Thread.sleep(pause.inWholeMilliseconds) } shouldBe false
        }
    })
