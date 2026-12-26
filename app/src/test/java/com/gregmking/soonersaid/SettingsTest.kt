package com.gregmking.soonersaid

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SettingsTest {
    @Test fun keyCanBeReplacedAndRemoved() {
        val app = RuntimeEnvironment.getApplication()
        val settings = Settings(app)
        settings.geminiKey = "  sample  "
        assertEquals("sample", Settings(app).geminiKey)
        settings.geminiKey = "other"
        assertEquals("other", Settings(app).geminiKey)
        settings.geminiKey = ""
        assertEquals("", Settings(app).geminiKey)
    }
}
