package com.gregmking.soonersaid

import org.junit.Assert.assertEquals
import org.junit.Test

class TidyTest {
    private fun drops(from: String, to: String) = assertEquals(to, Tidy.dropHesitations(from))

    @Test fun `hesitations go and everything else stays`() {
        drops("Um, I think so.", "I think so.")
        drops("Um, that works.", "That works.")
        drops("I, uh, think so.", "I think so.")
        drops("It's, um... fine.", "It's fine.")
        drops("Yes. Um, okay then.", "Yes. Okay then.")
        drops("Yes. Um. Okay.", "Yes. Okay.")
        drops("I went, um.", "I went.")
        drops("Um.", "")
        drops("Like, you know, basically.", "Like, you know, basically.")
        drops("Uh-huh, the UM campus, an umbrella, uh-oh.", "Uh-huh, the UM campus, an umbrella, uh-oh.")
        drops("Line one.\nLine two.", "Line one.\nLine two.")
    }

    @Test fun `a list ends the way its items do`() {
        assertEquals("Get:\n1. Eggs\n2. Cheese", Tidy.evenList("Get:\n1. Eggs\n2. Cheese."))
        assertEquals("1. Call him.\n2. Pay it.", Tidy.evenList("1. Call him.\n2. Pay it."))
        assertEquals("- a\n- b\n\nThat's all.", Tidy.evenList("- a\n- b.\n\nThat's all."))
        assertEquals("Fine.", Tidy.evenList("Fine."))
    }

    @Test fun `fits the text around it`() {
        assertEquals("Hello.", Tidy.fit("Hello.", "", ""))
        assertEquals(" Hello.", Tidy.fit("Hello.", "Hi.", ""))
        assertEquals("Hello.", Tidy.fit("Hello.", "Hi. ", ""))
        assertEquals(" and then", Tidy.fit("And then", "We left", ""))
        assertEquals(" I left", Tidy.fit("I left", "Then", ""))
        assertEquals(" Paris", Tidy.fit("Paris", "in", ""))
        assertEquals("quick ", Tidy.fit("quick", "the ", "fox"))
        assertEquals("yes", Tidy.fit("yes", "(", ")"))
    }
}
