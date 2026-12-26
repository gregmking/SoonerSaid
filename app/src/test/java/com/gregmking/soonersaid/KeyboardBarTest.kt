package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.gregmking.soonersaid.KeyboardBar.Mode
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** Draws the keyboard's button in every state and style, into build/screens/bar.png, and presses it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w390dp-h844dp-420dpi")
class KeyboardBarTest {
    private val service = Robolectric.buildService(DictationService::class.java).get()
    private val settings = Settings(service)
    private val bar = KeyboardBar(service, settings)
    private val density = service.resources.displayMetrics.density
    private fun Int.px() = (this * density).toInt()

    private fun layOut(width: Int = 390, row: Int = 48) {
        bar.arrange(width.px(), row.px())
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec(dp.px(), View.MeasureSpec.EXACTLY)
        bar.strip.measure(exactly(width), exactly(row))
        bar.strip.layout(0, 0, bar.strip.measuredWidth, bar.strip.measuredHeight)
    }

    private val place get() = listOf(bar.button.translationX.toInt(), bar.button.top, bar.button.width, bar.button.height)

    @Test fun drawn() {
        val looks = ButtonStyle.entries.flatMap { listOf(it to false, it to true) }
        val sheet = Bitmap.createBitmap((Mode.entries.size * 160).px(), (looks.size * 60).px(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        looks.forEachIndexed { row, (style, dark) ->
            settings.buttonStyle = style
            settings.darkButton = dark
            Mode.entries.forEachIndexed { column, mode ->
                bar.mode = mode
                layOut(160)
                canvas.save()
                canvas.translate((column * 160).px().toFloat(), (row * 60).px().toFloat())
                canvas.clipRect(0, 0, 160.px(), 60.px())
                canvas.drawColor((if (dark) 0xFF1D1E22 else 0xFFE9EBF0).toInt())
                canvas.translate(0f, 6 * density)
                bar.strip.draw(canvas)
                canvas.restore()
            }
        }
        File("build/screens").apply { mkdirs() }.resolve("bar.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test fun `keeps its size and place whatever happens`() {
        for (width in listOf(240, 320, 390, 844)) {
            bar.mode = Mode.Ready
            layOut(width)
            val before = place
            assertEquals(listOf(56.px(), 44.px()), before.drop(2))
            assertTrue(before[0] >= 0 && before[0] + before[2] <= width.px())
            for (mode in Mode.entries) {
                bar.mode = mode
                layOut(width)
                assertEquals("$mode at $width", before, place)
            }
        }
    }

    @Test fun `stays clear of the keys in a low row`() {
        layOut(row = 36)
        assertEquals(32.px(), bar.button.height)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w390dp-h844dp-420dpi") fun `is at the other end where people read from right to left`() {
        layOut()
        assertEquals((390 - 64 - 56).px().toFloat(), bar.button.translationX, 2f)
    }

    @Test fun `says what a tap does`() {
        val said = Mode.entries.associateWith { bar.mode = it; bar.button.contentDescription to bar.button.isEnabled }
        assertEquals(service.getString(R.string.dictate) to true, said[Mode.Ready])
        assertEquals(service.getString(R.string.starting) to false, said[Mode.Starting])
        assertEquals(service.getString(R.string.stop) to true, said[Mode.Listening])
        assertEquals(service.getString(R.string.finishing) to false, said[Mode.Working])
        assertEquals(service.getString(R.string.retry) to true, said[Mode.Failed])
    }

    @Test fun `a slow double tap doesn't finish what it started`() {
        var taps = 0
        bar.onMain = { taps++ }
        layOut()
        bar.button.performClick()
        assertEquals(1, taps)
        bar.mode = Mode.Starting
        ShadowSystemClock.advanceBy(Duration.ofMillis(200))
        bar.mode = Mode.Listening
        ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        val down = SystemClock.uptimeMillis()
        bar.button.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 40f, 40f, 0))
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        bar.button.performClick() // Without a window, the click has to be made by hand.
        assertEquals(1, taps)
        bar.button.performClick()
        assertEquals(2, taps)
    }
}
