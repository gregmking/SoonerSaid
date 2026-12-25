package com.gregmking.soonersaid

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SenseTest {
    @Test fun `production fidelity guard accepts the reference dictations`() {
        val examples = JSONArray(File("../tools/cases.json").readText())
        val failures = mutableListOf<String>()
        for (index in 0 until examples.length()) examples.getJSONObject(index).run {
            val answer = if (has("example")) getString("example") else getJSONArray("want").getString(0)
            if (!Fidelity.preserves(getString("transcript"), answer, optString("words").split(","))) failures.add(getString("name"))
        }
        assertEquals(emptyList<String>(), failures)
    }

    /** tools/evaluate.py is held to the same list. */
    @Test fun `answers are judged as in the list`() {
        val checks = JSONArray(File("../tools/checks.json").readText())
        for (i in 0 until checks.length()) checks.getJSONObject(i).run {
            val terms = optJSONArray("terms")?.let { list -> List(list.length(), list::getString) }.orEmpty()
            assertEquals(getString("cleaned"), getString("verdict"), Sense.check(getString("said"), getString("cleaned"), terms).name)
        }
    }

    @Test fun `two answers agree when neither leaves out what the other has`() {
        assertTrue(Sense.agree("I'll get them.", "I will get them!"))
        assertTrue(Sense.agree("", ""))
        assertFalse(Sense.agree("Bought milk.", "I went to the shop and bought milk."))
        assertFalse(Sense.agree("Meet me at 4.", "Meet me at 5."))
        assertFalse(Sense.agree("", "See you Monday."))
    }

    @Test fun `words are compared without capitals and punctuation`() {
        assertEquals(Sense.words("Hey, it’s ME."), Sense.words("hey it's me"))
        assertEquals(4, Sense.words("東京です").size)
    }

    @Test(timeout = 5_000) fun `long text is quick to check`() {
        val text = (1..400).joinToString(" ") { "word$it another ${it * 7}thing said" }
        assertEquals(Sense.Verdict.Fine, Sense.check(text, text.replace("another", "other")))
    }
}
