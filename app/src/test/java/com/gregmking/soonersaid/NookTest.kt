package com.gregmking.soonersaid

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With what a Nothing phone with Gboard told while the keyboard came and went. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NookTest {
    private val nook = Nook()
    private val screen = Rect(0, 0, 1260, 2800)
    private val size = Rect(0, 0, 1260, 2638)
    private val atRest = Rect(0, 1528, 1260, 2638)

    private fun look(keyboard: Rect, window: Rect, settled: Boolean = false, guess: Boolean = true) =
        nook.look(keyboard, window, size, screen, settled, guess)

    private fun look(keyboard: IntRange, window: IntRange, guess: Boolean = true) =
        look(Rect(0, keyboard.first, 1260, keyboard.last), Rect(0, window.first, 1260, window.last), guess = guess)

    @Test fun `stays put while the keyboard slides, whichever is told first`() {
        assertTrue(look(1690..2800, 162..2800))
        assertEquals(atRest, nook.keyboard)
        assertFalse(look(2161..3271, 386..3024))
        assertFalse(look(1992..3102, 633..3271))
        assertFalse(look(1690..2800, 464..3102))
        assertFalse(look(1992..3102, 162..2800))
        assertEquals(atRest, nook.keyboard)
    }

    @Test fun `stays put while the keyboard shrinks with an app that is swiped away`() {
        assertTrue(look(1690..2800, 162..2800))
        assertFalse(look(Rect(319, 1252, 941, 1800), Rect(154, 387, 1106, 2381)))
        assertFalse(look(Rect(319, 1252, 941, 1800), Rect(319, 498, 941, 1800)))
        assertFalse(look(Rect(507, 964, 752, 981), Rect(507, 667, 753, 1180)))
        // Even when the finger holds it there.
        assertFalse(look(Rect(319, 1252, 941, 1800), Rect(319, 498, 941, 1800), settled = true))
        assertEquals(atRest, nook.keyboard)
    }

    @Test fun `stays put while the keyboard grows with an app that opens`() {
        assertTrue(look(1690..2800, 162..2800))
        assertFalse(look(Rect(8, 2226, 1252, 2782), Rect(0, 162, 1260, 2800)))
        assertFalse(look(Rect(2, 1909, 1258, 3016), Rect(13, 400, 1247, 2985)))
        assertEquals(atRest, nook.keyboard)
    }

    @Test fun `a keyboard narrower than its window is believed once it has settled`() {
        val floating = Rect(300, 1500, 1200, 2300)
        assertFalse(look(floating, Rect(0, 162, 1260, 2800)))
        assertTrue(look(floating, Rect(0, 162, 1260, 2800), settled = true))
        assertEquals(Rect(300, 1338, 1200, 2138), nook.keyboard)
    }

    @Test fun `the first time, its bottom is known at once`() {
        assertFalse(look(Rect(5, 2309, 1255, 2789), Rect(13, 400, 1247, 2985)))
        assertEquals(size, nook.keyboard)
    }

    @Test fun `without a guess, waits until it stands still`() {
        assertFalse(look(2623..3733, 386..3024, guess = false))
        assertNull(nook.keyboard)
        assertTrue(look(1690..2800, 162..2800, guess = false))
        assertEquals(1528, nook.keyboard?.top)
    }
}
