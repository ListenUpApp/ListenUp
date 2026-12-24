package com.calypsan.listenup.client.download

import com.calypsan.listenup.client.data.local.images.AppleStoragePaths
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/** `Documents`, found without the app's own path code so the test can't agree with a mistake in it. */
private fun appleDocumentsDirectory(): String =
    (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)
        ?.path
        ?: error("Could not find documents directory")

class AppleProfileDownloadsTest :
    FunSpec({
        val anna = ProfileHome.Own(ProfileId("anna"))

        fun pathIn(home: ProfileHome): String =
            DownloadFileManager(ProfileStoragePaths(AppleStoragePaths(), home))
                .getAudioFilePath("b1", "f1", "a.m4b", isTemp = false)
                .toString()

        test("the original home keeps downloads and resume data where they already are") {
            pathIn(ProfileHome.Original) shouldBe "${appleDocumentsDirectory()}/audiobooks/b1/f1_a.m4b"
            appleResumeDataDirectory(ProfileHome.Original) shouldEndWith "/download-resume"
        }

        test("a stored download resolves back into the folder of the profile that made it") {
            val base = ProfileStoragePaths(AppleStoragePaths(), anna).filesDir.toString()

            resolveDownloadPath(storedDownloadPath(pathIn(anna)), base) shouldBe pathIn(anna)
        }

        test("another profile's resume data is beside the original's, not inside what clearing it removes") {
            appleResumeDataDirectory(anna) shouldBe "${appleResumeDataDirectory(ProfileHome.Original)}-anna"
        }
    })
