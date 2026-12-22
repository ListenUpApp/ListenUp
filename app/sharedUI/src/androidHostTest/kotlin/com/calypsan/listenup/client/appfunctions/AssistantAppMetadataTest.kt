package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.composeapp.R
import io.kotest.matchers.ints.shouldNotBeExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/**
 * What `res/xml/app_metadata.xml` must say about the assistant functions as a whole. The library treats the summary
 * for people as optional, but Google Play refuses an upload without it, and its message still calls the instructions
 * by their earlier name, `description`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantAppMetadataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the functions are described for assistants and for people`() {
        context.resources.getXml(R.xml.app_metadata).use { xml ->
            while (xml.eventType != XmlPullParser.START_TAG) xml.next()

            val instructions = xml.getAttributeValue(NAMESPACE, "instructions")
            instructions.shouldNotBeBlank()
            xml.getAttributeValue(NAMESPACE, "description") shouldBe instructions

            val summary = xml.getAttributeResourceValue(NAMESPACE, "displayDescription", 0)
            summary shouldNotBeExactly 0
            context.getString(summary).shouldNotBeBlank()
        }
    }

    private companion object {
        const val NAMESPACE = "http://schemas.android.com/apk/androidx.appfunctions"
    }
}
