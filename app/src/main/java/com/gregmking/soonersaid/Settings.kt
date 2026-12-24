package com.gregmking.soonersaid

import android.content.Context
import androidx.core.content.edit
import java.time.YearMonth
import java.util.Locale

/** Kept in the app's private storage and left out of backups (allowBackup is off), since it holds the API keys. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var elevenLabsKey: String
        get() = prefs.getString("elevenlabs_key", null).orEmpty()
        set(value) = prefs.edit { putString("elevenlabs_key", value.trim()) }

    var groqKey: String
        get() = prefs.getString("groq_key", null).orEmpty()
        set(value) = prefs.edit { putString("groq_key", value.trim()) }

    /** Two-letter code, or empty to detect it. */
    var language: String
        get() = prefs.getString("language", null) ?: Locale.getDefault().language
        set(value) = prefs.edit { putString("language", value.trim().lowercase()) }

    var dropHesitations: Boolean
        get() = prefs.getBoolean("drop_hesitations", true)
        set(value) = prefs.edit { putBoolean("drop_hesitations", value) }

    /** Paragraphs and lists, where there is a Groq key. */
    var layout: Boolean
        get() = prefs.getBoolean("layout", true)
        set(value) = prefs.edit { putBoolean("layout", value) }

    var buttonStyle: ButtonStyle
        get() = ButtonStyle.entries.find { it.name == prefs.getString("button_style", null) } ?: ButtonStyle.Signature
        set(value) = prefs.edit { putString("button_style", value.name) }

    /** Phones set up before there was a guided setup already have a key. */
    var setUp: Boolean
        get() = prefs.getBoolean("set_up", elevenLabsKey.isNotEmpty())
        set(value) = prefs.edit { putBoolean("set_up", value) }

    /** Keyboards have themes of their own, and an app can't see which one is on: null follows the phone. */
    var darkButton: Boolean?
        get() = if (prefs.contains("dark_button")) prefs.getBoolean("dark_button", false) else null
        set(value) = prefs.edit { if (value == null) remove("dark_button") else putBoolean("dark_button", value) }

    /** One word or name per line. */
    var dictionaryText: String
        get() = prefs.getString("dictionary", null).orEmpty()
        set(value) = prefs.edit { putString("dictionary", value) }

    /** Within the live service's limits: 100 terms and 1,000 characters in all. */
    val dictionary: List<String>
        get() {
            var room = 1000
            return dictionaryText.lines().map(String::trim).filter { it.length in 1..50 }.distinct().take(100)
                .takeWhile { room -= it.length; room >= 0 }
        }

    /** Seconds recorded in the current calendar month. */
    val secondsThisMonth: Int
        get() = if (prefs.getString("month", null) == YearMonth.now().toString()) prefs.getInt("month_seconds", 0) else 0

    fun addSeconds(seconds: Int) {
        val total = secondsThisMonth + seconds
        prefs.edit { putString("month", YearMonth.now().toString()); putInt("month_seconds", total) }
    }

    /** Where the button was dragged to, in dp from its usual place. */
    var buttonOffset: Pair<Int, Int>
        get() = prefs.getInt("button_x", 0) to prefs.getInt("button_y", 0)
        set(value) = prefs.edit { putInt("button_x", value.first); putInt("button_y", value.second) }
}
