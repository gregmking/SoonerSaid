package com.gregmking.soonersaid

/** The small, predictable fixes that need no model. */
object Tidy {
    // Capitals only on the first letter, so an acronym such as UM is kept; "uh-huh" and "uh-oh" are words.
    private val hesitation = Regex(""",?\s*(?<![\p{L}\d'’-])([Uu]+h+m*|[Uu]m+|[Ee]r+m+)(?![\p{L}\d'’-])(,|…|\.{3})?""")

    /** Drops "um" and "uh". English only: "um" is a real word in German and Portuguese. */
    fun dropHesitations(text: String): String {
        val out = StringBuilder()
        var from = 0
        var capitalizeNext = false
        fun add(piece: String) {
            var part = piece
            if (out.isEmpty()) part = part.trimStart()
            // "Yes. Um. Okay": the sentence was only an "um", so its full stop goes too.
            if (from > 0 && (out.isEmpty() || out.last() in ".!?")) part = part.trimStart('.', ',', '!', '?').let {
                if (out.isEmpty()) it.trimStart() else it
            }
            if (capitalizeNext) {
                val at = part.indexOfFirst(Char::isLetterOrDigit)
                if (at >= 0) {
                    part = part.replaceRange(at, at + 1, part[at].uppercase())
                    capitalizeNext = false
                }
            }
            out.append(part)
        }
        for (match in hesitation.findAll(text)) {
            add(text.substring(from, match.range.first))
            from = match.range.last + 1
            if (match.groupValues[1].first().isUpperCase()) capitalizeNext = true
        }
        if (from == 0) return text.trim()
        add(text.substring(from))
        return out.toString().trim()
    }

    private val listLine = Regex("""[ \t]*(?:-|\d+\.)[ \t].*""")

    /** "Eggs" then "Cheese.": the full stop that ended the sentence goes when the items above have none. */
    fun evenList(text: String): String {
        val lines = text.lines().toMutableList()
        for (i in 1 until lines.size) {
            val endsList = i == lines.lastIndex || !listLine.matches(lines[i + 1])
            if (endsList && listLine.matches(lines[i]) && listLine.matches(lines[i - 1]) && lines[i - 1].last().isLetterOrDigit()) {
                lines[i] = lines[i].removeSuffix(".")
            }
        }
        return lines.joinToString("\n")
    }

    // Safe to put in lower case when they continue a sentence. Never names, and never "I".
    private val smallWords = setOf(
        "a", "an", "and", "are", "as", "at", "because", "but", "by", "for", "from", "if", "in", "is", "it", "of", "on",
        "or", "so", "that", "the", "then", "this", "to", "we", "when", "which", "with", "you",
    )

    /** Fits [text] between what is already in the field: spaces where needed, no capital in mid-sentence. */
    fun fit(text: String, before: String, after: String): String {
        if (text.isEmpty()) return text
        var result = text
        val lastWord = before.trimEnd(' ')
        val midSentence = lastWord.isNotEmpty() && (lastWord.last().isLetterOrDigit() || lastWord.last() in ",;")
        val first = result.takeWhile(Char::isLetter)
        if (midSentence && first.lowercase() in smallWords) result = first.lowercase() + result.drop(first.length)
        if (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"'“‘/@#" &&
            result.first() !in ".,;:!?)\n"
        ) result = " $result"
        if (after.isNotEmpty() && after.first().isLetterOrDigit()) result += " "
        return result
    }
}
