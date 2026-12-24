package com.gregmking.soonersaid

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opens every screen, and leaves a picture of each in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-420dpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val settings = Settings(RuntimeEnvironment.getApplication())

    @Before fun samples() {
        settings.elevenLabsKey = "sample"
        settings.groqKey = "sample"
        settings.dictionaryText = "Siobhan\nKubernetes\nA\nB\nC"
        settings.addSeconds(41 * 60)
    }

    private fun draw(name: String, content: @Composable () -> Unit) {
        compose.setContent { SoonerSaidTheme(content) }
        val picture = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private val look get() = ButtonLook.of(RuntimeEnvironment.getApplication() as Context, ButtonStyle.Signature, false)

    @Test fun home() = draw("home") { Home(settings, null) {} }
    @Test @Config(qualifiers = "+night") fun homeDark() = draw("home-dark") { Home(settings, null) {} }
    @Test fun homeOff() = draw("home-off") { Home(settings, Hitch.Button) {} }
    @Test fun homeNoKey() = draw("home-nokey") { Home(settings, Hitch.Key) {} }
    @Test fun words() = draw("words") { WordsPage(settings) {} }
    @Test fun languages() = draw("languages") { LanguagesPage(settings) {} }
    @Test fun style() = draw("style") { StylePage(settings) {} }
    @Test @Config(qualifiers = "+night") fun styleDark() = draw("style-dark") { StylePage(settings.apply { buttonStyle = ButtonStyle.Quiet }) {} }
    @Test fun welcome() = draw("setup1") { Welcome {} }
    @Test fun microphone() = draw("setup2") { AllowMicrophone(false) {} }
    @Test fun button() = draw("setup3") { AddButton(true, look, {}, {}) }
    @Test @Config(qualifiers = "+night") fun buttonDark() = draw("setup3-dark") { AddButton(true, look, {}, {}) }
    @Test fun blocked() = draw("setup3b") { Blocked(true) {} }
    @Test fun accounts() = draw("setup4") { Accounts(settings) {} }
    @Test fun tryIt() = draw("setup5") { TryIt(true) {} }

    @Test @Config(qualifiers = "w320dp-h568dp", fontScale = 1.5f) fun smallPhoneLargeText() {
        draw("small") { AddButton(true, look, {}, {}) }
        compose.onNodeWithText("Agree and open settings").assertIsDisplayed()
        compose.onNodeWithText("Password fields are never read.").performScrollTo().assertIsDisplayed()
    }
}
