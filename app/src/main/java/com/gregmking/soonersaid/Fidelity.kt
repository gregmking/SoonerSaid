package com.gregmking.soonersaid

/** A second model cannot overrule a changed fact. Prefer the transcript on ambiguity. */
internal object Fidelity {
    private val signs = Regex("""(?<![\p{L}\p{N}])[-−+]\s*\d""")
    private val figures = Regex("""\d+""")
    private val decimal = Regex("""\d+[.,]\d{1,2}(?!\d)""")
    private val correction = Regex("""(?i)\b(scratch that|i mean|no[, ]+wait|no[, ]+actually|(?<=\d, )no(?=, \d)|make that)\b""")
    private val qualifiers = setOf("never", "maybe", "perhaps", "might", "probably", "possibly", "unless", "without")
    private val hesitation = setOf("um", "uh", "erm", "er", "hmm", "uhh", "umm")
    private val units = setOf("mg", "ml", "kg", "km", "mph", "cm", "mm", "gb", "mb", "am", "pm")
    private val currencies = "$€£¥₹%"

    private fun digits(text: String) = figures.findAll(text.replace(Regex("""(?<=\d):00\b"""), ""))
        .joinToString("") { it.value.map(Char::digitToInt).joinToString("") }

    // Compare common English number phrases in order, including mixed spoken and written forms.
    // Keep adjacent numbers separate until the last step so phone and time punctuation is optional.
    private val small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen"
        .split(" ").withIndex().associate { it.value to it.index } + ("oh" to 0)
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(" ")
        .withIndex().associate { it.value to (it.index + 2) * 10 }
    private val ordinal = "first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth"
        .split(" ").withIndex().associate { it.value to it.index + 1 }

    private fun spokenDigits(words: List<String>) = buildString {
        var i = 0
        fun pair(): Int? {
            val word = words.getOrNull(i) ?: return null
            val value = tens[word] ?: return small[word]?.also { i++ }
            i++
            val unit = small[words.getOrNull(i)]?.takeIf { it in 1..9 } ?: return value
            i++
            return value + unit
        }
        while (i < words.size) {
            val word = words[i]
            var value = pair()
            if (value == null) {
                i++
                when {
                    word in ordinal -> append(ordinal.getValue(word))
                    word == "half" -> append(5)
                    word.any(Char::isDigit) -> append(digits(word))
                }
                continue
            }
            if (words.getOrNull(i) == "hundred") {
                i++
                if (words.getOrNull(i) == "and") i++
                value = value * 100 + (pair() ?: 0)
            }
            if (words.getOrNull(i) == "thousand") {
                i++
                value *= 1000
            }
            append(value)
        }
    }

    private fun facts(words: List<String>) = words.mapNotNull {
        when {
            it == "not" || it == "cannot" || it.endsWith("n't") -> "not"
            it in qualifiers || it in units -> it
            else -> null
        }
    }

    fun preserves(source: String, result: String, terms: List<String> = emptyList()): Boolean {
        if (source == result) return true
        if (result.length > 3 * source.length + 100) return false
        val a = Sense.words(source)
        val b = Sense.words(result)
        if (result.isEmpty()) return a.isNotEmpty() && a.all { it in hesitation }
        if (result.isBlank()) return result.all { it == '\n' } && source.lowercase().trim(' ', '.') in setOf("new line", "new paragraph")
        if (b.size > a.size * 2 + 4) return false
        if (a != b && a.size == b.size && a.sorted() == b.sorted()) return false
        val corrected = correction.findAll(source).lastOrNull()?.let { source.substring(it.range.last + 1) }
        val effective = corrected?.let(Sense::words) ?: a
        if (facts(a) != facts(b) && facts(effective) != facts(b)) return false
        if ("i think" in source.lowercase() && "i think" !in result.lowercase() && corrected == null) return false
        val required = terms.flatMap(Sense::words).toSet()
        if (effective.any { it in required && it !in b }) return false
        val original = digits(source)
        if (original.isEmpty() && result.any(Char::isDigit)) {
            val spoken = spokenDigits(a)
            if (spoken.isNotEmpty() && spoken != spokenDigits(b) && (corrected == null || spokenDigits(effective) != spokenDigits(b))) return false
        }
        if (original.isNotEmpty()) {
            val actual = digits(result)
            if (original != actual && (corrected == null || digits(corrected) != actual)) return false
            if (source.filter { it in currencies } != result.filter { it in currencies } && source.any { it in currencies }) return false
            if (signs.findAll(source).map { it.value.first() }.toList() != signs.findAll(result).map { it.value.first() }.toList()) return false
            if (decimal.findAll(source).map { digits(it.value) }.toList() != decimal.findAll(result).map { digits(it.value) }.toList()) return false
        }
        return true
    }
}
