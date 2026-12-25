package com.gregmking.soonersaid

import android.content.Context
import android.content.SharedPreferences
import android.os.LocaleList
import androidx.core.content.edit
import java.time.YearMonth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Kept in the app's private storage and left out of backups (allowBackup is off), since it holds the API keys. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var elevenLabsKey: String
        get() = prefs.getString("elevenlabs_key", null).orEmpty()
        set(value) {
            if (value.trim() == elevenLabsKey) return
            // What is known about the account goes with its key.
            prefs.edit { putString("elevenlabs_key", value.trim()); remove("credits"); remove("no_credits"); remove("credits_wait"); remove("trouble") }
        }

    var groqKey: String
        get() = prefs.getString("groq_key", null).orEmpty()
        set(value) {
            if (value.trim() == groqKey) return
            prefs.edit { putString("groq_key", value.trim()); Cleaner.MODELS.forEach { remove("requests $it") }; remove("trouble") }
        }

    /** What went wrong with the last dictation, if anything. */
    var trouble: Trouble?
        get() = Trouble.entries.find { it.name == prefs.getString("trouble", null) }
        set(value) = prefs.edit { putString("trouble", value?.name) }

    /** The last answer about the ElevenLabs account, however old. */
    var credits: Credits?
        get() = prefs.getString("credits", null)?.let(Credits::fromJson)
        set(value) = prefs.edit { putString("credits", value?.toJson()) }

    /** Why the last question about the account went unanswered, or null if it didn't. */
    var noCredits: NoCredits?
        get() = NoCredits.entries.find { it.name == prefs.getString("no_credits", null) }
        set(value) = prefs.edit { putString("no_credits", value?.name) }

    /** The service isn't asked again before this. */
    var creditsWaitUntil: Long
        get() = prefs.getLong("credits_wait", 0)
        set(value) = prefs.edit { putLong("credits_wait", value) }

    /** What is left of a Groq [model]'s requests, or null if it hasn't said yet. */
    fun requests(model: String) = prefs.getString("requests $model", null)?.let(Requests::fromJson)

    /** Left out when [key] is no longer the one in use: it's about another account. */
    fun setRequests(key: String, model: String, requests: Requests) {
        if (key == groqKey) prefs.edit { putString("requests $model", requests.toJson()) }
    }

    /** Something new each time a setting changes, also when the keyboard button's service does it. */
    val changes: Flow<Unit> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    /** The language the user chose, in two letters, empty for any, or null to go by the phone's settings. */
    var language: String?
        get() = prefs.getString("language", null)?.let(Languages::code)
        set(value) = prefs.edit { if (value == null) remove("language") else putString("language", value) }

    /** What may be spoken. Empty when it can be anything. */
    val languages: List<String>
        get() = language?.let { listOf(it).filter(String::isNotEmpty) }
            ?: Languages.ofPhone(LocaleList.getDefault().run { List(size(), ::get) })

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

    val dictionary: List<String> get() = Terms.of(dictionaryText).used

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
