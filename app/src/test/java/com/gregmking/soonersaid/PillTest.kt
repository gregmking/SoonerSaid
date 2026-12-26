package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import java.io.File
import java.time.Duration
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** Draws the pill in every state and style, into build/screens/pill.png, and presses it and its button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w390dp-h844dp-420dpi")
class PillTest {
    private val service = Robolectric.buildService(DictationService::class.java).get()
    private val settings = Settings(service)
    private var allowed = true
    private val pill = Pill(service, settings) { allowed }
    private val density = service.resources.displayMetrics.density
    private val pressed = ArrayList<String>()
    private fun Int.px() = (this * density).toInt()

    init {
        pill.drawnOnly = 390.px()
        pill.onFinish = { pressed += "finish" }
        pill.onCancel = { pressed += "cancel" }
    }

    private fun note(name: String): () -> Unit = { pressed += name }

    /** All but the one with nothing on the screen. */
    private val states = listOf<Pill.() -> Unit>(
        { starting() },
        { talk() },
        { talk(); working(); pass(800) },
        { offerCopy(note("copy"), note("dismiss")) },
        { canceled(note("undo"), note("dismiss")) },
        { failed(note("retry"), note("dismiss")) },
        { problem(R.string.no_microphone, note("dismiss")) },
        { problem(R.string.no_sound, note("dismiss")) },
    )
    private val moments = listOf<Pill.() -> Unit>({ idle() }, { listening() }, { working() }) + states.filterIndexed { i, _ -> i !in 1..2 }

    private val scrap = Canvas(Bitmap.createBitmap(400.px(), 104.px(), Bitmap.Config.ARGB_8888))

    private fun layOut() {
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec(dp.px(), View.MeasureSpec.EXACTLY)
        pill.view.measure(exactly(400), exactly(104))
        pill.view.layout(0, 0, pill.view.measuredWidth, pill.view.measuredHeight)
    }

