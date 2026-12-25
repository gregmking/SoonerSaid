package com.gregmking.soonersaid

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** The text next to the cursor, and what is selected. */
data class Around(val before: String, val after: String, val selected: String = "", val offset: Int = -1)

/** Where the text will go. The cleanup model reads this to fit its answer in; the app itself draws no conclusions from it. */
data class Place(
    /** The text on either side of the cursor. Empty where the app doesn't tell. */
    val before: String = "",
    val after: String = "",
    /** The app and the kind of field, in words. */
    val field: String = "",
    val oneLine: Boolean = false,
) {
    fun constrain(text: String) = if (oneLine) text.replace(Regex("""[\r\n\u2028\u2029]+"""), " ").trim() else text

    companion object {
        fun literal(type: Int): Boolean = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> (type and InputType.TYPE_MASK_VARIATION) in listOf(
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_URI,
            )
            else -> true
        }

        fun of(info: EditorInfo?, around: Around?) = Place(
            around?.before.orEmpty(), around?.after.orEmpty(), info?.let(::describe).orEmpty(), info != null && isOneLine(info),
        )

        private fun isOneLine(info: EditorInfo) = info.inputType != InputType.TYPE_NULL &&
            info.inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) == 0

        /** Android's codes for the field, put into words. */
        fun describe(info: EditorInfo): String {
            val variation = info.inputType and InputType.TYPE_MASK_VARIATION
            val kind = when (info.inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_NUMBER -> "number"
                InputType.TYPE_CLASS_PHONE -> "phone number"
                InputType.TYPE_CLASS_DATETIME -> "date or time"
                InputType.TYPE_CLASS_TEXT -> when (variation) {
                    InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> "email address"
                    InputType.TYPE_TEXT_VARIATION_URI -> "web address or search"
                    InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT -> "email subject"
                    InputType.TYPE_TEXT_VARIATION_PERSON_NAME -> "person's name"
                    InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS -> "postal address"
                    InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE -> "message"
                    InputType.TYPE_TEXT_VARIATION_FILTER -> "search"
                    else -> null
                }
                else -> null
            }
            val action = "search".takeIf { info.imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH && kind != "search" }
            val hint = info.hintText?.toString()?.trim()?.take(60)?.takeIf(String::isNotEmpty)?.let { "labelled \"$it\"" }
            return listOfNotNull(info.packageName, kind, action, if (isOneLine(info)) "one line" else "several lines", hint).joinToString()
        }
    }
}
