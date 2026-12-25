package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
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
        bar.arrange(Rect(0, 0, (width * density).toInt(), (300 * density).toInt()))
        measure(width)
    }

    private fun measure(width: Int = 390) {
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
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
    private val left get() = bar.whole.left / density
    private val width get() = bar.whole.width() / density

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

    /** Everything that can be seen: what it is, where, and how clearly. */
    private fun seen() = (0 until bar.strip.childCount).map(bar.strip::getChildAt).filter { it.visibility == View.VISIBLE }.map {
        "${(it as? TextView)?.text ?: it.contentDescription ?: "quote"} at ${it.translationX.toInt()}, ${it.layoutParams.width} wide, alpha ${it.alpha}, pressed ${it.isClickable}"
    }.toSet() + "bar ${bar.strip.bar}, ${bar.strip.color}"

    private fun move(milliseconds: Int) = repeat(milliseconds / 10) { bar.step(10) }

    private val moments = states.filterIndexed { i, _ -> i !in listOf(2, 3, 4) } + listOf<KeyboardBar.() -> Unit>({ working() }, { working("Trying again…") })

    @Test fun `moves from anything to anything, also when interrupted`() {
        for (offset in listOf(0, 300)) {
            settings.buttonOffset = offset to 0
            layOut()
            val goals = moments.map { it(bar); layOut(); seen() }
            for (from in moments) for ((to, goal) in moments zip goals) {
                bar.from()
                layOut()
                val before = RectF(bar.strip.bar)
                bar.to()
                assertEquals("The bar jumped", before, bar.strip.bar)
                move(1000)
                assertEquals(goal, seen())

                bar.from()
                move(70)
                bar.to()
                move(1000)
                assertEquals(goal, seen())
            }
        }
    }

    @Test fun `never leaves the two ends it moves between`() {
        for (from in moments) for (to in moments) {
            bar.from()
            layOut()
            val start = bar.strip.bar.width()
            bar.to()
            val range = minOf(start, bar.whole.width()) - 0.5f..maxOf(start, bar.whole.width()) + 0.5f
            repeat(50) {
                bar.step(16)
                assertTrue("${bar.strip.bar.width()} in $range", bar.strip.bar.width() in range)
            }
            assertEquals(bar.whole, bar.strip.bar)
        }
    }

    @Test fun `a slow double tap is one too, and nothing stays pressed`() {
        var cancelled = 0
        bar.onCancel = { cancelled++ }
        layOut()
        bar.starting()
        layOut()
        val cross = ArrayList<View>().also { bar.strip.findViewsWithText(it, service.getString(R.string.cancel), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single()
        fun touch(action: Int, down: Long) = cross.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 40f, 40f, 0))
        val soon = SystemClock.uptimeMillis() + 300
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        touch(MotionEvent.ACTION_DOWN, soon)
        ShadowSystemClock.advanceBy(Duration.ofMillis(200))
        touch(MotionEvent.ACTION_UP, soon)
        // Without a window, the click has to be made by hand.
        cross.performClick()
        assertEquals(0, cancelled)
        cross.performClick()
        assertEquals(1, cancelled)

        cross.isPressed = true
        bar.idle()
        assertFalse(cross.isPressed)
    }

    @Test fun `what leaves can't be pressed`() {
        layOut()
        var undone = 0
        bar.offer("Cancelled", "Undo" to { undone++ })
        move(1000)
        val undo = ArrayList<View>().also { bar.strip.findViewsWithText(it, "Undo", View.FIND_VIEWS_WITH_TEXT) }.single()
        assertTrue(undo.isClickable)
        bar.idle()
        move(30)
        assertEquals(View.VISIBLE to false, undo.visibility to undo.isClickable)
        move(1000)
        assertEquals(View.GONE, undo.visibility)
    }

    private val inWindow get() = bar.strip.parent != null

    private fun letPass(milliseconds: Long) = ShadowLooper.idleMainLooper(milliseconds, TimeUnit.MILLISECONDS)

    @Test fun `outlasts the keyboard to say something, but not over a password`() {
        val keyboard = Rect(0, (500 * density).toInt(), (390 * density).toInt(), (844 * density).toInt())
        bar.idle()
        bar.show(keyboard, settled = true)
        assertTrue(inWindow)
        bar.hide()
        letPass(500)
        assertFalse(inWindow)

        bar.show(keyboard, settled = true)
        bar.working()
        bar.idle()
        bar.hide()
        bar.note("Copied, ready to paste")
        bar.hide()
        letPass(1000)
        assertTrue(inWindow)
        bar.allow(false)
        bar.hide()
        letPass(1000)
        assertFalse(inWindow)

        bar.note("Copied, ready to paste")
        letPass(1000)
        assertFalse(inWindow)
        bar.allow(true)
        bar.show(keyboard, settled = true)
        bar.note("Copied, ready to paste")
        bar.hide()
        letPass(1000)
        assertFalse(inWindow)
    }

    @Test fun `stays where it is when the keyboard slides away`() {
        val keyboard = Rect(0, (500 * density).toInt(), (390 * density).toInt(), (844 * density).toInt())
        fun place() = (bar.strip.layoutParams as WindowManager.LayoutParams).y
        bar.idle()
        bar.show(keyboard, settled = true)
        bar.starting()
        val before = place()
        bar.show(Rect(keyboard).apply { offset(0, (300 * density).toInt()) }, settled = false)
        assertEquals(before, place())
        // It shrinks along with an app that is swiped away.
        bar.show(Rect(keyboard).apply { inset(200, 200) }, settled = false)
        assertEquals(before, place())
        // Also when the finger holds it there.
        bar.show(Rect(keyboard).apply { inset(200, 200) }, settled = true)
        assertEquals(before, place())
        val higher = Rect(keyboard).apply { top -= 100; bottom -= 100 }
        bar.show(higher, settled = true)
        assertEquals(before, place())
        bar.rest(higher)
        assertEquals(before - 100, place())

        // The keyboard was sliding already when the button was tapped.
        bar.idle()
        move(1000)
        bar.show(Rect(keyboard).apply { offset(0, (300 * density).toInt()) }, settled = false)
        assertTrue(place() > before)
        bar.starting()
        assertEquals(before - 100, place())

        // Or shrinking.
        bar.idle()
        move(1000)
        bar.show(Rect(keyboard).apply { inset(200, 200) }, settled = true)
        assertTrue(place() < before - 100)
        bar.starting()
        assertEquals(before - 100, place())
        bar.release()
    }

    @Test fun `goes where the keyboard was when the phone is turned back`() {
        val keyboard = Rect(0, (500 * density).toInt(), (390 * density).toInt(), (844 * density).toInt())
        fun place() = (bar.strip.layoutParams as WindowManager.LayoutParams).run { listOf(x, y, width) }
        bar.idle()
        bar.show(keyboard, settled = true)
        bar.rest(keyboard)
        bar.starting()
        val before = place()
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land-420dpi")
        bar.turned()
        val turned = place()
        assertEquals((844 * density).toInt(), turned[2])
        assertTrue(turned[1] in 0..(390 * density).toInt())
        // Halfway through turning back, as a phone told it.
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port-420dpi")
        bar.show(Rect(-315, 1494, 1117, 2803), settled = false)
        assertEquals(before, place())
        bar.release()
    }

    @Test fun `a floating keyboard is without the picture while it is dragged`() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land-420dpi")
        val (wide, high) = (844 * density).toInt() to (390 * density).toInt()
        val floating = Rect(wide / 2, high / 8, wide - 50, high * 7 / 8)
        fun told(taps: Rect) = bar.keyboardIn(Region(taps)).also { bar.show(it, settled = false) }
        bar.idle()
        told(floating)
        bar.rest(floating)
        assertFalse(bar.dragged)
        // It shrinks with its app.
        told(Rect(floating.left, floating.top, floating.right - 80, floating.bottom - 60))
        assertFalse(bar.dragged)
        // It goes down as it closes.
        told(Rect(floating).apply { offset(0, 20) })
        assertFalse(bar.dragged)
        told(floating)
        val moved = Rect(floating).apply { offset(-300, 0) }
        told(moved)
        assertTrue(bar.dragged)
        // Let go: its window takes all taps for a while.
        assertEquals(moved, told(Rect(0, high / 12, wide, high)))
        assertTrue(bar.dragged)
        told(moved)
        bar.rest(moved)
        assertFalse(bar.dragged)
        // The next time it opens, all the window's taps say nothing about a drag.
        bar.hide()
        assertEquals(moved, told(Rect(0, high / 12, wide, high)))
        assertFalse(bar.dragged)
        bar.release()
    }

    @Test fun `a see-through button never shows behind a bar that moves`() {
        settings.buttonStyle = ButtonStyle.Quiet
        bar.idle()
        layOut()
        fun opaque() = Color.alpha(bar.strip.color) == 255
        bar.starting()
        repeat(100) {
            assertTrue(opaque())
            bar.step(8)
        }
        bar.idle()
        while (bar.strip.bar.width() > 72 * density) {
            assertTrue(opaque())
            bar.step(8)
        }
        move(1000)
        assertEquals(Color.TRANSPARENT, bar.strip.color)
    }

    /** Draws the changes, a frame below the other, into build/screens/motion.png. */
    @Test fun film() {
        val changes = listOf(0 to 1, 1 to 8, 8 to 0, 1 to 6, 6 to 0, 5 to 0, 1 to 7, 1 to 11)
        val frames = listOf(0, 30, 60, 100, 150, 200, 300, 500)
        val sheet = Bitmap.createBitmap((changes.size * 406 * density).toInt(), (frames.size * 60 * density).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(0xFFE9EBF0.toInt())
        changes.forEachIndexed { column, (from, to) ->
            bar.idle()
            layOut()
            states[from](bar)
            layOut()
            states[to](bar)
            var time = 0
            frames.forEachIndexed { row, at ->
                move(at - time)
                time = at
                measure()
                canvas.save()
                canvas.translate((column * 406 + 8) * density, (row * 60 + 6) * density)
                bar.strip.draw(canvas)
                canvas.restore()
            }
        }
        File("build/screens").apply { mkdirs() }.resolve("motion.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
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
        bar.starting()
        // A double tap on the button hits one of these.
        press(R.string.stop); press(R.string.cancel)
        assertEquals(1 to 0, main to cancel)
        ShadowSystemClock.advanceBy(Duration.ofMillis(400))
        press(R.string.stop); press(R.string.cancel)
        bar.failed(""); press(R.string.retry)
        bar.note(""); bar.strip.performClick()
        assertEquals(3 to 2, main to cancel)
    }
}
