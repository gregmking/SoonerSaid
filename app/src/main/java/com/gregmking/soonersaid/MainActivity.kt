package com.gregmking.soonersaid

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent { SoonerSaidTheme { App() } }
    }
}

enum class Screen { Welcome, Microphone, Button, Blocked, Accounts, Try, Home, Words, Style, Languages }

@Composable
fun App() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var settingUp by rememberSaveable { mutableStateOf(!settings.setUp) }
    var screen by rememberSaveable { mutableStateOf(if (settingUp) Screen.Welcome else Screen.Home) }
    var micAllowed by remember { mutableStateOf(context.micAllowed()) }
    var buttonOn by remember { mutableStateOf(context.buttonOn()) }

    /** In setup, on to the next thing that isn't done yet. Afterwards these screens are visits from the main one. */
    fun next() {
        micAllowed = context.micAllowed()
        screen = when {
            !settingUp -> Screen.Home
            screen < Screen.Microphone && !micAllowed -> Screen.Microphone
            screen < Screen.Button && !buttonOn -> Screen.Button
            screen < Screen.Accounts -> Screen.Accounts
            screen < Screen.Try && buttonOn && micAllowed && settings.elevenLabsKey.isNotEmpty() -> Screen.Try
            else -> {
                settings.setUp = true
                settingUp = false
                Screen.Home
            }
        }
    }

    fun back() {
        screen = when {
            screen == Screen.Blocked -> Screen.Button
            !settingUp -> Screen.Home
            screen == Screen.Try -> Screen.Accounts
            screen == Screen.Accounts && !buttonOn -> Screen.Button
            screen == Screen.Button && !micAllowed -> Screen.Microphone
            else -> Screen.Welcome
        }
    }

    // Both are changed in Android's settings: coming back from there moves on.
    LifecycleResumeEffect(Unit) {
        micAllowed = context.micAllowed()
        buttonOn = context.buttonOn()
        if (buttonOn && (screen == Screen.Button || screen == Screen.Blocked) || micAllowed && screen == Screen.Microphone) next()
        onPauseOrDispose {}
    }
    BackHandler(screen != Screen.Home && screen != Screen.Welcome) { back() }

    when (screen) {
        Screen.Welcome -> Welcome(::next)
        Screen.Microphone -> AllowMicrophone(micAllowed, ::next)
        Screen.Button -> AddButton(settingUp, ButtonLook.of(context, settings.buttonStyle, dark = false), { screen = Screen.Blocked }, ::next)
        Screen.Blocked -> Blocked(settingUp, ::back)
        Screen.Accounts -> Accounts(settings, ::next)
        Screen.Try -> TryIt(settingUp, ::next)
        Screen.Home -> {
            val hitch = when {
                !buttonOn -> Hitch.Button
                !micAllowed -> Hitch.Microphone
                settings.elevenLabsKey.isEmpty() -> Hitch.Key
                else -> null
            }
            Home(settings, hitch) { screen = it }
        }
        Screen.Words -> WordsPage(settings, ::back)
        Screen.Style -> StylePage(settings, ::back)
        Screen.Languages -> LanguagesPage(settings, ::back)
    }
}

private fun Context.micAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun Context.buttonOn(): Boolean {
    val name = ComponentName(this, DictationService::class.java)
    return SystemSettings.Secure.getString(contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == name }
}
