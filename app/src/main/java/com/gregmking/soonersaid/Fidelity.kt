package com.gregmking.soonersaid

/**
 * Whether a cleaned-up transcript still has the figures, amounts, units and negations of the speaker. A second model cannot
 * overrule a changed one. What was said twice counts once, and a correction may take back what came right before it.
 * When in doubt, the transcript is typed as it is.
 */
internal object Fidelity {
    private val signs = Regex("""(?<![\p{L}\p{N}])[-−+]\s*\d""")
    private val decimal = Regex("""\d+[.,]\d{1,2}(?!\d)""")
    private val sentenceEnd = Regex("""[.!?]\s+|\n+""")
    private val takenBack = Regex("""(?i)\bscratch that[.!]?\s*$""")
    private val bullet = Regex("""(?m)^\s*[-•*] """)
    private val numbered = Regex("""(?m)^\s*(\d+)[.)] """)
    private val qualifiers = setOf("never", "maybe", "perhaps", "might", "probably", "possibly", "unless", "without")
    private val hesitation = setOf("um", "uh", "erm", "er", "hmm", "uhh", "umm")
    private val units = setOf("mg", "ml", "kg", "km", "mph", "cm", "mm", "gb", "mb").associateWith { it } + mapOf(
        "milligram" to "mg", "milliliter" to "ml", "millilitre" to "ml", "kilogram" to "kg", "kilo" to "kg", "kilometer" to "km",
        "kilometre" to "km", "centimeter" to "cm", "centimetre" to "cm", "millimeter" to "mm", "millimetre" to "mm",
        "gigabyte" to "gb", "megabyte" to "mb",
    ).flatMap { (name, unit) -> listOf(name to unit, name + "s" to unit) }
    private val currencies = mapOf(
        '$' to setOf("dollar", "dollars", "buck", "bucks"), '€' to setOf("euro", "euros"), '£' to setOf("pound", "pounds", "quid"),
        '¥' to setOf("yen", "yuan"), '₹' to setOf("rupee", "rupees"), '%' to setOf("percent", "cent"),
    )

    private val small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen"
        .split(" ").withIndex().associate { it.value to it.index }
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(" ")
        .withIndex().associate { it.value to (it.index + 2) * 10 }
    private val ordinal = "first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth"
        .split(" ").withIndex().associate { it.value to it.index + 1 } + ("thirtieth" to 30)

    /** The second kind are ordinary words too, unless another number follows. */
    private val correction = Regex(
        """(?i)\b(scratch that|i mean|no[, ]+wait|no[, ]+actually|make that)\b|(?<=, )(no|sorry|actually|well)(?=, (\p{L}+ ){0,2}([$€£¥₹]?\d|(""" +
            (small.keys + tens.keys + ordinal.keys).joinToString("|") + """)\b))""",
    )

    private fun isNumber(word: String?) = word != null && (word.any(Char::isDigit) || word in small || word in tens || word in ordinal)

    /** The same amount in the same form: "3 p.m.", "3pm" and "3:00 PM" are one. */
    private fun plain(text: String) = text
        .replace(Regex("""(?i)\b([ap])\.\s?m\b\.?"""), "$1m")
        .replace(Regex("""(?i)\bmiles (per|an) hour\b"""), "mph")
        .replace(Regex("""(?<=\d):00\b"""), "")
        .replace(Regex("""(?<=\d)(?=\p{L})"""), " ")

    /** Without the first of what was said twice in a row. A number alone may well be meant twice, as in a phone number. */
    private fun once(text: String): String {
        val words = Sense.spans(text).toMutableList()
        val left = StringBuilder(text)
        var at = 0
        while (at < words.size) {
            val length = (minOf(LONGEST_REPEAT, (words.size - at) / 2) downTo 1).find { length ->
                (0 until length).all { words[at + it].second == words[at + length + it].second } &&
                    (0 until length).any { !isNumber(words[at + it].second) }
            }
            if (length == null) {
                at++
                continue
            }
            val gone = words[at + length].first - words[at].first
            left.delete(words[at].first, words[at + length].first)
            repeat(length) { words.removeAt(at) }
            for (i in at until words.size) words[i] = words[i].first - gone to words[i].second
        }
        return left.toString()
    }

    /** Each number as digits, in order, whether it was written in figures or in words. */
    private fun numbers(text: String): List<String> = buildList {
        val words = Sense.words(text)
        var i = 0
        fun pair(): Int? {
            val word = words.getOrNull(i) ?: return null
            if (word == "oh" && (isNumber(words.getOrNull(i - 1)) || isNumber(words.getOrNull(i + 1)))) return 0.also { i++ }
            val value = tens[word] ?: return small[word]?.also { i++ }
            i++
            val next = words.getOrNull(i)
            val unit = (small[next] ?: ordinal[next])?.takeIf { it in 1..9 } ?: return value
            i++
            return value + unit
        }
        fun and() { if (words.getOrNull(i) == "and" && words.getOrNull(i + 1).let { it in small || it in tens }) i++ }
        fun hundreds(): Int? {
            val alone = words.getOrNull(i) == "hundred" && words.getOrNull(i - 1) == "a"
            val value = if (alone) 1 else pair() ?: return null
            if (words.getOrNull(i) != "hundred") return value
            i++
            and()
            return value * 100 + (pair() ?: 0)
        }
        while (i < words.size) {
            val word = words[i]
            val value = if (word == "thousand" && words.getOrNull(i - 1) == "a") 1 else hundreds()
            when {
                value != null && words.getOrNull(i) == "thousand" -> {
                    i++
                    and()
                    add("${value * 1000 + (hundreds() ?: 0)}")
                }
                value != null -> add("$value")
                else -> {
                    i++
                    when {
                        word in ordinal -> add("${ordinal[word]}")
                        word == "half" -> add("5")
                        word.any(Char::isDigit) -> add(word.filter(Char::isDigit).map(Char::digitToInt).joinToString(""))
                    }
                }
            }
        }
    }

