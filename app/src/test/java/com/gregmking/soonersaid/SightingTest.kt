package com.gregmking.soonersaid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SightingTest {
    private val sighting = Sighting()

    @Test fun `relied on once seen, also when the button covers it`() {
        assertFalse(sighting.reliable)
        sighting.changed(seen = true, covered = false)
        assertTrue(sighting.reliable)
        sighting.changed(seen = false, covered = true)
        assertTrue(sighting.reliable)
        sighting.closed()
        assertFalse(sighting.reliable)
    }

    @Test fun `old news of a closed keyboard changes nothing while it slides in`() {
        sighting.changed(seen = true, covered = false)
        sighting.closed()
        assertTrue(sighting.reliable)
    }

    @Test fun `gone with nothing over it`() {
        sighting.changed(seen = true, covered = false)
        sighting.changed(seen = false, covered = false)
        assertFalse(sighting.reliable)
    }

    @Test fun `a new surface starts over`() {
        sighting.changed(seen = true, covered = false)
        sighting.reopened()
        sighting.closed()
        assertFalse(sighting.reliable)
    }
}
