package com.gregmking.soonersaid

/** The user's own words, one per line, as far as ElevenLabs takes them. One that it doesn't would fail the whole request. */
class Terms private constructor(val used: List<String>, val leftOut: List<String>) {
    companion object {
        private const val MOST = 100
        /** In all of them together. */
        private const val CHARACTERS = 1_000
        const val LONGEST = 50
        const val WORDS = 5

        fun of(text: String): Terms {
            var room = CHARACTERS
            var count = 0
            val (used, leftOut) = text.lines().map(String::trim).filter(String::isNotEmpty).distinct().partition {
                val fits = it.length <= LONGEST && it.split(Regex("\\s+")).size <= WORDS && count < MOST && it.length <= room
                if (fits) {
                    count++
                    room -= it.length
                }
                fits
            }
            return Terms(used, leftOut)
        }
    }
}
