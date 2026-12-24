package com.gregmking.soonersaid

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** A page of one color that scrolls when it has to, with [foot] at the bottom of the screen when it doesn't. */
@Composable
private fun Page(ground: Color, ink: Color, foot: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    SystemBars(ground, ground)
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(Modifier.fillMaxSize().background(ground).safeDrawingPadding().padding(horizontal = 24.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), content = content)
            Column(Modifier.padding(bottom = 16.dp), content = foot)
        }
    }
}

@Composable
fun Welcome(next: () -> Unit) {
    SystemBars(Blue, Blue)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Blue)) {
            Quote(true, 290.dp, Pink, Modifier.offset((-70).dp, 90.dp))
            Column(
                Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(24.dp),
                Arrangement.spacedBy(18.dp),
            ) {
                Title("Sooner Said", size = 72)
                Text(
                    "Talk, and it types what you said, in your own words. It works with the keyboard you already use.",
                    fontSize = 20.sp, lineHeight = 28.sp,
                )
                Spacer(Modifier.height(4.dp))
                BigButton("Set up", color = Pink, onColor = Ink, onClick = next)
            }
        }
    }
}

@Composable
fun AllowMicrophone(allowed: Boolean, next: () -> Unit) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    // Android stops asking after a second no, and then only its settings can change it.
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) next() else refused = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
    }
    Page(Pink, Ink, foot = {
        when {
            allowed -> BigButton("Continue", onClick = next)
            refused -> BigButton("Allow it in Android’s settings") { context.openAppInfo() }
            else -> BigButton("Allow microphone") { ask.launch(Manifest.permission.RECORD_AUDIO) }
        }
    }) {
        Progress(1, Blue, Color.White)
        Row(Modifier.fillMaxWidth().padding(vertical = 96.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Quote(true, 64.dp, Blue)
            Glyph(R.drawable.ic_mic, Ink, Modifier.padding(top = 16.dp).size(136.dp))
            Quote(false, 64.dp, Blue)
        }
        Title("Allow the microphone")
        Spacer(Modifier.height(16.dp))
        Text("Sooner Said records only between the two quote marks: from when you tap the first until you tap the second.")
    }
}

@Composable
fun AddButton(settingUp: Boolean, look: ButtonLook, blocked: () -> Unit, skip: () -> Unit) {
    val context = LocalContext.current
    val p = palette
    SystemBars(Blue, p.ground)
    Column(Modifier.fillMaxSize().background(p.ground)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().background(Blue).safeTop().padding(horizontal = 24.dp).padding(top = 16.dp)) {
                if (settingUp) Progress(2, Pink, Color(0xFF6473FF))
                Spacer(Modifier.height(26.dp))
                KeyboardEnd(dark = false, Modifier.clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))) { ButtonPicture(look, dark = false) }
            }
            Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp)) {
                Title("Add the button to your keyboard", size = 34)
                Text("Android calls this an accessibility service. Find Sooner Said in the list and switch it on.")
                Column {
                    Point("It can", "show its button, read the text next to the cursor and type what you say.")
                    Point(
                        "While you dictate,",
                        "your voice goes to ElevenLabs, or to Groq if that fails. What you said goes to Groq, with a little of the text around the cursor.",
                    )
                    Point("Password fields", "are never read.")
                }
            }
        }
        Column(Modifier.safeBottom().padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 8.dp)) {
            BigButton("Agree and open settings") { context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                QuietLink("Not now", onClick = skip)
                QuietLink("Android blocked it", onClick = blocked)
            }
        }
    }
}

@Composable
private fun Point(start: String, rest: String) {
    HorizontalDivider(color = palette.line)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(start) }
            append(" $rest")
        },
        Modifier.padding(vertical = 11.dp), fontSize = 15.sp, lineHeight = 21.sp,
    )
}

