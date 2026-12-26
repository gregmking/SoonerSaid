package com.gregmking.soonersaid

import android.content.Context
import android.content.SharedPreferences
import android.os.LocaleList
import android.util.Base64
import java.io.IOException
import androidx.core.content.edit
import java.time.YearMonth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Kept in the app's private storage and left out of backups (allowBackup is off), since it holds the API keys. */
class Settings(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val vault = Vault.of(context)
    private val keys = mutableMapOf<String, Pair<String, String>>()

    @Synchronized
    private fun key(name: String): String {
        val encrypted = prefs.getString("protected_$name", null)
        if (encrypted == null) {
            val old = prefs.getString(name, null)?.takeIf(::validKey) ?: return ""
            store(name, old) {}
            return old
        }
        keys[name]?.takeIf { it.first == encrypted }?.let { return it.second }
        return try {
            val value = vault.decrypt(Base64.decode(encrypted, Base64.NO_WRAP), name).decodeToString()
            keys[name] = encrypted to value
            value.takeIf(::validKey).orEmpty()
        } catch (_: IOException) {
            ""
        } catch (_: IllegalArgumentException) {
            ""
        }
    }

    @Synchronized
    private fun store(name: String, value: String, reset: SharedPreferences.Editor.() -> Unit) {
        val encrypted = try {
            if (value.isBlank()) null else Base64.encodeToString(vault.encrypt(value.trim().toByteArray(), name), Base64.NO_WRAP)
        } catch (_: IOException) {
            return
        }
        keys.remove(name)
        prefs.edit {
            remove(name)
            putString("protected_$name", encrypted)
            reset()
        }
    }

    var elevenLabsKey: String
        get() = key("elevenlabs_key")
        set(value) {
            if (value.trim() == elevenLabsKey) return
            // What is known about the account goes with its key.
            store("elevenlabs_key", value) { remove("credits"); remove("no_credits"); remove("credits_wait"); remove("trouble") }
        }

    var groqKey: String
        get() = key("groq_key")
        set(value) {
            if (value.trim() == groqKey) return
            store("groq_key", value) { Cleaner.MODELS.forEach { remove("requests $it") }; remove("trouble") }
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

    var shareContext: Boolean
        get() = prefs.getBoolean("share_context", true)
        set(value) = prefs.edit { putBoolean("share_context", value) }

    /** Whether the user knows what came with 2.0, either from setup or from the page about it. */
    var told: Boolean
        get() = prefs.getBoolean("told_2", false)
        set(value) = prefs.edit { putBoolean("told_2", value) }

    /** The button on the phone that starts dictation, if one was chosen. */
    var actionKey: KeyIdentity?
        get() = KeyIdentity.parse(prefs.getString("action_key", null))
        set(value) = prefs.edit { putString("action_key", value?.toString()) }

    /** Hold to talk, or press to start and stop. */
    var actionHold: Boolean
        get() = actionCanHold && prefs.getBoolean("action_hold", true)
        set(value) = prefs.edit { putBoolean("action_hold", value) }

    var actionCanHold: Boolean
        get() = prefs.getBoolean("action_can_hold", true)
        set(value) = prefs.edit { putBoolean("action_can_hold", value) }

    /** Without a field to put it in, the text goes to the clipboard. When this is off, that takes a tap. Nothing is copied by itself unannounced. */
    var autoCopy: Boolean
        get() = prefs.getBoolean("auto_copy", told)
        set(value) = prefs.edit { putBoolean("auto_copy", value) }

    var excludedApps: String
        get() = prefs.getString("excluded_apps", "").orEmpty()
        set(value) = prefs.edit { putString("excluded_apps", value) }

    fun excludes(name: String) = excludedApps.lineSequence().any { it.trim() == name }

    private val positionKey get() = "button_position_${context.resources.configuration.orientation}"

    var buttonPosition: Float
        get() = prefs.getFloat(positionKey, 0f).coerceIn(0f, 1f)
        set(value) = prefs.edit { putFloat(positionKey, value.coerceIn(0f, 1f)) }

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

    fun addSamples(samples: Int) {
        val month = YearMonth.now().toString()
        val remainder = if (prefs.getString("month", null) == month) prefs.getInt("samples", 0) else 0
        val total = secondsThisMonth + (samples + remainder) / SAMPLE_RATE
        prefs.edit {
            putString("month", month)
            putInt("month_seconds", total)
            putInt("samples", (samples + remainder) % SAMPLE_RATE)
        }
    }
}

internal fun validKey(key: String) = key.length in 1..512 && key.all { it.code in 33..126 }
