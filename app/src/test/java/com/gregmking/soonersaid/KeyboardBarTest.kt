package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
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
        { offer("Groq stepped in", "Undo" to {}, "Exact words" to {}) },
        { offer("Your saved dictation is ready", "Copy" to {}) },
    )

    private val scrap = Canvas(Bitmap.createBitmap((354 * density).toInt(), (48 * density).toInt(), Bitmap.Config.ARGB_8888))

    private fun layOut(width: Int) {
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
        bar.root.measure(exactly(width), exactly(if (width == 56) 44 else 48))
        bar.root.layout(0, 0, bar.root.measuredWidth, bar.root.measuredHeight)
    }

    /** Time goes by, and the bar is drawn as it does. */
    private fun pass(milliseconds: Long) = repeat((milliseconds / 20).toInt()) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(20))
        layOut(256)
        bar.root.draw(scrap)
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
        val sheet = Bitmap.createBitmap((states.size * 370 * density).toInt(), (looks.size * 60 * density).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        looks.forEachIndexed { row, (style, dark) ->
            settings.buttonStyle = style
            settings.darkButton = dark
            states.forEachIndexed { column, state ->
                bar.state()
                layOut(if (column == 0) 56 else if (column < 5 || column == 7) 256 else 354)
                canvas.save()
                canvas.translate(column * 370 * density, row * 60 * density)
                canvas.clipRect(0f, 0f, 370 * density, 60 * density)
                canvas.drawColor((if (dark) 0xFF1D1E22 else 0xFFE9EBF0).toInt())
                canvas.translate(8 * density, 6 * density)
                bar.root.draw(canvas)
                canvas.restore()
            }
        }
        File("build/screens").apply { mkdirs() }.resolve("bar.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun press(description: Int) {
        val found = ArrayList<View>()
        bar.root.findViewsWithText(found, service.getString(description), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        found.single { it.visibility == View.VISIBLE && it.isEnabled }.performClick()
    }

    @Test fun `offers what can still be done, beside the button`() {
        var main = 0
        val done = ArrayList<String>()
        bar.onMain = { main++ }
        bar.offer(null, "Undo" to { done += "undo" }, "Exact words" to { done += "exact" })
        fun choice(text: String) = ArrayList<View>().also { bar.root.findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.single()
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
        bar.note(""); press(R.string.dismiss)
        assertEquals(3 to 2, main to cancel)
    }
}
