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

/** With what a Nothing phone with Gboard told while the keyboard slid in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NookTest {
    private val nook = Nook()
    private val screen = Rect(0, 0, 1260, 2800)
    private fun look(keyboard: IntRange, window: IntRange, guess: Boolean = true) =
        nook.look(Rect(0, keyboard.first, 1260, keyboard.last), Rect(0, window.first, 1260, window.last), screen, guess)

    @Test fun `stays put while the keyboard slides, whichever is told first`() {
        assertTrue(look(1690..2800, 162..2800))
        val atRest = Rect(0, 1528, 1260, 2638)
        assertEquals(atRest, nook.keyboard)
        assertFalse(look(2161..3271, 386..3024))
        assertFalse(look(1992..3102, 633..3271))
        assertFalse(look(1690..2800, 464..3102))
        assertFalse(look(1992..3102, 162..2800))
        assertEquals(atRest, nook.keyboard)
    }

    @Test fun `the first time, its bottom is known at once`() {
        assertFalse(look(2623..3733, 386..3024))
        assertEquals(2638, nook.keyboard?.bottom)
    }

    @Test fun `without a guess, waits until it stands still`() {
        assertFalse(look(2623..3733, 386..3024, guess = false))
        assertNull(nook.keyboard)
        assertTrue(look(1690..2800, 162..2800, guess = false))
        assertEquals(1528, nook.keyboard?.top)
    }
}
