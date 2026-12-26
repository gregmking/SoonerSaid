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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
@Config(sdk = [37], qualifiers = "w390dp-h844dp-420dpi")
class ScreensTest {
    private val vault = Vault { javax.crypto.KeyGenerator.getInstance("AES").generateKey() }
    @get:Rule val compose = createComposeRule()
    private val settings = Settings(RuntimeEnvironment.getApplication())
    private val now = System.currentTimeMillis()

    @Before fun samples() {
        settings.elevenLabsKey = "sample"
        settings.groqKey = "sample"
        settings.dictionaryText = "Siobhan\nKubernetes\nA\nB\nC"
        settings.addSamples((41 * 60) * SAMPLE_RATE)
        settings.credits = Credits("free", "free", 2_600, 10_000, now + 9 * DAY, 0, now)
        settings.setRequests("sample", Cleaner.MODELS[0], Requests(100, 82, DAY / 5, now))
        settings.setRequests("sample", Cleaner.MODELS[1], Requests(100, 100, 0, now))
    }

    private fun draw(name: String, content: @Composable () -> Unit) {
        compose.setContent { SoonerSaidTheme(content) }
        val picture = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private val look get() = ButtonLook.of(RuntimeEnvironment.getApplication() as Context, ButtonStyle.Signature, false)

    @Test fun home() = draw("home") { Home(settings, null) {} }
    @Test @Config(qualifiers = "+night") fun homeDark() = draw("home-dark") { Home(settings, null) {} }
    @Test fun homeKeyLimited() {
        settings.noCredits = NoCredits.NotAllowed
        draw("home-key-limited") { Home(settings, null) {} }
        compose.onNodeWithText("Edit ElevenLabs key").performScrollTo().assertIsDisplayed()
    }
    @Test fun homeUsedUp() {
        settings.credits = Credits("starter", "active", 30_000, 30_000, now + 9 * DAY, 0, now)
        for (model in Cleaner.MODELS) settings.setRequests("sample", model, Requests(100, 0, DAY, now, now + 600_000))
        draw("home-used-up") { Home(settings, null) {} }
    }
    @Test fun homeTrouble() {
        settings.trouble = Trouble.of(HttpError(401, Headers.headersOf()))
        draw("home-trouble") { Home(settings, null) {} }
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(Trouble.Key.about)).assertIsDisplayed()
    }
    @Test fun `every trouble has its own words`() {
        assertEquals(Trouble.entries.size, Trouble.entries.map(Trouble::about).toSet().size)
        assertEquals(listOf(Trouble.Offline, Trouble.Service, Trouble.Limit), listOf(IOException(), SocketTimeoutException(), HttpError(429, Headers.headersOf())).map(Trouble::of))
    }
    @Test fun homeOff() = draw("home-off") { Home(settings, Hitch.Button) {} }
    @Test fun homeNoKey() = draw("home-nokey") { Home(settings.apply { elevenLabsKey = "" }, Hitch.Key) {} }
    @Test fun recent() {
        val folder = File("build/recent").apply { deleteRecursively(); mkdirs() }
        val history = History(folder, vault)
        history.add(Said(now - DAY, "Buy milk on the way home."))
        history.add(Said(now, "Let’s meet Wednesday after lunch."))
        history.save(Recording(ByteArray(80 * BYTES_PER_SECOND), 80 * BYTES_PER_SECOND), now)
        draw("recent") { RecentPage(history, {}) {} }
        compose.onNodeWithText("A recording of 1:20, waiting to be sent").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("A recording of 1:20, waiting to be sent").assertDoesNotExist()
        compose.onNodeWithText("Clear the list").performScrollTo().performClick()
        assertTrue(history.said.value.isEmpty())
    }
    @Test fun words() = draw("words") { WordsPage(settings) {} }
    @Test fun languages() = draw("languages") { LanguagesPage(settings) {} }
    @Test fun ways() { settings.told = true; draw("ways") { WaysPage(settings, {}) {} } }
    @Test @Config(qualifiers = "+night") fun waysDark() { settings.told = true; draw("ways-dark") { WaysPage(settings, {}) {} } }
    @Test fun keyFind() { KeyEar.heard.value = null; draw("key-find") { KeyPage(settings, true, {}) {} } }
    @Test fun keySet() { settings.actionKey = KeyIdentity(250, 0, "gpio-keys"); draw("key-set") { KeyPage(settings, true, {}) {} } }
    @Test fun keyHelp() = draw("key-help") { KeyHelpPage({}, "Nothing") }
    @Test fun keyHelpElsewhere() {
        draw("key-help-other") { KeyHelpPage({}, "Google") }
        compose.onNodeWithText("Essential", substring = true).assertDoesNotExist()
    }
    @Test fun news() = draw("news") { NewsPage {} }
    @Test fun style() = draw("style") { StylePage(settings) {} }
    @Test @Config(qualifiers = "+night") fun styleDark() = draw("style-dark") { StylePage(settings.apply { buttonStyle = ButtonStyle.Quiet }) {} }
    @Test fun welcome() = draw("setup1") { Welcome {} }
    @Test fun microphone() = draw("setup2") { AllowMicrophone(false) {} }
    @Test fun button() = draw("setup3") { AddButton(true, look, {}, {}) }
    @Test @Config(qualifiers = "+night") fun buttonDark() = draw("setup3-dark") { AddButton(true, look, {}, {}) }
    @Test fun blocked() = draw("setup3b") { Blocked(true) {} }
    @Test fun accounts() = draw("setup4") { Accounts(settings) {} }
    @Test fun tryIt() = draw("setup5") { TryIt(true, connected = true) {} }

    @Test @Config(qualifiers = "w320dp-h568dp", fontScale = 1.5f) fun smallPhoneLargeText() {
        draw("small") { AddButton(true, look, {}, {}) }
        compose.onNodeWithText("Agree and open settings").assertIsDisplayed()
        compose.onNodeWithText("Fields marked as passwords", substring = true).performScrollTo().assertIsDisplayed()
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
