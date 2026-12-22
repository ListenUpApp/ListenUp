package com.calypsan.listenup.client.design.theme

import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import org.junit.Test

/** The words of a row are as readable while it is lit as they are at rest. */
class LandingInkContrastTest {
    @Test
    fun `text on a lit row clears AA in light and dark`() {
        for ([scheme, dark] in listOf(LightColorScheme to false, DarkColorScheme to true)) {
            val fill = LandingInk.fill(scheme, dark)
            contrastRatio(scheme.onSurface, fill) shouldBeGreaterThanOrEqual AA_TEXT
            contrastRatio(scheme.onPrimaryContainer, fill) shouldBeGreaterThanOrEqual AA_TEXT
        }
    }
}
