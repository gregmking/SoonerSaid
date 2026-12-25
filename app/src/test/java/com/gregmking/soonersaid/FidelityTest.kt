package com.gregmking.soonersaid

import org.junit.Assert.assertEquals
import org.junit.Test

class FidelityTest {
    private fun judged(expected: Boolean, vararg cases: Pair<String, String>) =
        assertEquals(emptyList<String>(), cases.filter { (said, typed) -> Fidelity.preserves(said, typed) != expected }.map { "${it.first} -> ${it.second}" })

    @Test fun `a stumble over a number or a no is not a fact`() = judged(
        true,
        "I don't, I don't want to go" to "I don't want to go.",
        "Let's meet at 3, at 3 on Friday" to "Let's meet at 3 on Friday.",
        "I am, I am running late" to "I am running late.",
        "Maybe we, maybe we should wait" to "Maybe we should wait.",
        "It costs $30, it costs $30 a month" to "It costs $30 a month.",
    )

    @Test fun `a correction only replaces what it corrects`() = judged(
        true,
        "The 5 of us are coming at 3, no wait, 4" to "The 5 of us are coming at 4.",
        "It was $30, no wait, $40" to "It was $40.",
        "I do not want the car. Meet me at 3. No, wait, 4." to "I do not want the car. Meet me at 4.",
        "Meet me at 3, sorry, 4" to "Meet me at 4.",
        "Meet me at 3, no, at 4" to "Meet me at 4.",
        "Table for 2, no wait, 3, at 6, no wait, 7" to "Table for 3 at 7.",
    )

    @Test(timeout = 5_000) fun `many corrections in a long dictation are followed`() {
        val said = (1..60).joinToString(" ") { "Item $it is not at shelf ${it + 1}, no wait, shelf ${it + 2}." }
        val typed = (1..60).joinToString(" ") { "Item $it is not at shelf ${it + 2}." }
        judged(true, said to typed)
        judged(false, said to typed.replace("shelf 40.", "shelf 41."))
    }

    @Test fun `lists may hold amounts`() = judged(
        true,
        "We need 2 apples, 3 pears and 4 plums" to "We need:\n- 2 apples\n- 3 pears\n- 4 plums",
        "First buy 2 apples, second buy 3 pears, third buy 4 plums" to "1. Buy 2 apples\n2. Buy 3 pears\n3. Buy 4 plums",
    )

    @Test fun `the same amount may be written another way`() = judged(
        true,
        "Come at 3 p.m." to "Come at 3 PM.",
        "Come at 3 PM" to "Come at 3pm.",
        "It weighs 5 kilograms" to "It weighs 5 kg.",
        "Chapter 3 has twelve pages" to "Chapter 3 has 12 pages.",
        "one thousand two hundred people" to "1,200 people",
        "It's $20 and five percent off" to "It's $20 and 5% off.",
    )

    @Test fun `a changed fact is still caught`() = judged(
        false,
        "I don't like it and I don't want it" to "I don't like it and I want it.",
        "Give 5 kilograms" to "Give 5 mg.",
        "It's 5 a.m." to "It's 5 PM.",
        "Call 555 5123" to "Call 55 5123.",
        "five five five one two" to "5512",
        "It was $30, no wait, $40" to "It was $30.",
        "Pay $20" to "Pay €20.",
        "It is -5 outside" to "It is 5 outside.",
        "We need 2 apples and 3 pears" to "We need:\n- 2 apples\n- 4 pears",
        "Chapter 3 has twelve pages" to "Chapter 3 has 13 pages.",
        "one thousand two hundred people" to "1,300 people",
        "I do not want the car. Meet me at 3, no wait, 4" to "I do want the car. Meet me at 4.",
        "Pay Sam 50. Meet me at 3. No, wait, 4" to "Meet me at 4.",
        "I don't want it, well, I want tea" to "I want it, well, I want tea.",
        "Bring 2 apples and 3 pears" to "1. Bring 2 apples\n3. Bring pears",
    )
}
