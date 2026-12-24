package com.gregmking.soonersaid

import java.lang.Character.UnicodeScript

/** Puts a space between the text and what is around it, where writing needs one. The words themselves are [Cleaner]'s. */
object Tidy {
    fun fit(text: String, before: String, after: String): String {
        if (text.isEmpty()) return text
        val lead = before.isNotEmpty() && !before.last().isWhitespace() && !text.first().isWhitespace() &&
            !opens(before) && !closes(text.first()) && !(runsOn(before.last()) && runsOn(text.first()))
        val trail = after.isNotEmpty() && after.first().isLetterOrDigit() && !text.last().isWhitespace() &&
            !(runsOn(text.last()) && runsOn(after.first()))
        return (if (lead) " " else "") + text + if (trail) " " else ""
    }

    /** Whether [before] ends in something that is written right up against what follows, such as "(" or "$". */
    private fun opens(before: String): Boolean = when (Character.getType(before.last()).toByte()) {
        Character.START_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.CURRENCY_SYMBOL,
        Character.DASH_PUNCTUATION, Character.CONNECTOR_PUNCTUATION -> true
        // A straight quote opens when nothing is attached to its left.
        else -> before.last() in "/@#" || before.last() in "\"'" && before.getOrElse(before.length - 2) { ' ' }.isWhitespace()
    }

    private fun closes(first: Char) = first in ".,;:!?…" || when (Character.getType(first).toByte()) {
        Character.END_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION -> true
        else -> false
    }

    /** Scripts written without spaces between words, and their punctuation. */
    private fun runsOn(char: Char) = when (UnicodeScript.of(char.code)) {
        UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.THAI, UnicodeScript.LAO,
        UnicodeScript.KHMER, UnicodeScript.MYANMAR -> true
        else -> Character.UnicodeBlock.of(char) in listOf(
            Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION, Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS,
        )
    }
}
