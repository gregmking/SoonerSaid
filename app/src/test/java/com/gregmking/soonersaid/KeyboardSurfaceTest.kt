package com.gregmking.soonersaid

import android.graphics.Rect
import android.graphics.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** With what a Nothing phone with Gboard told while the keyboard came and went. */
@RunWith(RobolectricTestRunner::class)
// Regions are empty without it.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37])
class KeyboardSurfaceTest {
    @Test fun `row stays local while its parent slides and resizes`() {
        val window = Rect(0, 0, 1260, 2638)
        val row = Rect(0, 2500, 1260, 2638)
        for (offset in listOf(162, 340, 720)) {
            val frame = Rect(window).apply { offset(0, offset) }
            val keys = Rect(0, 1528 + offset, 1260, 2638 + offset)
            val actual = slot(keys, frame, window, row, 3f, false)
            assertEquals(row, actual)
            assertNull(slot(keys, frame, window, Rect(0, 0, 10, 10), 3f, false))
        }
    }

    @Test fun `floating slot follows local region and stays inside parent`() {
        val frame = Rect(162, 108, 2800, 1260)
        val keys = Rect(1638, 146, 2635, 1096)
        assertEquals(Rect(1476, 844, 2473, 988), slot(keys, frame, Rect(0, 0, 2638, 1152), null, 3f, true))
    }

    private fun region(vararg rects: Rect) = Region().apply { for (each in rects) op(each, Region.Op.UNION) }

    @Test fun `finds a keyboard that floats`() {
        val floating = Rect(1638, 146, 2635, 1096)
        val strip = Rect(162, 1213, 2800, 1260)
        assertEquals(floating, keyboardIn(region(floating, strip)))
        // Something pops up beside it.
        assertEquals(floating, keyboardIn(region(floating, strip, Rect(1044, 911, 2617, 1085))))
    }

    @Test fun `finds a keyboard as wide as the screen`() {
        val docked = Rect(0, 1690, 1260, 2800)
        assertEquals(docked, keyboardIn(region(docked)))
        assertTrue(keyboardIn(Region()).isEmpty)
    }
}
