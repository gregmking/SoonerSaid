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
    /** An app the user excluded, or a field that doesn't say which app it is in. */
    Excluded,
    /** There is no field, and Android doesn't say which app is in front. */
    Unknown;

    val takesText get() = this == Field || this == Private
    val refused get() = this == Password || this == Excluded

    companion object {
        fun of(info: EditorInfo?, excludes: (String) -> Boolean): Spot = when {
            info == null -> None
            info.packageName.isNullOrEmpty() || excludes(info.packageName) -> Excluded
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
