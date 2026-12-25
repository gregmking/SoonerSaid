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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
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
                Title(stringResource(R.string.app_name), size = 72)
                Text(
                    stringResource(R.string.welcome_text),
                    fontSize = 20.sp, lineHeight = 28.sp,
                )
                Spacer(Modifier.height(4.dp))
                BigButton(stringResource(R.string.setup_start), color = Pink, onColor = Ink, onClick = next)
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
            allowed -> BigButton(stringResource(R.string.next_step), onClick = next)
            refused -> BigButton(stringResource(R.string.grant_settings)) { context.openAppInfo() }
            else -> BigButton(stringResource(R.string.grant_audio)) { ask.launch(Manifest.permission.RECORD_AUDIO) }
        }
    }) {
        Progress(1, Blue, Color.White)
        Row(Modifier.fillMaxWidth().padding(vertical = 96.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Quote(true, 64.dp, Blue)
            Glyph(R.drawable.ic_mic, Ink, Modifier.padding(top = 16.dp).size(136.dp))
            Quote(false, 64.dp, Blue)
        }
        Title(stringResource(R.string.audio_title))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.audio_detail))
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
                Title(stringResource(R.string.keyboard_title), size = 34)
                Text(stringResource(R.string.keyboard_instructions))
                Column {
                    Point(stringResource(R.string.permission_intent), stringResource(R.string.permission_detail))
                    Point(
                        stringResource(R.string.sharing_title),
                        stringResource(R.string.sharing_detail),
                    )
                    Point(stringResource(R.string.private_title), stringResource(R.string.private_detail))
                }
            }
        }
        Column(Modifier.safeBottom().padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 8.dp)) {
            BigButton(stringResource(R.string.agree)) { context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                QuietLink(stringResource(R.string.later), onClick = skip)
                QuietLink(stringResource(R.string.blocked), onClick = blocked)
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
        BigButton(stringResource(R.string.app_info)) { context.openAppInfo() }
        QuietLink(stringResource(R.string.back), Modifier.fillMaxWidth(), Blue, back)
    }) {
        if (settingUp) Progress(2, Blue, Color.White)
        Spacer(Modifier.height(44.dp))
        Title(stringResource(R.string.blocked_title))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.blocked_body))
        Spacer(Modifier.height(28.dp))
        listOf(
            stringResource(R.string.blocked_info), stringResource(R.string.blocked_menu), stringResource(R.string.blocked_allow),
            stringResource(R.string.blocked_return),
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
    Page(p.ground, p.ink, foot = { if (ready) BigButton(stringResource(R.string.next_step), onClick = next) else QuietLink(stringResource(R.string.later), Modifier.fillMaxWidth(), onClick = next) }) {
        Progress(3, if (p.ground == Color.White) Blue else p.accent, p.line)
        Spacer(Modifier.height(36.dp))
        Title(stringResource(R.string.accounts_title))
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.accounts_detail))
        Spacer(Modifier.height(24.dp))
        Keys(settings) { ready = it }
    }
}

@Composable
fun Keys(settings: Settings, onReady: (Boolean) -> Unit = {}) = Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
    val links = LocalUriHandler.current
    Credential(settings.elevenLabsKey, stringResource(R.string.eleven_label), stringResource(R.string.eleven_help), KeyCheck.elevenLabs) {
        settings.elevenLabsKey = it
        val saved = settings.elevenLabsKey == it
        onReady(settings.elevenLabsKey.isNotBlank())
        saved
    }
    Credential(settings.groqKey, stringResource(R.string.groq_label), stringResource(R.string.groq_help), KeyCheck.groq) {
        settings.groqKey = it
        settings.groqKey == it
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        QuietLink(stringResource(R.string.eleven_get)) { links.openUri("https://elevenlabs.io/app/settings/api-keys") }
        QuietLink(stringResource(R.string.groq_get)) { links.openUri("https://console.groq.com/keys") }
    }
}