    private fun pass(milliseconds: Long) = repeat((milliseconds / 20).toInt()) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(20))
        pill.step(20)
        layOut()
        pill.view.draw(scrap)
    }

    private fun move(milliseconds: Int) = repeat(milliseconds / 10) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(10))
        pill.step(10)
    }

    private fun Pill.talk() {
        starting()
        listening()
        repeat(40) {
            level(if (it < 3 || it in 22..29) 0.001f else 0.05f + 0.04f * (it % 3))
            pass(100)
        }
    }

    private val children get() = (0 until pill.view.childCount).map(pill.view::getChildAt)
    private val visible get() = children.filter { it.visibility == View.VISIBLE }
    private val round get() = children.last() as ImageButton
    private val plate get() = children[children.size - 2]
    private val hit get() = ReflectionHelpers.getField<Rect>(ReflectionHelpers.getField(pill, "window"), "hit")

    @Test fun drawn() {
        val looks = ButtonStyle.entries.flatMap { listOf(it to false, it to true) }
        val (wide, high) = 250 to 84
        val sheet = Bitmap.createBitmap((states.size * wide).px(), (looks.size * high).px(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        looks.forEachIndexed { row, (style, dark) ->
            settings.buttonStyle = style
            settings.darkButton = dark
            states.forEachIndexed { column, state ->
                pill.state()
                move(1000)
                layOut()
                canvas.save()
                canvas.translate((column * wide).px().toFloat(), (row * high).px().toFloat())
                canvas.clipRect(0, 0, wide.px(), high.px())
                canvas.drawColor((if (dark) 0xFF121317 else 0xFFFFFFFF).toInt())
                canvas.translate(0f, -10 * density)
                pill.view.draw(canvas)
                canvas.restore()
            }
        }
        File("build/screens").apply { mkdirs() }.resolve("pill.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test fun `is as wide as in the design`() {
        for ((i, state) in states.withIndex()) {
            pill.state()
            move(1000)
            val width = pill.whole.width() / density
            when (i) {
                4 -> {
                    layOut()
                    assertEquals(round.width.toFloat(), pill.view.pill.width())
                    assertEquals(round.height.toFloat(), pill.view.pill.height())
                    assertEquals(round.width, plate.width)
                    assertEquals(round.height, plate.height)
                }
                7 -> assertEquals(118f, width, 4f)
                6 -> assertTrue("$width", width > 112)
                else -> assertEquals("State $i", 112f, width, 0.5f)
            }
            assertEquals(10f, pill.whole.left / density, 0.5f)
        }
    }

    @Test fun `has words only for results and problems`() {
        for ((i, state) in states.withIndex()) {
            pill.state()
            move(1000)
            val words = visible.filterIsInstance<TextView>().map { it.text.toString() }.filter(String::isNotEmpty)
            val expected = when (i) {
                3 -> listOf("Copy")
                5 -> listOf("Not sent")
                6 -> listOf("No microphone")
                7 -> listOf("No sound")
                else -> emptyList()
            }
            assertEquals("State $i", expected, words)
        }
    }

    @Test fun `is read out only when the microphone is off`() {
        for ((i, state) in states.withIndex()) {
            pill.state()
            val expected = if (i < 3) View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE
            assertEquals("State $i", expected, plate.accessibilityLiveRegion)
            assertTrue(!plate.contentDescription.isNullOrEmpty())
        }
    }

    @Test fun `takes only the taps that are on it`() {
        for (state in states) {
            pill.state()
            move(1000)
            layOut()
            val seen = Rect(10.px(), plate.top, pill.whole.right.toInt(), plate.bottom)
            if (round.visibility == View.VISIBLE) seen.right = (round.translationX + round.width).toInt()
            assertEquals(seen, hit)
        }
        pill.idle()
        assertTrue("none once it leaves", hit.isEmpty)
    }

    @Test @Config(qualifiers = "w320dp-h568dp", fontScale = 2f) fun `fits a small phone with large text`() {
        pill.drawnOnly = 320.px()
        for ((i, state) in states.withIndex()) {
            pill.state()
            move(1000)
            layOut()
            assertTrue("$i: $hit", hit.right <= 320.px())
            for (text in visible.filterIsInstance<TextView>()) {
                assertTrue("$i: cut off", text.translationX >= pill.whole.left && text.translationX + text.width <= pill.whole.right)
            }
        }
    }

    @Test @Config(qualifiers = "ar-ldrtl-w390dp-h844dp-420dpi") fun `is at the left everywhere`() {
        pill.starting()
        assertEquals(10f, pill.whole.left / density, 0.5f)
    }

    /** Everything that can be seen: what it is, where, and how clearly. */
    private fun seen() = if (pill.view.alpha == 0f) emptySet() else visible.map {
        val name = if (it is TextView) "message ${it.text}" else it.contentDescription ?: "pen"
        "$name at ${it.translationX.toInt()}, ${it.layoutParams.width} wide, alpha ${it.alpha}, pressed ${it.isClickable}"
    }.toSet() + "pill ${pill.view.pill}, ${pill.view.color}"

    @Test fun `moves from anything to anything, also when interrupted`() {
        val goals = moments.map { pill.idle(); move(1000); it(pill); move(1000); seen() }
        for (from in moments) for ((to, goal) in moments zip goals) {
            pill.from()
            move(1000)
            val before = RectF(pill.view.pill)
            val alpha = pill.view.alpha
            pill.to()
            if (alpha > 0) assertEquals("The pill jumped", before, pill.view.pill)
            assertEquals(alpha, pill.view.alpha)
            move(1000)
            assertEquals(goal, seen())

            pill.from()
            move(70)
            pill.to()
            move(1000)
            assertEquals(goal, seen())
        }
    }

    @Test fun `never leaves the two ends it moves between, and nothing jumps`() {
        for ((i, from) in moments.withIndex()) for ((j, to) in moments.withIndex()) {
            if (i == 0 || j == 0) continue
            pill.from()
            move(1000)
            val start = pill.view.pill.width()
            var before = visible.associateWith { it.alpha }
            var width = start
            pill.to()
            val end = pill.whole.width()
            val range = minOf(start, end) - 0.5f..maxOf(start, end) + 0.5f
            repeat(125) {
                pill.step(8)
                val where = "From $i to $j, frame $it"
                val now = pill.view.pill.width()
                assertTrue("$where: $now in $range", now in range)
                assertTrue(where, abs(now - width) <= 0.12f * abs(end - start) + 1)
                val alphas = visible.associateWith { view -> view.alpha }
                for ((view, alpha) in alphas) assertTrue(where, abs(alpha - (before[view] ?: 0f)) < 0.15f)
                for ((_, alpha) in before - alphas.keys) assertTrue(where, alpha < 0.15f)
                before = alphas
                width = now
            }
            assertEquals(end, pill.view.pill.width())
        }
    }

    private fun tapBoth(): List<String> {
        pressed.clear()
        for (view in listOf(plate, round)) if (view.isClickable) view.performClick()
        return pressed.toList()
    }

    @Test fun `each tap does what it says`() {
        val expected = listOf(
            emptyList(), listOf("finish", "cancel"), listOf("cancel"),
            listOf("copy", "dismiss"), listOf("dismiss", "undo"), listOf("dismiss", "retry"), listOf("dismiss"), listOf("dismiss"),
        )
        for ((i, state) in states.withIndex()) {
            pill.state()
            move(1000)
            assertEquals("State $i", expected[i], tapBoth())
        }
    }

    @Test fun `finishing fades away immediately without an active touch target`() {
        pill.listening()
        move(1000)
        pill.working()
        pill.idle()
        assertTrue(hit.isEmpty)
        assertEquals(emptyList<String>(), tapBoth())
        move(70)
        assertEquals(0.5f, pill.view.alpha, 0.01f)
        move(80)
        assertEquals(0f, pill.view.alpha, 0.01f)
        assertTrue(hit.isEmpty)
    }

    @Test fun `what leaves can't be pressed`() {
        pill.canceled(note("undo"), note("dismiss"))
        move(1000)
        round.isPressed = true
        pill.idle()
        move(30)
        assertTrue(pill.view.alpha > 0)
        assertFalse(round.isPressed)
        round.performClick()
        assertEquals(emptyList<String>(), tapBoth())
        assertEquals(emptyList<String>(), pressed)
    }

    @Test fun `a tap counts for what was there when the finger came down`() {
        pill.listening()
        move(1000)
        layOut()
        val down = SystemClock.uptimeMillis()
        round.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 40f, 40f, 0))
        pill.canceled(note("undo"), note("dismiss"))
        round.performClick() // Without a window, the click has to be made by hand.
        assertEquals(emptyList<String>(), pressed)
        round.performClick()
        assertEquals(listOf("undo"), pressed)
    }

    @Test fun `one icon fades into another`() {
        pill.listening()
        move(1000)
        assertFalse(round.drawable is Swap)
        pill.canceled({}, {})
        assertTrue(round.drawable is Swap)
    }

    @Test fun `never shows on a locked phone`() {
        pill.offerCopy({}, {})
        move(1000)
        allowed = false
        pill.refresh()
        move(1000)
        assertEquals(0f, pill.view.alpha)
        pill.working()
        move(1000)
        assertEquals(0f, pill.view.alpha)
    }
}
