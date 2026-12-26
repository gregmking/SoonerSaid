package com.gregmking.soonersaid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What stands between the user and dictating, if anything. */
enum class Hitch(val title: Int, val about: Int, val fix: Int, val goTo: Screen) {
    Button(R.string.service_off, R.string.service_off_info, R.string.service_enable, Screen.Button),
    Disconnected(R.string.service_disconnected, R.string.service_disconnected_info, R.string.open_settings, Screen.Button),
    Microphone(R.string.service_off, R.string.audio_blocked, R.string.allow_audio, Screen.Microphone),
    Key(R.string.no_key, R.string.no_key_info, R.string.add_key, Screen.Languages),
}

@Composable
fun Home(settings: Settings, hitch: Hitch?, now: Long = System.currentTimeMillis(), recent: String = recentLine(emptyList(), 0), trouble: Trouble? = settings.trouble, go: (Screen) -> Unit) {
    val p = palette
    val (hero, ink, mark) = if (hitch == null) Triple(Blue, Color.White, Pink) else Triple(Pink, Ink, Blue)
    SystemBars(hero, p.ground)
    Column(Modifier.fillMaxSize().background(p.ground).verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().background(hero).safeTop().padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 26.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Quote(true, 36.dp, mark, Modifier.padding(top = 8.dp))
                BasicText(
                    stringResource(hitch?.title ?: if (trouble == null) R.string.ready else R.string.attention), Modifier.weight(1f, fill = false).semantics { heading() }, style = heavy(72).copy(color = ink),
                    maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(28.sp, 72.sp, 1.sp),
                )
                Quote(false, 36.dp, mark, Modifier.padding(top = 8.dp))
            }
            Text(
                stringResource(hitch?.about ?: trouble?.about ?: R.string.try_help),
                Modifier.padding(top = 14.dp, bottom = 18.dp), ink,
            )
            if (hitch == null) BigButton(stringResource(R.string.try_here), color = Pink, onColor = Ink) { go(Screen.Try) }
            else BigButton(stringResource(hitch.fix)) { go(hitch.goTo) }
        }
        UsagePanel(settings, now, calm = hitch != null)
        val groq = settings.groqKey.isNotEmpty()
        LinkRow(stringResource(R.string.recent_title), recent) { go(Screen.Recent) }
        val words = settings.dictionary
        LinkRow(
            stringResource(R.string.words_title),
            when (words.size) {
                0 -> "Names and unusual words"
                in 1..3 -> words.joinToString()
                else -> words.take(2).joinToString() + ", ${words.size - 2} more"
            },
        ) { go(Screen.Words) }
        LinkRow(stringResource(R.string.ways_title), listOfNotNull(stringResource(R.string.button_title), settings.actionKey?.name()).joinToString()) { go(Screen.Ways) }
        val language = Languages.names(settings.languages)
        LinkRow(stringResource(R.string.accounts), listOfNotNull(language, "ElevenLabs".takeIf { settings.elevenLabsKey.isNotEmpty() }, "Groq".takeIf { groq }).joinToString()) {
            go(Screen.Languages)
        }
        Spacer(Modifier.safeBottom())
    }
}

