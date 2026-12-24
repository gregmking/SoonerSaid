package com.gregmking.soonersaid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What stands between the user and dictating, if anything. */
enum class Hitch(val title: String, val about: String, val fix: String, val goTo: Screen) {
    Button("Off", "The keyboard button is turned off in Android’s settings. Turn it back on to dictate.", "Turn it on", Screen.Button),
    Microphone("Off", "Sooner Said isn’t allowed to use the microphone.", "Allow it", Screen.Microphone),
    Key("No key", "Sooner Said needs an ElevenLabs key to turn your speech into text.", "Add a key", Screen.Languages),
}

@Composable
fun Home(settings: Settings, hitch: Hitch?, go: (Screen) -> Unit) {
    val p = palette
    val (hero, ink, mark) = if (hitch == null) Triple(Blue, Color.White, Pink) else Triple(Pink, Ink, Blue)
    SystemBars(hero, p.ground)
    Column(Modifier.fillMaxSize().background(p.ground).verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().background(hero).safeTop().padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 26.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Quote(true, 36.dp, mark, Modifier.padding(top = 8.dp))
                BasicText(
                    hitch?.title ?: "Ready", Modifier.weight(1f, fill = false).semantics { heading() }, style = heavy(72).copy(color = ink),
                    maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(28.sp, 72.sp, 1.sp),
                )
                Quote(false, 36.dp, mark, Modifier.padding(top = 8.dp))
            }
            Text(
                hitch?.about ?: "Tap the quote mark on your keyboard, talk, then tap the closing one.",
                Modifier.padding(top = 14.dp, bottom = 18.dp), ink,
            )
            if (hitch == null) BigButton("Try it here", color = Pink, onColor = Ink) { go(Screen.Try) }
            else BigButton(hitch.fix) { go(hitch.goTo) }
        }
        Meter(settings.secondsThisMonth, calm = hitch != null)
        val groq = settings.groqKey.isNotEmpty()
        val words = settings.dictionary
        LinkRow(
            "Your words",
            when (words.size) {
                0 -> "Names and unusual words"
                in 1..3 -> words.joinToString()
                else -> words.take(2).joinToString() + ", ${words.size - 2} more"
            },
        ) { go(Screen.Words) }
        LinkRow("Button", settings.buttonStyle.title) { go(Screen.Style) }
        val language = Languages.name(settings.language)
        LinkRow("Language and accounts", listOfNotNull(language, "ElevenLabs".takeIf { settings.elevenLabsKey.isNotEmpty() }, "Groq".takeIf { groq }).joinToString()) {
            go(Screen.Languages)
        }
        Spacer(Modifier.safeBottom())
    }
}

/** ElevenLabs counts its free plan in hours, and doesn't say how much is left in a way that fits: so this counts here. */
@Composable
private fun Meter(seconds: Int, calm: Boolean) {
    val p = palette
    val dark = p.ground != Color.White
    val panel = if (calm) if (dark) p.field else Color(0xFFF1F2FB) else p.panel
    val ink = if (calm) p.ink else p.onPanel
    Column(Modifier.fillMaxWidth().background(panel).padding(horizontal = 24.dp, vertical = 18.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("Dictated this month", Modifier.weight(1f), ink)
            Text("${(seconds + 59) / 60} min", color = ink, style = heavy(26))
        }
        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(if (calm) if (dark) p.line else Color(0xFFCFD4F5) else p.track)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((seconds / (FREE_MINUTES * 60f)).coerceAtMost(1f)).background(if (calm) p.accent else p.fill))
        }
        Text("ElevenLabs’ free plan covers about $FREE_MINUTES min", color = ink, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val FREE_MINUTES = 150

/** A page of settings with a way back. */
@Composable
private fun SettingsPage(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = palette
    SystemBars(p.ground, p.ground)
    Column(Modifier.fillMaxSize().background(p.ground).safeTop().safeBottom()) {
        IconButton(back, Modifier.padding(start = 12.dp, top = 8.dp)) { Glyph(R.drawable.ic_back, p.ink, description = "Back") }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            Arrangement.spacedBy(20.dp),
        ) {
            Title(title)
            content()
        }
    }
}

@Composable
fun WordsPage(settings: Settings, back: () -> Unit) = SettingsPage("Your words", back) {
    Text("Names and unusual words you use, so they are spelled your way.")
    Entry(settings.dictionaryText, "Words", "One per line", lines = 6) { settings.dictionaryText = it }
}

@Composable
fun LanguagesPage(settings: Settings, back: () -> Unit) = SettingsPage("Language and accounts", back) {
    LanguagePicker(settings.language) { settings.language = it }
    Text("Your keys stay on this phone and are left out of backups.")
    Keys(settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePicker(initial: String, onChange: (String) -> Unit) {
    val p = palette
    val phone = LocalConfiguration.current.locales
    val choices = remember(phone) { Languages.choices(List(phone.size()) { phone[it] }) }
    var chosen by remember { mutableStateOf(initial) }
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            Languages.name(chosen), {}, Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(), readOnly = true,
            label = { Text("Language you speak") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.field, unfocusedContainerColor = p.field),
        )
        ExposedDropdownMenu(open, { open = false }) {
            for (code in choices) DropdownMenuItem({ Text(Languages.name(code)) }, { chosen = code; open = false; onChange(code) })
        }
    }
}

private val ButtonStyle.title get() = when (this) {
    ButtonStyle.Signature -> "Signature"
    ButtonStyle.Matching -> "Matches keyboard"
    ButtonStyle.Quiet -> "Quiet"
}
private val ButtonStyle.about get() = when (this) {
    ButtonStyle.Signature -> "Always blue and pink. The easiest to spot."
    ButtonStyle.Matching -> "Takes its color from your wallpaper."
    ButtonStyle.Quiet -> "A plain mark, like the keyboard’s own icons."
}

@Composable
fun StylePage(settings: Settings, back: () -> Unit) = SettingsPage("Button", back) {
    val context = LocalContext.current
    val p = palette
    var style by remember { mutableStateOf(settings.buttonStyle) }
    var choice by remember { mutableStateOf(settings.darkButton) }
    val dark = remember(choice) { ButtonLook.isDark(context, settings) }
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(14.dp)) {
        for (each in ButtonStyle.entries) {
            val look = ButtonLook.of(context, each, dark)
            Column(
                Modifier.clip(RoundedCornerShape(20.dp))
                    .border(if (each == style) 3.dp else 1.dp, if (each == style) p.accent else p.line, RoundedCornerShape(20.dp))
                    .selectable(each == style, role = Role.RadioButton) { style = each; settings.buttonStyle = each },
            ) {
                Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(each.title, fontWeight = FontWeight.Bold)
                        Text(each.about, color = p.soft, style = MaterialTheme.typography.bodyMedium)
                    }
                    RadioButton(each == style, null)
                }
                KeyboardEnd(dark, Modifier.clearAndSetSemantics {}) {
                    ButtonPicture(look, dark)
                    BarPicture(look, "The forecast looks")
                }
            }
        }
    }
    if (style != ButtonStyle.Signature) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your keyboard’s theme", fontWeight = FontWeight.Bold)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = listOf("Automatic" to null, "Light" to false, "Dark" to true)
            choices.forEachIndexed { index, (name, value) ->
                SegmentedButton(choice == value, { settings.darkButton = value; choice = value }, SegmentedButtonDefaults.itemShape(index, choices.size)) { Text(name) }
            }
        }
    }
    Text("To move the button, hold it on your keyboard and drag.", color = p.soft)
}