@Composable
fun Blocked(settingUp: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    Page(Pink, Ink, foot = {
        BigButton("Open App info") { context.openAppInfo() }
        QuietLink("Back", Modifier.fillMaxWidth(), Blue, back)
    }) {
        if (settingUp) Progress(2, Blue, Color.White)
        Spacer(Modifier.height(44.dp))
        Title("If Android blocked it")
        Spacer(Modifier.height(16.dp))
        Text("Android restricts this setting for apps that didn’t come from an app store. You can allow it once.")
        Spacer(Modifier.height(28.dp))
        listOf(
            "Open Sooner Said’s App info page.", "Tap ⋮ at the top right.", "Choose “Allow restricted settings”.",
            "Come back and switch the button on.",
        ).forEachIndexed { index, step ->
            HorizontalDivider(thickness = 1.5.dp, color = Color(0xFFF2A3BF))
            Row(Modifier.padding(vertical = 15.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Text("${index + 1}", Modifier.width(26.dp), Blue, style = heavy(34))
                Text(step)
            }
        }
    }
}

@Composable
fun Accounts(settings: Settings, next: () -> Unit) {
    var ready by remember { mutableStateOf(settings.elevenLabsKey.isNotEmpty()) }
    val p = palette
    Page(p.ground, p.ink, foot = { if (ready) BigButton("Continue", onClick = next) else QuietLink("Not now", Modifier.fillMaxWidth(), onClick = next) }) {
        Progress(3, if (p.ground == Color.White) Blue else p.accent, p.line)
        Spacer(Modifier.height(36.dp))
        Title("Connect your accounts")
        Spacer(Modifier.height(14.dp))
        Text("Sooner Said uses your own keys. They stay on this phone and are left out of backups.")
        Spacer(Modifier.height(24.dp))
        Keys(settings) { ready = it }
    }
}

@Composable
fun Keys(settings: Settings, onReady: (Boolean) -> Unit = {}) = Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
    val links = LocalUriHandler.current
    Entry(settings.elevenLabsKey, "ElevenLabs key", "Required. Turns your speech into text.", KeyCheck.elevenLabs) {
        settings.elevenLabsKey = it
        onReady(it.isNotBlank())
    }
    Entry(settings.groqKey, "Groq key", "Recommended. Cleans up what you said, and transcribes when ElevenLabs can’t.", KeyCheck.groq) {
        settings.groqKey = it
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        QuietLink("Get an ElevenLabs key") { links.openUri("https://elevenlabs.io/app/settings/api-keys") }
        QuietLink("Get a Groq key") { links.openUri("https://console.groq.com/keys") }
    }
}

@Composable
fun Entry(initial: String, label: String, help: String, check: KeyCheck? = null, lines: Int = 1, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    val p = palette
    val secret = check != null
    // A key is tried out once it stops changing.
    var answer by remember { mutableStateOf<KeyCheck.Answer?>(null) }
    if (check != null) LaunchedEffect(value) {
        answer = null
        delay(700)
        if (value.isNotBlank()) answer = check.ask(value.trim())
    }
    val status = when (answer) {
        KeyCheck.Answer.Works -> "This key works."
        KeyCheck.Answer.Refused -> "${check?.service} doesn’t accept this key."
        KeyCheck.Answer.NoSpeech -> "This key isn’t allowed to turn speech into text. Turn on Speech to Text for it at ${check?.service}."
        null -> help
    }
    OutlinedTextField(
        value, { value = it; onChange(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, supportingText = { Text(status) }, isError = answer == KeyCheck.Answer.Refused || answer == KeyCheck.Answer.NoSpeech, singleLine = lines == 1, minLines = lines,
        textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(14.dp),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.field, unfocusedContainerColor = p.field),
    )
}

@Composable
fun TryIt(settingUp: Boolean, done: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val size = MaterialTheme.typography.bodyLarge.copy(color = Ink, fontSize = 20.sp, lineHeight = 28.sp)
    Page(Blue, Color.White, foot = {
        if (text.isEmpty()) QuietLink(if (settingUp) "Skip" else "Back", Modifier.fillMaxWidth(), Color.White, done)
        else BigButton("Done", color = Pink, onColor = Ink, onClick = done)
    }) {
        if (settingUp) Progress(4, Pink, Color(0xFF6473FF))
        Spacer(Modifier.height(32.dp))
        Title("Say something")
        Spacer(Modifier.height(22.dp))
        BasicTextField(
            text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), textStyle = size, cursorBrush = SolidColor(Blue),
            decorationBox = { field ->
                Box(Modifier.background(Color.White, RoundedCornerShape(22.dp)).padding(20.dp).heightIn(min = 112.dp).fillMaxWidth()) {
                    if (text.isEmpty()) Text(
                        "Tap the quote mark on your keyboard, talk, then tap the closing one.", style = size.copy(color = Color(0xFF555A70)),
                    )
                    field()
                }
            },
        )
        Spacer(Modifier.height(14.dp))
        Text("Hold the button to move it.", color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

fun android.content.Context.openAppInfo() =
    startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
