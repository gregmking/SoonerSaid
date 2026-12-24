package com.gregmking.soonersaid

import org.junit.Assert.assertEquals
import org.junit.Test

class TidyTest {
    /** [whole] has the inserted text between bars: what is outside them is already in the field. */
    private fun fits(before: String, text: String, after: String, whole: String) = assertEquals(whole, before + Tidy.fit(text, before, after) + after)

    @Test fun `spaces go where writing needs them`() {
        fits("", "Hello.", "", "Hello.")
        fits("Hi.", "Hello.", "", "Hi. Hello.")
        fits("Hi. ", "Hello.", "", "Hi. Hello.")
        fits("the ", "quick", "fox", "the quick fox")
        fits("the", "quick", " fox", "the quick fox")
        fits("one\n", "two", "", "one\ntwo")
        fits("one", "\ntwo", "", "one\ntwo")
        fits("one", ", two", "", "one, two")
    }

    @Test fun `nothing comes between a mark and what it belongs to`() {
        fits("(", "yes", ")", "(yes)")
        fits("it was $", "50", "", "it was $50")
        fits("€", "50", "", "€50")
        fits("See you—", "maybe", "", "See you—maybe")
        fits("He said \"", "hello", "", "He said \"hello")
        fits("He said \"hi\"", "and left", "", "He said \"hi\" and left")
        fits("@", "dana", "", "@dana")
    }

    @Test fun `scripts without spaces get none`() {
        fits("はい。", "こんにちは。", "", "はい。こんにちは。")
        fits("我喜欢", "寿司", "和茶", "我喜欢寿司和茶")
        fits("I like", "寿司", "", "I like 寿司")
        fits("네.", "안녕하세요.", "", "네. 안녕하세요.")
    }
}
