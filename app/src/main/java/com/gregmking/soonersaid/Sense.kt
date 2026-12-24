package com.gregmking.soonersaid

/**
 * Tells a cleaned-up transcript from anything else a model might say. Wording and layout are the model's business; this
 * only catches it answering, obeying, summarizing or making things up, which all show in the same way: too much that
 * wasn't said, or too little of what was. There are no rules about particular words here, and there shouldn't be.
 */
object Sense {
    /** Words, and single characters in scripts that don't put spaces between words. */
    private val word = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsThai}]|[\p{L}\p{M}\p{N}&&[^\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsThai}]]+(?:['’][\p{L}\p{M}]+)*""")

    fun words(text: String): List<String> = word.findAll(text).map { it.value.lowercase().replace("’", "'") }.toList()

    fun isCleanup(said: String, cleaned: String, terms: List<String> = emptyList()): Boolean {
        val from = words(said).map(::bare)
        val to = words(cleaned).map(::bare)
        // Nothing left is right for "um", and wrong for a paragraph.
        if (to.isEmpty()) return from.size <= 3

        val heard = from.toSet() + from.zipWithNext { a, b -> a + b }
        val known = heard + terms.flatMap(::words).map(::bare)
        // Figures may have been said as words, so they count neither for nor against.
        val added = to.count { it !in known && !it.first().isDigit() && heard.none { said -> alike(said, it) } }
        if (added > maxOf(1, to.size / 5)) return false

        val left = to.toSet() + to.zipWithNext { a, b -> a + b }
        val kept = from.count { it in left || left.any { word -> alike(it, word) } }
        return kept * 10 >= from.size * 3
    }

    private fun bare(word: String) = word.replace("'", "")

    /** Another form or spelling of the same word: "walk" and "walked", "cant" and "can't". */
    private fun alike(a: String, b: String): Boolean {
        val room = maxOf(a.length, b.length) / 3
        return room > 0 && kotlin.math.abs(a.length - b.length) <= room && distance(a, b) <= room
    }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                row[j] = minOf(row[j - 1] + 1, previous[j] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = row
        }
        return previous[b.length]
    }
}
