package com.gregmking.soonersaid

import kotlin.math.abs

/**
 * Tells whether a cleaned-up transcript still has the speaker's own words. Punctuation and layout are the model's business;
 * this catches it answering, obeying, rewording, shortening or making things up, which all show in the same way: too much
 * that wasn't said, or too little of what was. Hard constraints in Fidelity apply before either model can be accepted.
 *
 * tools/evaluate.py does the same. tools/checks.json holds what both have to say about a number of answers.
 */
object Sense {
    enum class Verdict {
        Fine,
        /** A lot is gone, or a figure is another one. That is right when the speaker took it back, and wrong otherwise. */
        Doubtful,
        /** It isn't what was said. */
        Wrong,
    }

    /** Words, and single characters in scripts that don't put spaces between words. */
    private val word = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsThai}]|[\p{L}\p{M}\p{N}&&[^\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsThai}]]+(?:['’][\p{L}\p{M}]+)*""")

    /** More words in a row than filler, a false start or a small correction takes. */
    private const val LONG_GAP = 6

    fun words(text: String): List<String> = spans(text).map { it.second }

    /** The words, each with where it starts. */
    fun spans(text: String): List<Pair<Int, String>> = word.findAll(text).map { it.range.first to it.value.lowercase().replace("’", "'") }.toList()

    fun check(said: String, cleaned: String, terms: List<String> = emptyList()): Verdict {
        if (said == cleaned) return Verdict.Fine
        val from = words(said).map(::bare)
        val to = words(cleaned).map(::bare)
        if (from.size.toLong() * to.size > 5_000_000 || (from + to).any { it.length > 512 }) return Verdict.Wrong
        // Nothing left is right for "um". For more than that, the speaker must have taken it all back.
        if (to.isEmpty()) return if (from.size <= 3) Verdict.Fine else Verdict.Doubtful

        val heard = from.toSet() + from.zipWithNext { a, b -> a + b }
        val known = heard + terms.flatMap(::words).map(::bare)
        // Figures may have been said as words, so they are looked at apart.
        val added = to.count { it !in known && !isFigure(it) && heard.none { said -> alike(said, it) } }
        if (added > maxOf(1, to.size / 10)) return Verdict.Wrong

        val lost = lost(from, to)
        val missing = lost.count { it }
        val newFigures = to.filter(::isFigure).toMutableList().apply { from.forEach(::remove) }
        // "$25" stands for three words: one for each digit, and one for the sign.
        val spelled = newFigures.sumOf(String::length) + if (newFigures.isEmpty()) 0 else cleaned.count { it in "$€£¥₹%°" }
        if (missing == from.size && spelled < from.size) return Verdict.Wrong

        val changed = newFigures.isNotEmpty() && from.any { isFigure(it) && it !in to } && !sameDigits(from, newFigures)
        // Words lost here and there add up as well: that is how a shortened text looks.
        val few = (missing - spelled) * 10 > from.size * 6 || missing - spelled > LONG_GAP + from.size / 12
        return if (few || longestRun(lost) - spelled > LONG_GAP || changed) Verdict.Doubtful else Verdict.Fine
    }

    /** Whether two answers come down to the same, figures included: neither has a stretch of words the other lacks. */
    fun agree(one: String, other: String): Boolean {
        val a = words(one).map(::bare)
        val b = words(other).map(::bare)
        if (a.size.toLong() * b.size > 5_000_000) return false
        if (a.filter(::isFigure).sorted() != b.filter(::isFigure).sorted()) return false
        return a.size + b.size == 0 ||
            longestRun(lost(a, b)) <= 3 && longestRun(lost(b, a)) <= 3 && 4 * inOrder(a, b).count { it } >= a.size + b.size
    }

    private fun isFigure(word: String) = word.first().isDigit()

    /** "4 pm" may become "4:00 pm", and "555 0123" "5550123". */
    private fun sameDigits(said: List<String>, figures: List<String>): Boolean {
        fun digits(text: String) = text.filter(Char::isDigit)
        val all = digits(said.filter(::isFigure).joinToString(""))
        return figures.all { figure -> digits(figure).let { it in all || it.all { digit -> digit == '0' } } }
    }

    /** Which of [from]'s words didn't make it into [to]. What was said twice and is there once isn't lost. */
    private fun lost(from: List<String>, to: List<String>): BooleanArray {
        // Another form of a word stands for the word itself. A word made of two is looked up as its first half.
        val said = from.toSet()
        val halves = from.zipWithNext { a, b -> a + b to a }.toMap()
        val forms = to.toSet().associateWith { word -> if (word in said) word else halves[word] ?: said.find { alike(it, word) } ?: word }
        val written = to.map(forms::getValue)
        val there = inOrder(from, written)
        val pairs = written.zipWithNext().toSet()
        val again = from.zipWithNext().map { it in pairs }
        return BooleanArray(from.size) { !there[it] && again.getOrNull(it - 1) != true && again.getOrNull(it) != true }
    }

    private fun longestRun(lost: BooleanArray): Int {
        var run = 0
        return lost.maxOfOrNull { run = if (it) run + 1 else 0; run } ?: 0
    }

    /** Which of [from]'s words are in the longest run of words, not necessarily side by side, that it shares with [to]. */
    private fun inOrder(from: List<String>, to: List<String>): BooleanArray {
        val shared = BooleanArray(from.size)
        // What both start with needs no table, which keeps a long dictation quick.
        var start = 0
        while (start < from.size && start < to.size && from[start] == to[start]) shared[start++] = true
        val ids = HashMap<String, Int>()
        val a = IntArray(from.size - start) { ids.getOrPut(from[start + it]) { ids.size } }
        val b = IntArray(to.size - start) { ids.getOrPut(to[start + it]) { ids.size } }
        val best = Array(a.size + 1) { ShortArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            best[i][j] = if (a[i] == b[j]) (best[i + 1][j + 1] + 1).toShort() else maxOf(best[i + 1][j], best[i][j + 1])
        }
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) when {
            a[i] == b[j] -> { shared[start + i] = true; i++; j++ }
            best[i + 1][j] >= best[i][j + 1] -> i++
            else -> j++
        }
        return shared
    }

    private fun bare(word: String) = word.replace("'", "")

    /** Another form or spelling of the same word: "walk" and "walked", "cant" and "can't". Another figure is never that. */
    private fun alike(a: String, b: String): Boolean {
        if (a.length > 48 || b.length > 48 || isFigure(a) || isFigure(b)) return a == b
        val room = maxOf(a.length, b.length) / 3
        return room > 0 && abs(a.length - b.length) <= room && distance(a, b) <= room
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
