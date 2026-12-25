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
import android.widget.ImageButton
import android.widget.ImageView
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
        { failed() },
        { offer(KeyboardBar.Choice.Undo) {} },
        { offer(KeyboardBar.Choice.Copy) {} },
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
                ShadowSystemClock.advanceBy(Duration.ofMillis(200)) // One icon may be fading into another.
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

    @Test fun `has one size while dictating, and one for the rest`() {
        for ((i, state) in states.withIndex()) {
            bar.state()
            layOut()
            assertNear("State $i", if (i == 0) 56f else if (i < 5) 200f else 108f, width)
        }
    }

    @Test fun `has no words on it`() {
        for (state in states) {
            bar.state()
            for (i in 0 until bar.strip.childCount) assertFalse(bar.strip.getChildAt(i) is TextView)
        }
    }

    @Test fun `grows out of the button, where there is room`() {
        for (keyboard in listOf(240, 320, 390, 844)) for (state in states) {
            bar.idle()
            layOut(keyboard)
            val button = left
            bar.state()
            layOut(keyboard)
            val where = "Keyboard $keyboard, button at $button, bar at $left, $width wide"
            assertTrue(where, left > -0.5f && left + width < keyboard + 0.5f)
            assertNear(where, 64f, button)
            if (button + width < keyboard - 18) assertNear(where, button, left)
        }
    }

    @Test fun `stays clear of the keys`() {
        fun place() = (bar.strip.layoutParams as WindowManager.LayoutParams).run { y..y + height }
        fun at(top: Int, bottom: Int, width: Int = 390) = Rect(0, (top * density).toInt(), (width * density).toInt(), (bottom * density).toInt())
        bar.idle()
        val wide = at(500, 844).apply { right = service.resources.displayMetrics.widthPixels }
        bar.show(wide, settled = true)
        assertNear("Middle", 844 - 27f, (place().first + place().last) / 2 / density)
        assertNear("Height", 48f, (place().last - place().first) / density)
        // Below the keys there may be less room.
        bar.fit((36 * density).toInt())
        assertNear("Top", 844 - 38f, place().first / density)
        assertTrue(place().last <= wide.bottom)
        layOut()
        assertNear("Button", 32f, bar.strip.getChildAt(0).height / density)
        bar.fit((48 * density).toInt())
        // It floats, with a row of its own.
        val floating = at(300, 600, width = 332)
        bar.show(floating, settled = true)
        assertNear("Top", 600 - 48f, place().first / density)
        assertTrue(place().last <= floating.bottom)
        bar.release()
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
        "${it.contentDescription ?: "quote"} at ${it.translationX.toInt()}, ${it.layoutParams.width} wide, alpha ${it.alpha}, pressed ${it.isClickable}"
    }.toSet() + "bar ${bar.strip.bar}, ${bar.strip.color}"

    private fun move(milliseconds: Int) = repeat(milliseconds / 10) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(10))
        bar.step(10)
    }

    private val moments = states.filterIndexed { i, _ -> i !in listOf(2, 3, 4) } + listOf<KeyboardBar.() -> Unit>({ working() })

    @Test fun `moves from anything to anything, also when interrupted`() {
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

    /** Within a frame, nothing goes further than a spring would take it, or appears all at once. */
    @Test fun `nothing jumps on the way from anything to anything`() {
        class Seen(val x: Float, val alpha: Float)
        fun look(): Map<View, Seen> {
            val views = (0 until bar.strip.childCount).map(bar.strip::getChildAt)
            val all = views.filter { it.visibility == View.VISIBLE }.associateWith { Seen(it.translationX, it.alpha) }
            // At rest, the button has a quote mark of its own, in the middle.
            val button = views.first()
            val quote = views.first { it.contentDescription == null }
            val own = Seen(button.translationX + (button.layoutParams.width - (quote as ImageView).drawable.intrinsicWidth) / 2, 1f)
            return if (quote in all || button !in all || (button as ImageView).imageAlpha == 0) all else all + (quote to own)
        }
        for ((i, from) in moments.withIndex()) for ((j, to) in moments.withIndex()) {
            bar.from()
            layOut()
            val first = look()
            val bounds = RectF(bar.strip.bar)
            bar.to()
            var before = first
            var edges = RectF(bounds)
            val frames = ArrayList<Pair<Map<View, Seen>, RectF>>()
            repeat(125) {
                bar.step(8)
                frames += look() to RectF(bar.strip.bar)
            }
            val last = frames.last()
            for ((n, frame) in frames.withIndex()) {
                val where = "From $i to $j, frame $n"
                val (now, whole) = frame
                assertTrue(where, abs(whole.left - edges.left) <= 0.12f * abs(last.second.left - bounds.left) + 1)
                assertTrue(where, abs(whole.right - edges.right) <= 0.12f * abs(last.second.right - bounds.right) + 1)
                for ((view, shown) in now) {
                    val name = "$where, ${view.contentDescription ?: "quote"}"
                    val was = before[view]
                    if (was == null) {
                        assertTrue("$name appears", shown.alpha < 0.15f)
                        continue
                    }
                    assertTrue("$name: alpha ${was.alpha} to ${shown.alpha}", abs(shown.alpha - was.alpha) < 0.15f)
                    val all = abs((last.first[view] ?: continue).x - (first[view] ?: continue).x)
                    assertTrue("$name: ${was.x} to ${shown.x}", abs(shown.x - was.x) <= 0.12f * all + 1)
                }
                for ((view, was) in before - now.keys) assertTrue("$where, ${view.contentDescription ?: "quote"} vanishes at ${was.alpha}", was.alpha < 0.15f)
                before = now
                edges = whole
            }
        }
    }

    @Test fun `one offer fades into another`() {
        layOut()
        bar.offer(KeyboardBar.Choice.Undo) {}
        move(1000)
        fun icon(description: Int) = ArrayList<View>().also { bar.strip.findViewsWithText(it, service.getString(description), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single() as ImageButton
        assertFalse(icon(R.string.undo).drawable is Swap)
        bar.offer(KeyboardBar.Choice.Copy) {}
        assertTrue(icon(R.string.copy).drawable is Swap)
        bar.idle()
        move(1000)
        bar.offer(KeyboardBar.Choice.Undo) {}
        assertFalse(icon(R.string.undo).drawable is Swap)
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
        bar.offer(KeyboardBar.Choice.Undo) { undone++ }
        move(1000)
        val undo = ArrayList<View>().also { bar.strip.findViewsWithText(it, service.getString(R.string.undo), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single()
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
        bar.offer(KeyboardBar.Choice.Copy) {}
        bar.hide()
        letPass(1000)
        assertTrue(inWindow)
        bar.allow(false)
        bar.hide()
        letPass(1000)
        assertFalse(inWindow)

        bar.offer(KeyboardBar.Choice.Copy) {}
        letPass(1000)
        assertFalse(inWindow)
        bar.allow(true)
        bar.show(keyboard, settled = true)
        bar.offer(KeyboardBar.Choice.Copy) {}
        bar.hide()
        letPass(1000)
        assertFalse(inWindow)
    }

    @Test fun `grows out of the button again when the keyboard comes back`() {
        val keyboard = Rect(0, (500 * density).toInt(), (390 * density).toInt(), (844 * density).toInt())
        bar.idle()
        bar.show(keyboard, settled = true)
        var undone = 0
        bar.offer(KeyboardBar.Choice.Undo) { undone++ }
        letPass(1000)
        val full = bar.strip.bar.width()
        bar.hide()
        letPass(1000)
        assertFalse(inWindow)

        // Not while the keyboard still moves, or there would be two buttons.
        bar.show(Rect(keyboard).apply { offset(0, (300 * density).toInt()) }, settled = false)
        letPass(1000)
        bar.show(keyboard, settled = false)
        letPass(1000)
        assertTrue(inWindow)
        assertTrue(bar.strip.bar.width() < 72 * density)
        bar.show(keyboard, settled = true)
        assertTrue(bar.strip.bar.width() < 72 * density)
        letPass(1000)
        assertEquals(full, bar.strip.bar.width(), 1f)
        val undo = ArrayList<View>().also { bar.strip.findViewsWithText(it, service.getString(R.string.undo), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single()
        assertTrue(undo.performClick())
        assertEquals(1, undone)

        // By then there may be nothing left to show.
        bar.hide()
        letPass(1000)
        bar.show(keyboard, settled = false)
        bar.idle()
        bar.show(keyboard, settled = true)
        letPass(1000)
        assertTrue(bar.strip.bar.width() < 72 * density)
        bar.release()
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

    /** Draws every change, a frame below the other, into build/screens/motion-*.png: a picture for each place to start from. */
    @Test fun film() {
        val frames = listOf(0, 30, 60, 90, 120, 160, 200, 300)
        val (wide, high) = (226 * density).toInt() to (56 * density).toInt()
        for (from in moments.indices) {
            val sheet = Bitmap.createBitmap((moments.size - 1) * wide, frames.size * high, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(0xFFE9EBF0.toInt())
            (moments.indices - from).forEachIndexed { column, to ->
                bar.idle()
                layOut()
                moments[from](bar)
                layOut()
                ShadowSystemClock.advanceBy(Duration.ofMillis(200))
                moments[to](bar)
                var time = 0
                frames.forEachIndexed { row, at ->
                    move(at - time)
                    time = at
                    measure()
                    canvas.save()
                    canvas.translate(column * wide.toFloat(), row * high + 4 * density)
                    canvas.clipRect(0, 0, wide, high)
                    bar.strip.draw(canvas)
                    canvas.restore()
                }
            }
            File("build/screens").apply { mkdirs() }.resolve("motion-$from.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }

    private fun press(description: Int) {
        val found = ArrayList<View>()
        bar.strip.findViewsWithText(found, service.getString(description), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        found.single { it.visibility == View.VISIBLE && it.isEnabled }.performClick()
    }

    @Test fun `offers what can still be done, beside the button`() {
        var main = 0
        var undone = 0
        bar.onMain = { main++ }
        bar.offer(KeyboardBar.Choice.Undo) { undone++ }
        val undo = ArrayList<View>().also { bar.strip.findViewsWithText(it, service.getString(R.string.undo), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single()
        undo.performClick()
        press(R.string.dictate)
        assertEquals(1 to 1, undone to main)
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
        bar.failed(); press(R.string.retry)
        assertEquals(3 to 1, main to cancel)
    }
}
