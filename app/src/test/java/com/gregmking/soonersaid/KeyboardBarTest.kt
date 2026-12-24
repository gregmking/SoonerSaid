package com.gregmking.soonersaid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        { starting(); text("Let’s change Saturday to Sunday. The forecast looks") },
        { starting(); text("The forecast looks awful"); working() },
        { note("Copied, ready to paste") },
        { failed("ElevenLabs limit reached") },
    )

    private fun layOut(expanded: Boolean) {
        fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
        bar.root.measure(exactly(if (expanded) 354 else 56), exactly(if (expanded) 48 else 44))
        bar.root.layout(0, 0, bar.root.measuredWidth, bar.root.measuredHeight)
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
                layOut(expanded = column > 0)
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
