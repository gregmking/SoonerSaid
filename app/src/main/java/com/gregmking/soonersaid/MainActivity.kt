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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
        DictateActivity.offerShortcut(this)
        window.isNavigationBarContrastEnforced = false
        setContent { SoonerSaidTheme { App() } }
    }
}

enum class Screen { Welcome, Microphone, Button, Blocked, ConnectGemini, Try, Home, Recent, Style, Gemini, Ways, Key, KeyHelp }

@Composable
fun App() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val history = remember { History.of(context) }
    var settingUp by rememberSaveable { mutableStateOf(!settings.setUp) }
    var screen by rememberSaveable { mutableStateOf(if (settingUp) Screen.Welcome else Screen.Home) }
    /** Where trying it out was asked for. */
    var tryFrom by rememberSaveable { mutableStateOf(Screen.Home) }
    var micAllowed by remember { mutableStateOf(context.micAllowed()) }
    val connected by DictationService.connected.collectAsState()
    var buttonOn by remember { mutableStateOf(context.buttonOn()) }

    /** In setup, on to the next thing that isn't done yet. Afterwards these screens are visits from the main one. */
    fun next() {
        micAllowed = context.micAllowed()
        screen = when {
            !settingUp -> Screen.Home
            screen < Screen.Microphone && !micAllowed -> Screen.Microphone
            screen < Screen.Button && !buttonOn -> Screen.Button
            screen < Screen.ConnectGemini -> Screen.ConnectGemini
            screen < Screen.Try && buttonOn && micAllowed && settings.hasKey -> Screen.Try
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
            screen == Screen.Style || screen == Screen.Key -> Screen.Ways
            screen == Screen.KeyHelp -> Screen.Key
            screen == Screen.Try && !settingUp -> tryFrom
            !settingUp -> Screen.Home
            screen == Screen.Try -> Screen.ConnectGemini
            screen == Screen.ConnectGemini && !buttonOn -> Screen.Button
            screen == Screen.Button && !micAllowed -> Screen.Microphone
            else -> Screen.Welcome
        }
    }

    // Both are changed in Android's settings: coming back from there moves on.
    LifecycleResumeEffect(Unit) {
        micAllowed = context.micAllowed()
        buttonOn = context.buttonOn()
        if (buttonOn && (settingUp || connected) && (screen == Screen.Button || screen == Screen.Blocked) || micAllowed && screen == Screen.Microphone) next()
        onPauseOrDispose {}
    }
    BackHandler(screen != Screen.Home && screen != Screen.Welcome) { back() }

    when (screen) {
        Screen.Welcome -> Welcome(::next)
        Screen.Microphone -> AllowMicrophone(micAllowed, ::next)
        Screen.Button -> AddButton(settingUp, ButtonLook.of(context, settings.buttonStyle, dark = false), { screen = Screen.Blocked }, ::next)
        Screen.Blocked -> Blocked(settingUp, ::back)
        Screen.ConnectGemini -> ConnectGemini(settings, ::next)
        Screen.Try -> TryIt(settingUp, connected) { if (settingUp) next() else back() }
        Screen.Home -> {
            val hitch = when {
                !buttonOn -> Hitch.Button
                !connected -> Hitch.Disconnected
                !micAllowed -> Hitch.Microphone
                !settings.hasKey -> Hitch.Key
                else -> null
            }
            val said by history.said.collectAsState()
            val unsent by history.unsent.collectAsState()
            // Once nothing waits to be sent, there is nothing more to say about it.
            var trouble by remember { mutableStateOf(settings.trouble) }
            LaunchedEffect(settings) { settings.changes.collect { trouble = settings.trouble } }
            val visibleTrouble = trouble.takeUnless { it == Trouble.Offline && unsent.isEmpty() }
            Home(settings, hitch, recentLine(said, unsent.size), visibleTrouble) { tryFrom = Screen.Home; screen = it }
        }
        Screen.Recent -> RecentPage(history, { DictationService.sendNow() }, ::back)
        Screen.Style -> StylePage(settings, ::back)
        Screen.Gemini -> GeminiPage(settings, ::back)
        Screen.Ways -> WaysPage(settings, { screen = it }, ::back)
        Screen.Key -> KeyPage(settings, connected, { tryFrom = Screen.Key; screen = it }, ::back)
        Screen.KeyHelp -> KeyHelpPage(::back)
    }
}

private fun Context.micAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun Context.buttonOn(): Boolean {
    val name = ComponentName(this, DictationService::class.java)
    return SystemSettings.Secure.getString(contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == name }
}
