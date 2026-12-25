package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import java.io.File
import java.time.Duration
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** Draws the bar in every state and style, into build/screens/bar.png, and presses its buttons. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-420dpi")
class KeyboardBarTest {
    private val service = Robolectric.buildService(DictationService::class.java).get()
    private val settings = Settings(service)
    private val bar = KeyboardBar(service, settings)
    private val density = service.resources.displayMetrics.density

    private val states = listOf<KeyboardBar.() -> Unit>(
        { idle() },
        { starting() },
        { talk() },
        { talk(); working(); pass(200) },
        { talk(); working(); pass(800) },
        { note("Copied, ready to paste") },
        { failed("Saved. ElevenLabs limit reached") },
        { offer(null, "Undo" to {}, "Exact words" to {}) },
        { offer("Cancelled", "Undo" to {}) },
        { remark("1 minute left") },
        { offer("Used Groq", "Undo" to {}, "Exact words" to {}) },
        { offer("Saved dictation ready", "Copy" to {}) },
    )

    private val scrap = Canvas(Bitmap.createBitmap((390 * density).toInt(), (48 * density).toInt(), Bitmap.Config.ARGB_8888))

    /** On a keyboard this wide, in dp. */
    private fun layOut(width: Int = 390) {
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
        bar.arrange(Rect(0, 0, (width * density).toInt(), (300 * density).toInt()))
        bar.strip.measure(exactly(width), exactly(48))
        bar.strip.layout(0, 0, bar.strip.measuredWidth, bar.strip.measuredHeight)
    }

    /** Time goes by, and the bar is drawn as it does. */
    private fun pass(milliseconds: Long) = repeat((milliseconds / 20).toInt()) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(20))
        layOut()
        bar.strip.draw(scrap)
    }

    /** Four seconds, with a pause for thought in the middle. */
    private fun talk() {
        bar.starting()
        bar.listening()
        repeat(40) {
            bar.level(if (it < 3 || it in 22..29) 0.001f else 0.05f + 0.04f * (it % 3))
            pass(100)
        }
    }

    @Test fun drawn() {
        val looks = ButtonStyle.entries.flatMap { listOf(it to false, it to true) }
        val sheet = Bitmap.createBitmap((states.size * 406 * density).toInt(), (looks.size * 60 * density).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        looks.forEachIndexed { row, (style, dark) ->
            settings.buttonStyle = style
            settings.darkButton = dark
            states.forEachIndexed { column, state ->
                bar.state()
                layOut()
                canvas.save()
                canvas.translate(column * 406 * density, row * 60 * density)
                canvas.clipRect(0f, 0f, 406 * density, 60 * density)
                canvas.drawColor((if (dark) 0xFF1D1E22 else 0xFFE9EBF0).toInt())
                canvas.translate(8 * density, 6 * density)
                bar.strip.draw(canvas)
                canvas.restore()
            }
        }
        File("build/screens").apply { mkdirs() }.resolve("bar.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun assertNear(message: String, expected: Float, actual: Float) = assertTrue("$message: $actual instead of $expected", abs(expected - actual) <= 2.5f)
    private val left get() = bar.strip.full.left / density
    private val width get() = bar.strip.full.width() / density

    @Test fun `is one size, but for long messages`() {
        val long = listOf(6, 10, 11)
        states.forEachIndexed { i, state ->
            bar.state()
            layOut()
            when (i) {
                0 -> assertNear("Button", 56f, width)
                in long -> assertTrue("State $i: $width", width in 245f..337f)
                else -> assertNear("State $i", 240f, width)
            }
        }
    }

    @Test fun `grows out of the button, to the side with room`() {
        for (keyboard in listOf(320, 390, 844)) for (offset in listOf(-40, 0, 60, 120, 250, 600)) for (state in states) {
            settings.buttonOffset = offset to 0
            bar.idle()
            layOut(keyboard)
            val button = left
            bar.state()
            layOut(keyboard)
            val where = "Keyboard $keyboard, button at $button, bar at $left, $width wide"
            assertTrue(where, left > -0.5f && left + width < keyboard + 0.5f)
            // Where there is room for it, the button is at one of its ends.
            val atEnd = abs(left - button) < 3 || abs(left + width - button - 56) < 3
            assertTrue(where, atEnd || width > maxOf(button + 56, keyboard - button) - 20)
        }
    }

    @Test @Config(qualifiers = "w320dp-h568dp", fontScale = 2f) fun `fits a small phone with large text`() {
        for (state in states) {
            bar.state()
            layOut(320)
            assertTrue("$left, $width", left >= 0 && left + width <= 320)
            for (i in 0 until bar.strip.childCount) bar.strip.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let {
                val right = (it.translationX + it.width) / density
                assertTrue("$i ends at $right, the bar at ${left + width}", right <= left + width + 1 && it.translationX / density >= left - 1)
            }
        }
    }

    private fun press(description: Int) {
        val found = ArrayList<View>()
        bar.strip.findViewsWithText(found, service.getString(description), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        found.single { it.visibility == View.VISIBLE && it.isEnabled }.performClick()
    }

    @Test fun `offers what can still be done, beside the button`() {
        var main = 0
        val done = ArrayList<String>()
        bar.onMain = { main++ }
        bar.offer(null, "Undo" to { done += "undo" }, "Exact words" to { done += "exact" })
        fun choice(text: String) = ArrayList<View>().also { bar.strip.findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.single()
        choice("Undo").performClick()
        choice("Exact words").performClick()
        press(R.string.dictate)
        assertEquals(listOf("undo", "exact") to 1, done to main)
        val undo = choice("Undo")
        bar.idle()
        assertEquals(View.GONE, undo.visibility)
    }

    @Test fun pressed() {
        var main = 0
        var cancel = 0
        bar.onMain = { main++ }
        bar.onCancel = { cancel++ }
        bar.idle(); press(R.string.dictate)
        bar.starting(); press(R.string.stop); press(R.string.cancel)
        bar.failed(""); press(R.string.retry)
        bar.note(""); bar.strip.performClick()
        assertEquals(3 to 2, main to cancel)
    }
}