/** A page of settings with a way back. */
@Composable
fun SettingsPage(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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
fun WordsPage(settings: Settings, back: () -> Unit) = SettingsPage(stringResource(R.string.words_title), back) {
    Text(stringResource(R.string.words_help))
    var leftOut by remember { mutableStateOf(Terms.of(settings.dictionaryText).leftOut) }
    Entry(settings.dictionaryText, "Words", "One per line", lines = 6) {
        settings.dictionaryText = it
        leftOut = Terms.of(it).leftOut
    }
    if (leftOut.isNotEmpty()) Text(
        "Not used: ${leftOut.take(3).joinToString { "“$it”" }}${if (leftOut.size > 3) " and ${leftOut.size - 3} more" else ""}. " +
            "There is room for 100 entries and 1,000 characters, and an entry can have up to ${Terms.WORDS} words and ${Terms.LONGEST} characters.",
    )
}

@Composable
fun LanguagesPage(settings: Settings, back: () -> Unit) = SettingsPage(stringResource(R.string.accounts), back) {
    LanguagePicker(settings.language) { settings.language = it }
    Choice(stringResource(R.string.share_context), null, settings.shareContext) { settings.shareContext = it }
    Entry(settings.excludedApps, stringResource(R.string.excluded_apps), stringResource(R.string.excluded_hint), lines = 2) {
        settings.excludedApps = it
    }
    Text(stringResource(R.string.key_privacy))
    Keys(settings)
}

@Composable
internal fun Choice(name: String, about: String?, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(
        Modifier.toggleable(on, role = Role.Switch) { on = it; onChange(it) },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name)
            if (about != null) Text(about, color = palette.soft, style = MaterialTheme.typography.bodyMedium)
        }
        androidx.compose.material3.Switch(on, null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePicker(initial: String?, onChange: (String?) -> Unit) {
    val p = palette
    val phone = LocalConfiguration.current.locales
    val locales = remember(phone) { List(phone.size()) { phone[it] } }
    val own = remember(locales) { Languages.ofPhone(locales) }
    // Someone with several languages on the phone may switch between them. Null stands for all of those.
    val choices = remember(locales) { (if (own.size > 1) listOf<String?>(null) else emptyList()) + Languages.choices(locales) }
    fun name(code: String?) = if (code == null) Languages.names(own) else Languages.name(code)
    var chosen by remember { mutableStateOf(initial) }
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            name(chosen), {}, Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(), readOnly = true,
            label = { Text(stringResource(R.string.language)) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.field, unfocusedContainerColor = p.field),
        )
        ExposedDropdownMenu(open, { open = false }) {
            for (code in choices) DropdownMenuItem({ Text(name(code)) }, { chosen = code; open = false; onChange(code) })
        }
    }
}

internal val ButtonStyle.title get() = when (this) {
    ButtonStyle.Signature -> "Signature"
    ButtonStyle.Matching -> "System colors"
    ButtonStyle.Quiet -> "Quiet"
}
private val ButtonStyle.about get() = when (this) {
    ButtonStyle.Signature -> "Always blue and pink. The easiest to spot."
    ButtonStyle.Matching -> "Takes its color from your wallpaper."
    ButtonStyle.Quiet -> "A plain mark, like the keyboard’s own icons."
}

@Composable
fun StylePage(settings: Settings, back: () -> Unit) = SettingsPage(stringResource(R.string.button_title), back) {
    val context = LocalContext.current
    val p = palette
    var style by remember { mutableStateOf(settings.buttonStyle) }
    var choice by remember { mutableStateOf(settings.darkButton) }
    val dark = ButtonLook.isDark(context, settings)
    val slider = remember(LocalConfiguration.current.orientation) { androidx.compose.material3.SliderState(settings.buttonPosition) }
    val position = slider.value
    Text(stringResource(R.string.position))
    androidx.compose.material3.Slider(state = slider, onValueChange = { slider.value = it },
        onValueChangeFinished = { settings.buttonPosition = slider.value })
    QuietLink(stringResource(R.string.reset_position)) { slider.value = 0f; settings.buttonPosition = 0f }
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
                Column(Modifier.clearAndSetSemantics {}) {
                    Box(Modifier.fillMaxWidth().background(if (dark) Color(0xFF121317) else Color.White).padding(horizontal = 10.dp, vertical = 14.dp)) {
                        PillPicture(look)
                    }
                    KeyboardEnd(dark) { ButtonPicture(look, dark, position) }
                }
            }
        }
    }
    if (style != ButtonStyle.Signature) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.keyboard_theme), fontWeight = FontWeight.Bold)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = listOf("Automatic" to null, "Light" to false, "Dark" to true)
            choices.forEachIndexed { index, (name, value) ->
                SegmentedButton(choice == value, { settings.darkButton = value; choice = value }, SegmentedButtonDefaults.itemShape(index, choices.size)) { Text(name) }
            }
        }
    }
}