    private fun facts(text: String): List<String> {
        val words = Sense.words(text)
        return words.mapIndexedNotNull { i, word ->
            when {
                word == "not" || word == "cannot" || word.endsWith("n't") -> "not"
                word in qualifiers -> word
                // "I am" is something else.
                word == "am" || word == "pm" -> word.takeIf { isNumber(words.getOrNull(i - 1)) || words.getOrNull(i - 1) == "o'clock" }
                else -> units[word]
            }
        }
    }

    /** Part of what was said: what [stands], and what the correction after it may have taken back. */
    private class Part(val stands: String, val open: String)

    /** A correction reaches back to the start of its sentence. Only "scratch that" may take back more. */
    private fun parts(text: String): List<Part> = buildList {
        var from = 0
        for (found in correction.findAll(text)) {
            val part = text.substring(from, found.range.first)
            val start = if (found.value.equals("scratch that", true)) 0
            else sentenceEnd.findAll(part).lastOrNull { part.substring(it.range.last + 1).isNotBlank() }?.let { it.range.last + 1 } ?: 0
            add(Part(part.take(start), part.drop(start)))
            from = found.range.last + 1
        }
        add(Part(text.substring(from), ""))
    }

    /**
     * Whether [found] is what [said] comes down to, with any number of things gone from the end of what may be taken back.
     * Compared as one text, as digits go together in more than one way.
     */
    private fun comesTo(said: List<Pair<List<String>, List<String>>>, found: List<String>): Boolean {
        val whole = found.joinToString("")
        /** How far into it the parts so far can reach. */
        var reached = setOf(0)
        for ((stands, open) in said) {
            val fixed = stands.joinToString("")
            reached = reached.filter { whole.startsWith(fixed, it) }.flatMapTo(HashSet()) { from ->
                var at = from + fixed.length
                val ends = mutableListOf(at)
                for (thing in open) {
                    if (!whole.startsWith(thing, at)) break
                    at += thing.length
                    ends += at
                }
                ends
            }
        }
        return whole.length in reached
    }

    /** Without the numbers of a list, which nobody has to say. */
    private fun unnumbered(text: String): String {
        val counted = numbered.findAll(text).map { it.groupValues[1] }.toList()
        return if (counted.isNotEmpty() && counted == List(counted.size) { "${it + 1}" }) text.replace(numbered, "") else text
    }

    fun preserves(source: String, result: String, terms: List<String> = emptyList()): Boolean {
        if (source == result) return true
        if (result.length > 3 * source.length + 100) return false
        val a = Sense.words(source)
        val b = Sense.words(result)
        if (result.isEmpty()) return a.isNotEmpty() && (a.all { it in hesitation } || takenBack.containsMatchIn(source))
        if (result.isBlank()) return result.all { it == '\n' } && source.lowercase().trim(' ', '.') in setOf("new line", "new paragraph")
        if (b.size > a.size * 2 + 4) return false
        if (a != b && a.size == b.size && a.sorted() == b.sorted()) return false

        val said = parts(once(plain(source)))
        val typed = once(plain(result.replace(bullet, "")))
        fun kept(of: (String) -> List<String>) = comesTo(said.map { of(it.stands) to of(it.open) }, of(typed))

        if (!kept(::facts)) return false
        if (said.size == 1 && "i think" in source.lowercase() && "i think" !in result.lowercase()) return false
        val required = terms.flatMap(Sense::words).toSet()
        if (Sense.words(said.last().stands).any { it in required && it !in b }) return false
        if ((source + result).any(Char::isDigit)) {
            if (!kept(::numbers) && !comesTo(said.map { numbers(it.stands) to numbers(it.open) }, numbers(unnumbered(typed)))) return false
        }
        if (source.any(Char::isDigit)) {
            // A sign that was said as a word is only a way to write it.
            val compared = currencies.filterValues { names -> a.none { it in names } }.keys
            if (source.any { it in currencies } && !kept { text -> text.filter { it in compared }.map(Char::toString) }) return false
            if (!kept { text -> signs.findAll(text).map { it.value.take(1) }.toList() }) return false
            if (!kept { text -> decimal.findAll(unnumbered(text)).map { it.value.filter(Char::isDigit) + ";" }.toList() }) return false
        }
        return true
    }

    /** In words. */
    private const val LONGEST_REPEAT = 25
}
