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
        settings.geminiKey = "sample"
        settings.setUp = true
        KeyEar.heard.value = null
    }

    @Test fun aButtonIsLearnedByPressingIt() {
        compose.setContent { SoonerSaidTheme { KeyPage(settings, true, {}) {} } }
        compose.waitForIdle()
        assertTrue(KeyEar.listening.value)
        KeyEar.heard.value = Heard(KeyIdentity(250, 0, "gpio-keys"), 600)
        compose.waitForIdle()
        compose.onNodeWithText("Button 250").assertIsDisplayed()
        assertEquals(false, KeyEar.listening.value)
        assertTrue(settings.actionHold)
        compose.onNodeWithText("Press to start and stop").performClick()
        assertEquals(false, settings.actionHold)
        compose.onNodeWithText("Remove, or use another button").performScrollTo().performClick()
        assertEquals(null, settings.actionKey)
    }

    @Test fun aButtonThatNeverComesUpCantBeHeld() {
        compose.setContent { SoonerSaidTheme { KeyPage(settings, true, {}) {} } }
        KeyEar.heard.value = Heard(KeyIdentity(250, 0, "gpio-keys"))
        compose.mainClock.advanceTimeBy(3_500)
        compose.waitForIdle()
        compose.onNodeWithText("Press to start and stop").assertIsDisplayed()
        compose.onNodeWithText("Hold to talk").assertDoesNotExist()
    }

    @Test fun withoutAButtonThereIsAnotherWay() {
        compose.setContent { SoonerSaidTheme { App() } }
        compose.onNodeWithText("Ways to start").performScrollTo().performClick()
        compose.onNodeWithText("Action button").performClick()
        compose.onNodeWithText("Sooner Said has to be on to hear a button.").assertIsDisplayed()
    }

    @Test fun setupLeadsThroughWhatIsMissing() {
        settings.setUp = false
        settings.geminiKey = ""
        compose.setContent { SoonerSaidTheme { App() } }
        compose.onNodeWithText("Set up").performClick()
        compose.onNodeWithText("Allow the microphone").assertIsDisplayed()
    }

    @Test fun configuredPhoneOpensHome() {
        compose.setContent { SoonerSaidTheme { App() } }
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
}