@Composable
private fun Credential(initial: String, label: String, help: String, check: KeyCheck, onChange: (String) -> Boolean) {
    // Never put API keys in the activity saved-state bundle.
    val resources = LocalResources.current
    val state = remember { TextFieldState(initial) }
    var saved by remember { mutableStateOf(initial.isNotEmpty()) }
    val value = state.text.toString().trim()
    var status by remember { mutableStateOf(help) }
    var invalid by remember { mutableStateOf(false) }
    /** Typed, and not known to be good or bad yet. */
    var unchecked by remember { mutableStateOf<String?>(null) }
    DisposableEffect(check) {
        onDispose { unchecked?.let { key -> check.finish(key) { onChange(it) } } }
    }
    LaunchedEffect(value, help) {
        invalid = false
        unchecked = value.takeIf { validKey(it) && it != initial }
        status = help
        if (value.isEmpty()) return@LaunchedEffect
        if (!validKey(value)) {
            invalid = true
            status = resources.getString(R.string.key_format)
            return@LaunchedEffect
        }
        delay(700)
        status = resources.getString(R.string.key_check)
        val answer = check.ask(value)
        unchecked = null
        status = when (answer) {
            KeyCheck.Answer.Works -> {
                if (onChange(value)) {
                    saved = true
                    resources.getString(R.string.key_verified)
                } else {
                    invalid = true
                    resources.getString(R.string.key_storage_error)
                }
            }
            KeyCheck.Answer.Refused -> {
                invalid = true
                resources.getString(R.string.key_refused, check.service)
            }
            KeyCheck.Answer.NoSpeech -> {
                invalid = true
                resources.getString(R.string.key_scope)
            }
            null -> resources.getString(R.string.key_unknown)
        }
    }
    OutlinedSecureTextField(
        state, Modifier.fillMaxWidth(), label = { Text(label) }, supportingText = { Text(status) },
        isError = invalid, textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
    if (value.isNotEmpty() || saved) QuietLink(stringResource(R.string.key_remove)) {
        if (onChange("")) {
            saved = false
            state.edit { replace(0, length, "") }
        } else {
            invalid = true
            status = resources.getString(R.string.key_remove_error)
        }
    }
}

@Composable
fun Entry(initial: String, label: String, help: String, lines: Int = 1, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    OutlinedTextField(
        value, { value = it; onChange(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, supportingText = { Text(help) }, singleLine = lines == 1, minLines = lines,
        textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = palette.field, unfocusedContainerColor = palette.field),
    )
}

@Composable
fun TryIt(settingUp: Boolean, connected: Boolean, done: () -> Unit) {
    val context = LocalContext.current
    // Android needs a moment to start the service.
    var lost by remember { mutableStateOf(false) }
    LaunchedEffect(connected) {
        if (!connected) delay(2_000)
        lost = !connected
    }
    val text = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val size = MaterialTheme.typography.bodyLarge.copy(color = Ink, fontSize = 20.sp, lineHeight = 28.sp)
    Page(Blue, Color.White, foot = {
        if (lost) BigButton(stringResource(R.string.open_settings), color = Pink, onColor = Ink) {
            context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        if (text.text.isEmpty()) QuietLink(if (settingUp) stringResource(R.string.skip) else stringResource(R.string.back), Modifier.fillMaxWidth(), Color.White, done)
        else BigButton(stringResource(R.string.done), color = Pink, onColor = Ink, onClick = done)
    }) {
        if (settingUp) Progress(4, Pink, Color(0xFF6473FF))
        Spacer(Modifier.height(32.dp))
        Title(stringResource(R.string.try_title))
        Spacer(Modifier.height(22.dp))
        BasicTextField(
            text, Modifier.fillMaxWidth().focusRequester(focus), textStyle = size, cursorBrush = SolidColor(Blue),
            decorator = { field ->
                Box(Modifier.background(Color.White, RoundedCornerShape(22.dp)).padding(20.dp).heightIn(min = 112.dp).fillMaxWidth()) {
                    if (text.text.isEmpty()) Text(
                        stringResource(R.string.try_help), style = size.copy(color = Color(0xFF555A70)),
                    )
                    field()
                }
            },
        )
        Spacer(Modifier.height(14.dp))
        Text(stringResource(if (lost) R.string.service_disconnected_info else R.string.try_position), color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

fun android.content.Context.openAppInfo() =
    startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
