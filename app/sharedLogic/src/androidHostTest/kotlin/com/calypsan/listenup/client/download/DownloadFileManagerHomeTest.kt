package com.calypsan.listenup.client.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.data.local.images.AndroidStoragePaths
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Downloads live in the profile's own folder, and the first profile's stay where they always were. */
@RunWith(RobolectricTestRunner::class)
class DownloadFileManagerHomeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun files(home: ProfileHome) =
        DownloadFileManager(context, ProfileStoragePaths(AndroidStoragePaths(context), home))

    @Test
    fun `the original home keeps downloads where they already are`() {
        files(ProfileHome.Original).getAudioFilePath("b1", "f1", "a.m4b", isTemp = false).toString() shouldBe
            "${context.filesDir.absolutePath}/audiobooks/b1/f1_a.m4b"
    }

    @Test
    fun `deleting one profile's downloads leaves another's`() {
        val original = files(ProfileHome.Original)
        val anna = files(ProfileHome.Own(ProfileId("anna")))
        val kept = File(original.getAudioFilePath("b1", "f1", "a.m4b", isTemp = false).toString()).apply { writeText("x") }
        val gone = File(anna.getAudioFilePath("b1", "f1", "a.m4b", isTemp = false).toString()).apply { writeText("x") }

        anna.deleteAllFiles()

        gone.exists() shouldBe false
        kept.exists() shouldBe true
    }
}
