package com.gregmking.soonersaid

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** The text next to the cursor, and what is selected. */
data class Around(val before: String, val after: String, val selected: String = "", val offset: Int = -1)

class Place(private val oneLine: Boolean = false) {
    fun constrain(text: String) = if (oneLine) text.replace(Regex("""[\r\n\u2028\u2029]+"""), " ").trim() else text

    companion object {
        fun literal(type: Int): Boolean = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> (type and InputType.TYPE_MASK_VARIATION) in listOf(
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_URI,
            )
            else -> true
        }

        fun of(info: EditorInfo) = Place(isOneLine(info))

        private fun isOneLine(info: EditorInfo) = info.inputType != InputType.TYPE_NULL &&
            info.inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) == 0
    }
}
