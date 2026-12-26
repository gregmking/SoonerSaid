package com.gregmking.soonersaid

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** What the cursor is in, as far as dictation is concerned. */
internal enum class Spot {
    /** No field that takes text. */
    None,
    Field,
    /** The app asks keyboards not to remember what is typed there, as in a private browser tab. */
    Private,
    Password,
    /** Android could not report the focused window. */
    Unknown;

    val takesText get() = this == Field || this == Private
    val refused get() = this == Password

    companion object {
        fun of(info: EditorInfo?): Spot = when {
            info == null -> None
            isPassword(info.inputType) -> Password
            info.inputType == InputType.TYPE_NULL || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 -> Private
            else -> Field
        }

        private fun isPassword(type: Int): Boolean {
            val variation = type and InputType.TYPE_MASK_VARIATION
            return when (type and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }
    }
}
