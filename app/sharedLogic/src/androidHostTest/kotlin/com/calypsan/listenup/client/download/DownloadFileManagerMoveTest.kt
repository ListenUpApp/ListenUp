package com.calypsan.listenup.client.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import kotlinx.io.IOException
import kotlinx.io.files.Path
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * A finished download gets its final name only once its bytes are on the disk itself. The other way round, a power loss
 * could keep the name and lose the end of the file.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadFileManagerMoveTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the bytes are flushed before the file is renamed, and the rename after it`() {
        val flushed = mutableListOf<Pair<String, Boolean>>()
        lateinit var destination: Path
        val files = DownloadFileManager(context) { flushed += it.name to File(destination.toString()).exists() }
        val source = partial(files)
        destination = files.getAudioFilePath("b1", "f1", "f1.m4b", isTemp = false)

        files.moveFile(source, destination) shouldBe true

        flushed shouldBe [source.name to false, "b1" to true]
        File(destination.toString()).readText() shouldBe "audio"
    }

    @Test
    fun `a file whose bytes cannot be flushed is not finished`() {
        val files = DownloadFileManager(context) { throw IOException("EIO") }
        val source = partial(files)
        val destination = files.getAudioFilePath("b1", "f1", "f1.m4b", isTemp = false)

        files.moveFile(source, destination) shouldBe false

        File(destination.toString()).exists() shouldBe false
        File(source.toString()).exists() shouldBe true
    }

    @Test
    fun `a rename that cannot be flushed still stands`() {
        val files = DownloadFileManager(context) { if (File(it.toString()).isDirectory) throw IOException("EINVAL") }
        val destination = files.getAudioFilePath("b1", "f1", "f1.m4b", isTemp = false)

        files.moveFile(partial(files), destination) shouldBe true

        File(destination.toString()).readText() shouldBe "audio"
    }

    @Test
    fun `flushing for real leaves the file whole`() {
        val files = DownloadFileManager(context)
        val destination = files.getAudioFilePath("b1", "f1", "f1.m4b", isTemp = false)

        files.moveFile(partial(files), destination) shouldBe true

        File(destination.toString()).readText() shouldBe "audio"
    }

    private fun partial(files: DownloadFileManager): Path =
        files.getAudioFilePath("b1", "f1", "f1.m4b", isTemp = true).also { File(it.toString()).writeText("audio") }
}
