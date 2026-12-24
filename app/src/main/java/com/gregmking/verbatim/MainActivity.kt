package com.gregmking.verbatim

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            MaterialTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) {
                SetupScreen()
            }
        }
    }
}

@Composable
private fun SetupScreen() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var micAllowed by remember { mutableStateOf(false) }
    var buttonOn by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        micAllowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val name = ComponentName(context, DictationService::class.java)
        buttonOn = SystemSettings.Secure.getString(context.contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == name }
        onPauseOrDispose {}
    }
    val askForMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micAllowed = it }
    var explaining by rememberSaveable { mutableStateOf(false) }

    Scaffold { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text("Verbatim", style = MaterialTheme.typography.displaySmall)
            Step("Microphone", if (micAllowed) null else "Allow") { askForMic.launch(Manifest.permission.RECORD_AUDIO) }
            Step("Keyboard button", if (buttonOn) null else "Turn on") { explaining = true }

            Setting(settings.elevenLabsKey, "ElevenLabs API key", "Turns speech into text. Required.", secret = true) {
                settings.elevenLabsKey = it
            }
            Setting(settings.groqKey, "Groq API key", "Optional. Adds paragraphs and lists to longer dictation, never changing the words.", secret = true) {
                settings.groqKey = it
            }
            Setting(settings.dictionaryText, "Names and unusual words", "One per line", lines = 3) { settings.dictionaryText = it }
            Setting(settings.language, "Language", "Two-letter code, such as en. Empty detects it.") { settings.language = it }

            var dropHesitations by remember { mutableStateOf(settings.dropHesitations) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Leave out “um” and “uh” (English)", Modifier.weight(1f))
                Switch(dropHesitations, { dropHesitations = it; settings.dropHesitations = it })
            }

            var darkButton by remember { mutableStateOf(settings.darkButton) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Button color, to suit your keyboard")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val choices = listOf("Automatic" to null, "Light" to false, "Dark" to true)
                    choices.forEachIndexed { index, (name, value) ->
                        SegmentedButton(
                            selected = darkButton == value,
                            onClick = { darkButton = value; settings.darkButton = value },
                            shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                        ) { Text(name) }
                    }
                }
            }

            var sample by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(
                sample, { sample = it }, Modifier.fillMaxWidth(), minLines = 4, label = { Text("Try it here") },
                supportingText = { Text("Tap the microphone at the bottom left of the keyboard. Hold it to move it.") },
            )
        }
    }

    if (explaining) AlertDialog(
        onDismissRequest = { explaining = false },
        title = { Text("Turn on the keyboard button") },
        text = {
            Text(
                "Verbatim uses Android's accessibility service to show its button on your keyboard, read the text next to the " +
                    "cursor and type what you say.\n\nWhile you dictate, your voice and up to 50 characters before the cursor go to " +
                    "ElevenLabs. With a Groq key, longer transcripts go to Groq. Password fields are never read.",
            )
        },
        confirmButton = {
            TextButton({
                explaining = false
                context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))
            }) { Text("Agree and open settings") }
        },
        dismissButton = { TextButton({ explaining = false }) { Text("Not now") } },
    )
}

@Composable
private fun Step(name: String, action: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (action == null) Text("On", color = MaterialTheme.colorScheme.primary) else Button(onClick) { Text(action) }
    }
}

@Composable
private fun Setting(
    initial: String, label: String, help: String, secret: Boolean = false, lines: Int = 1, onChange: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    OutlinedTextField(
        value, { value = it; onChange(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, supportingText = { Text(help) }, singleLine = lines == 1, minLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
    )
}
