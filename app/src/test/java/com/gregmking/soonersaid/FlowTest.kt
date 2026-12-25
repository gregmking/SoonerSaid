package com.gregmking.soonersaid

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Moves through the app the way a person would. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w390dp-h844dp-420dpi")
class FlowTest {
    @get:Rule val compose = createComposeRule()
    private val settings = Settings(RuntimeEnvironment.getApplication())

    @Before fun samples() {
        settings.elevenLabsKey = "sample"
    }

    @Test fun setupLeadsThroughWhatIsMissing() {
        settings.setUp = false
        settings.elevenLabsKey = ""
        compose.setContent { SoonerSaidTheme { App("http://localhost:1") } }
        compose.onNodeWithText("Set up").performClick()
        compose.onNodeWithText("Allow the microphone").assertIsDisplayed()
    }

    @Test fun phonesAlreadyInUseSkipSetup() {
        compose.setContent { SoonerSaidTheme { App("http://localhost:1") } }
        compose.onNodeWithText("Turn it on").performClick()
        compose.onNodeWithText("Android blocked it").performClick()
        compose.onNodeWithText("If Android blocked it").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("Turn it on").assertIsDisplayed()
    }

    @Test fun choosingAStyleIsKept() {
        compose.setContent { SoonerSaidTheme { StylePage(settings) {} } }
        compose.onNodeWithText("Quiet").performScrollTo().performClick()
        assertEquals(ButtonStyle.Quiet, settings.buttonStyle)
        compose.onNodeWithText("Automatic").performScrollTo().assertIsDisplayed()
    }

    @Test fun minutesAddUp() {
        val before = settings.secondsThisMonth
        settings.addSamples((5) * SAMPLE_RATE)
        settings.addSamples((7) * SAMPLE_RATE)
        assertEquals(before + 12, settings.secondsThisMonth)
        assertTrue(settings.setUp)
    }
}
