package com.gregmking.soonersaid

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.io.IOException
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Kept in the app's private storage and left out of backups (allowBackup is off), since it holds the API key. */
class Settings(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("dictation", Context.MODE_PRIVATE)

    private val vault = Vault.of(context)
    val hasKey get() = prefs.contains(KEY)

    var geminiKey: String
        get() {
            val encoded = prefs.getString(KEY, null) ?: return ""
            return try {
                vault.decrypt(Base64.decode(encoded, Base64.NO_WRAP), KEY).decodeToString().takeIf(::validKey).orEmpty()
            } catch (_: IOException) {
                ""
            } catch (_: IllegalArgumentException) {
                ""
            }
        }
        set(value) {
            val key = value.trim()
            if (key.isNotEmpty() && !validKey(key)) return
            val encoded = try {
                if (key.isEmpty()) null else Base64.encodeToString(vault.encrypt(key.toByteArray(), KEY), Base64.NO_WRAP)
            } catch (_: IOException) {
                return
            }
            prefs.edit { putString(KEY, encoded); remove("trouble") }
        }

    private companion object { const val KEY = "gemini_key" }

    /** What went wrong with the last dictation, if anything. */
    var trouble: Trouble?
        get() = Trouble.entries.find { it.name == prefs.getString("trouble", null) }
        set(value) = prefs.edit { putString("trouble", value?.name) }

    /** Something new each time a setting changes, also when the keyboard button's service does it. */
    val changes: Flow<Unit> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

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

    /** Without a field to put it in, the text goes to the clipboard. When this is off, that takes a tap. */
    var autoCopy: Boolean
        get() = prefs.getBoolean("auto_copy", true)
        set(value) = prefs.edit { putBoolean("auto_copy", value) }

    private val positionKey get() = "button_position_${context.resources.configuration.orientation}"

    var buttonPosition: Float
        get() = prefs.getFloat(positionKey, 0f).coerceIn(0f, 1f)
        set(value) = prefs.edit { putFloat(positionKey, value.coerceIn(0f, 1f)) }

    var buttonStyle: ButtonStyle
        get() = ButtonStyle.entries.find { it.name == prefs.getString("button_style", null) } ?: ButtonStyle.Signature
        set(value) = prefs.edit { putString("button_style", value.name) }

    var setUp: Boolean
        get() = prefs.getBoolean("set_up", false)
        set(value) = prefs.edit { putBoolean("set_up", value) }

    /** Keyboards have themes of their own, and an app can't see which one is on: null follows the phone. */
    var darkButton: Boolean?
        get() = if (prefs.contains("dark_button")) prefs.getBoolean("dark_button", false) else null
        set(value) = prefs.edit { if (value == null) remove("dark_button") else putBoolean("dark_button", value) }
}

internal fun validKey(key: String) = key.length in 1..512 && key.all { it.code in 33..126 }
