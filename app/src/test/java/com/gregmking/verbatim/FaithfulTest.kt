package com.gregmking.verbatim

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaithfulTest {
    private fun ok(spoken: String, cleaned: String, vararg terms: String) =
        assertTrue(cleaned, Faithful.saysTheSame(spoken, cleaned, terms.toList()))

    private fun refused(spoken: String, cleaned: String, vararg terms: String) =
        assertFalse(cleaned, Faithful.saysTheSame(spoken, cleaned, terms.toList()))

    @Test fun `punctuation, capitals and layout may change`() {
        ok("hey can you send it by friday thanks", "Hey, can you send it by Friday?\n\nThanks!")
        ok("we need milk eggs and bread", "We need:\n- milk\n- eggs\n- and bread")
        ok("don't go", "Don’t go.")
    }

    @Test fun `an instruction that was obeyed is refused`() {
        refused("make this shorter I went to the shop and bought milk", "I bought milk.")
        refused("write a poem about the sea", "The sea is wide, the sea is blue")
        refused("change Saturday to Sunday", "Sunday")
        refused("what is the capital of France", "What is the capital of France? Paris.")
    }

    @Test fun `added, dropped and swapped words are refused`() {
        refused("I can go", "I can't go.")
        refused("I really want it", "I want it.")
        refused("she walk home", "She walked home.")
        refused("I went and and left", "I went and left.")
        refused("meet at 3, no, 2", "Meet at 2.")
        refused("it costs 50", "It costs $50.")
        refused("it was 3.5", "It was 35.")
        refused("it was 5 below", "It was -5 below.")
        refused("one two", "")
    }

    @Test fun `spelling may change`() {
        ok("I think there late", "I think they're late.")
        ok("the web site is up", "The website is up.")
        ok("a follow up call", "A follow-up call.")
        ok("ask cuber netties about it", "Ask Kubernetes about it.", "Kubernetes")
        ok("tell mark hello", "Tell Marc hello.", "Marc")
        refused("tell mark hello", "Tell Marc hello.")
        refused("tell everybody hello", "Tell Marc hello.", "Marc")
    }

    @Test fun `long text is quick to check`() {
        val text = (1..5000).joinToString(" ") { "the the and to too" }
        ok(text, text.uppercase())
    }
}
