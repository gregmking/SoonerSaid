package com.gregmking.soonersaid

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

    /** The start of a list line: "- " or "2. ". */
    private val listMark = Regex("""^[ \t]*(?:[-•*]|(\d{1,2})[.)])[ \t]+""", RegexOption.MULTILINE)
    private const val BULLET = "\u0001"

    private val counting = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
    private val ordinals = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")

    private fun numberOf(word: String): Int? = word.toIntOrNull()
        ?: counting.indexOf(word).takeIf { it >= 0 }?.plus(1)
        ?: ordinals.indexOf(word.removeSuffix("ly")).takeIf { it >= 0 }?.plus(1)

    /** Whether items are counted aloud: "one bread, two milk", "first we eat, second we sleep". */
    fun countsAloud(text: String): Boolean {
        val numbers = tokens(text).mapNotNull(::numberOf)
        val one = numbers.indexOf(1)
        return one >= 0 && 2 in numbers.drop(one + 1)
    }

    /** Like [tokens], but list marks stay in, as BULLET with the item's number, if any. Null if the numbers don't count up. */
    private fun tokensWithListMarks(text: String): List<String>? {
        val out = mutableListOf<String>()
        var from = 0
        var last = 0
        for (mark in listMark.findAll(text)) {
            out += tokens(text.substring(from, mark.range.first))
            from = mark.range.last + 1
            val number = mark.groupValues[1]
            if (number.isNotEmpty()) {
                val value = number.toInt()
                if (value != 1 && value != last + 1) return null
                last = value
            }
            out += BULLET + number
        }
        return out + tokens(text.substring(from))
    }

    fun tokens(text: String): List<String> = token.findAll(text.replace('’', '\'')).map { it.value.lowercase() }.toList()

    fun saysTheSame(spoken: String, cleaned: String, dictionary: List<String> = emptyList()): Boolean {
        val from = tokens(spoken)
        val to = tokensWithListMarks(cleaned) ?: return false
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
            if (to[j].startsWith(BULLET)) {
                // The "and" before the last item goes when each item has its own line.
                if (from[i] == "and") visit(i + 1, j)
                val number = to[j].removePrefix(BULLET)
                if (number.isEmpty()) {
                    visit(i, j + 1)
                } else {
                    // A number has to have been said: "two", "second" or "number two".
                    val at = if (from[i] == "number" && i + 1 < from.size) i + 1 else i
                    if (numberOf(from[at]) == number.toInt()) visit(at + 1, j + 1)
                }
                continue
            }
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
