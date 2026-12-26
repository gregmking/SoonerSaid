package com.gregmking.soonersaid

import com.gregmking.soonersaid.Outcome.Copy
import com.gregmking.soonersaid.Outcome.Insert
import com.gregmking.soonersaid.Outcome.Offer
import com.gregmking.soonersaid.Outcome.Refuse
import com.gregmking.soonersaid.Spot.Field
import com.gregmking.soonersaid.Spot.None
import com.gregmking.soonersaid.Spot.Private
import com.gregmking.soonersaid.Spot.Unknown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryTest {
    private fun of(start: Spot, stop: Spot, now: Spot, unchanged: Boolean = false) = decide(start, stop, now, unchanged, autoCopy = true)

    @Test fun `goes in the field it was started in, while that is as it was`() {
        assertEquals(Insert, of(Field, Field, Field, unchanged = true))
        assertEquals(Copy, of(Field, Field, Field))
        assertEquals(Copy, of(Field, None, None))
        assertEquals(Copy, of(Field, None, Field))
    }

    @Test fun `without one, goes in the field it was stopped in`() {
        assertEquals(Insert, of(None, Field, Field, unchanged = true))
        assertEquals(Copy, of(None, Field, Field))
    }

    @Test fun `without either, is copied, also when a field was tapped since`() {
        for (now in listOf(None, Field)) for (unchanged in listOf(true, false)) assertEquals(Copy, of(None, None, now, unchanged))
    }

    @Test fun `what is private is never copied by itself`() {
        assertEquals(Insert, of(Private, Private, Private, unchanged = true))
        for (other in listOf(None, Field, Private)) for (now in listOf(None, Field, Private)) {
            assertEquals(Offer, of(Private, other, now))
            assertEquals(Offer, of(other, Private, now))
        }
    }

    @Test fun `copying by itself can be turned off`() {
        assertEquals(Offer, decide(None, None, None, unchanged = false, autoCopy = false))
        assertEquals(Insert, decide(Field, Field, Field, unchanged = true, autoCopy = false))
    }

    @Test fun `no combination puts text where it doesn't belong`() {
        for (start in Spot.entries) for (stop in Spot.entries) for (now in Spot.entries) for (unchanged in listOf(true, false)) for (auto in listOf(true, false)) {
            val all = listOf(start, stop, now)
            val outcome = decide(start, stop, now, unchanged, auto)
            val where = "$all, unchanged $unchanged, auto $auto: $outcome"
            assertEquals(where, all.any { it.refused }, outcome == Refuse)
            if (outcome == Insert) assertTrue(where, unchanged && now.takesText && (if (start == None) stop else start).takesText && Unknown !in all)
            if (outcome == Copy) assertTrue(where, auto && Unknown !in all && start != Private && stop != Private)
        }
    }
}
