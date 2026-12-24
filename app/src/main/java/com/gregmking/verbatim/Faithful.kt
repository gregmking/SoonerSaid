package com.gregmking.verbatim

/**
 * Decides whether a cleaned-up transcript still says exactly what was spoken. The cleanup model may only change
 * punctuation, capitals and layout; anything else is refused here, so a model that follows the words as an
 * instruction, answers them or sums them up can never reach the text field.
 */
object Faithful {
    /** Words, numbers (with their inner separators) and the symbols that carry meaning. Punctuation is left out. */
    private val token = Regex("""\p{L}[\p{L}\p{M}']*|\d+(?:[.,:]\d+)*|(?<!\S)[-−](?=\d)|[$€£¥%@#&+=/\\*]""")

    /** Sound the same, so choosing between them is spelling, not rewording. */
    private val homophones = listOf(
        setOf("their", "there", "they're"),
        setOf("your", "you're"),
        setOf("its", "it's"),
        setOf("whose", "who's"),
        setOf("to", "too"),
    )

    fun tokens(text: String): List<String> = token.findAll(text.replace('’', '\'')).map { it.value.lowercase() }.toList()

    fun saysTheSame(spoken: String, cleaned: String, dictionary: List<String> = emptyList()): Boolean {
        val from = tokens(spoken)
        val to = tokens(cleaned)
        val terms = dictionary.map(::tokens).filter { it.isNotEmpty() }
        // Every reachable pair of positions. Only valid matches advance, so it stays close to one path.
        val seen = HashSet<Long>()
        val open = ArrayDeque<Pair<Int, Int>>()
        fun visit(i: Int, j: Int) {
            if (seen.add(i.toLong() shl 32 or j.toLong())) open.addLast(i to j)
        }
        visit(0, 0)
        while (open.isNotEmpty()) {
            val (i, j) = open.removeLast()
            if (i == from.size && j == to.size) return true
            if (i == from.size || j == to.size) continue
            if (from[i] == to[j] || homophones.any { from[i] in it && to[j] in it }) visit(i + 1, j + 1)
            // "web site" and "website", either way round.
            for (n in 2..3) {
                if (joined(from, i, n) == to[j]) visit(i + n, j + 1)
                if (joined(to, j, n) == from[i]) visit(i + 1, j + n)
            }
            // A dictionary word may replace something that was misheard for it.
            for (term in terms) {
                if (j + term.size > to.size || to.subList(j, j + term.size) != term) continue
                val target = term.joinToString("")
                for (n in 1..4) {
                    val heard = joined(from, i, n) ?: break
                    if (soundsClose(heard, target)) visit(i + n, j + term.size)
                }
            }
        }
        return false
    }

    private fun joined(words: List<String>, start: Int, count: Int): String? {
        if (start + count > words.size) return null
        val part = words.subList(start, start + count)
        return part.joinToString("").takeIf { text -> text.all(Char::isLetterOrDigit) || count == 1 }
    }

    private fun soundsClose(heard: String, target: String): Boolean =
        heard == target || (target.length >= 4 && distance(heard, target) <= target.length / 2 - 1)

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
