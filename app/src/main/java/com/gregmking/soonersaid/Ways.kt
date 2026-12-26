package com.gregmking.soonersaid

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

/** One way to start, and [act], what can be done about it. */
@Composable
private fun Way(name: String, about: String, act: String?, onClick: () -> Unit = {}) = Column {
    Row(
        (if (act == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).fillMaxWidth().heightIn(min = 76.dp).padding(vertical = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name)
            Text(about, color = palette.soft, style = MaterialTheme.typography.bodyMedium)
        }
        if (act != null) Text(act, color = palette.accent, fontWeight = FontWeight.Bold)
    }
    HorizontalDivider(color = palette.line)
}

@Composable
fun WaysPage(settings: Settings, go: (Screen) -> Unit, back: () -> Unit) = SettingsPage(stringResource(R.string.ways_title), back) {
    val context = LocalContext.current
    var widget by remember { mutableStateOf(DictateWidget.placed(context)) }
    var tile by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        widget = DictateWidget.placed(context)
        onPauseOrDispose {}
    }
    val dictate = stringResource(R.string.dictate)
    Text(stringResource(R.string.ways_help), color = palette.soft)
    Column {
        Way(stringResource(R.string.button_title), settings.buttonStyle.title, stringResource(R.string.change)) { go(Screen.Style) }
        val key = settings.actionKey
        val use = when {
            key != null -> "${key.name()}, ${stringResource(if (settings.actionHold) R.string.key_hold else R.string.key_press).replaceFirstChar(Char::lowercase)}"
            DictateActivity.listed(context) -> stringResource(R.string.key_opens)
            else -> stringResource(R.string.key_about)
        }
        Way(stringResource(R.string.key_title), use, stringResource(if (key == null) R.string.set_up else R.string.change)) { go(Screen.Key) }
        Way(
            stringResource(R.string.widget_title), stringResource(if (widget) R.string.widget_added else R.string.widget_about), stringResource(R.string.add),
        ) {
            AppWidgetManager.getInstance(context).requestPinAppWidget(DictateWidget.of(context), null, null)
        }
        Way(
            stringResource(R.string.tile_title), stringResource(if (tile) R.string.tile_added else R.string.tile_about), if (tile) null else stringResource(R.string.add),
        ) {
            context.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                DictateTile.of(context), dictate, Icon.createWithResource(context, R.drawable.ic_quote_open), context.mainExecutor,
            ) { tile = it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED }
        }
    }
    Choice(stringResource(R.string.auto_copy), stringResource(R.string.auto_copy_info), settings.autoCopy) { settings.autoCopy = it }
}

/** Learns a button by having it pressed, on any phone. */
@Composable
fun KeyPage(settings: Settings, connected: Boolean, go: (Screen) -> Unit, back: () -> Unit) = SettingsPage(stringResource(R.string.key_title), back) {
    var key by remember { mutableStateOf(settings.actionKey) }
    val known = key
    when {
        !connected -> {
            Text(stringResource(R.string.key_needs_service))
            BigButton(stringResource(R.string.service_enable)) { go(Screen.Button) }
        }
        known == null -> FindKey(settings, go) { key = it }
        else -> {
            var hold by remember { mutableStateOf(settings.actionHold) }
            Row(
                Modifier.fillMaxWidth().background(Pink, RoundedCornerShape(20.dp)).padding(20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp, 52.dp).background(Blue, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(known.name(), color = Ink, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.key_ready), color = Ink, style = MaterialTheme.typography.bodyMedium)
                }
                Glyph(R.drawable.ic_check, Blue)
            }
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(12.dp)) {
                fun choose(value: Boolean) { hold = value; settings.actionHold = value }
                if (settings.actionCanHold) Use(hold, R.string.key_hold, R.string.key_hold_info) { choose(true) }
                Use(!hold, R.string.key_press, R.string.key_press_info) { choose(false) }
            }
            BigButton(stringResource(R.string.try_out)) { go(Screen.Try) }
            Way(stringResource(R.string.key_double), stringResource(R.string.key_double_info), stringResource(R.string.show_how)) { go(Screen.KeyHelp) }
            QuietLink(stringResource(R.string.key_other)) { settings.actionKey = null; key = null }
        }
    }
}

@Composable
private fun FindKey(settings: Settings, go: (Screen) -> Unit, found: (KeyIdentity) -> Unit) {
    LifecycleResumeEffect(Unit) {
        KeyEar.heard.value = null
        KeyEar.listening.value = true
        onPauseOrDispose { KeyEar.listening.value = false }
    }
    val heard by KeyEar.heard.collectAsState()
    LaunchedEffect(heard) {
        val one = heard ?: return@LaunchedEffect
        if (one.held == null) delay(3_000) // It may still be down.
        settings.actionCanHold = one.canHold
        settings.actionHold = one.canHold
        settings.actionKey = one.key
        found(one.key)
    }
    Column(
        Modifier.fillMaxWidth().background(Pink, RoundedCornerShape(20.dp)).padding(horizontal = 24.dp, vertical = 40.dp),
        Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(96.dp, 150.dp)) {
            Box(Modifier.offset(14.dp, 3.dp).size(76.dp, 144.dp).background(Color.White, RoundedCornerShape(16.dp)).border(4.dp, Ink, RoundedCornerShape(16.dp)))
            Box(Modifier.offset(4.dp, 46.dp).size(8.dp, 34.dp).background(Blue, CircleShape))
        }
        Text(
            stringResource(if (heard == null) R.string.key_ask else R.string.key_let_go), Modifier.semantics { heading() },
            color = Ink, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
    }
    Text(stringResource(R.string.key_rest), color = palette.soft)
    QuietLink(stringResource(R.string.key_silent)) { go(Screen.KeyHelp) }
}

@Composable
private fun Use(chosen: Boolean, name: Int, about: Int, choose: () -> Unit) {
    val p = palette
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).border(if (chosen) 3.dp else 1.dp, if (chosen) p.accent else p.line, shape)
            .selectable(chosen, role = Role.RadioButton, onClick = choose).padding(16.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), fontWeight = FontWeight.Bold)
            Text(stringResource(about), color = p.soft, style = MaterialTheme.typography.bodyMedium)
        }
        RadioButton(chosen, null)
    }
}

/** The only page that knows about particular phones, and only about the one it is on. */
@Composable
fun KeyHelpPage(back: () -> Unit, maker: String = Build.MANUFACTURER) = SettingsPage(stringResource(R.string.key_help_title), back) {
    val context = LocalContext.current
    Text(stringResource(R.string.key_double), fontWeight = FontWeight.Bold)
    if (maker.equals("nothing", ignoreCase = true)) {
        Text(stringResource(R.string.key_nothing_keyboard))
        Text(stringResource(R.string.key_nothing_tap))
        Text(stringResource(R.string.key_nothing_catch), color = palette.soft)
    } else Text(stringResource(R.string.key_double_help))
    HorizontalDivider(color = palette.line)
    Text(stringResource(R.string.key_silent), fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.key_app))
    Choice(stringResource(R.string.key_app_switch), stringResource(R.string.key_app_info), DictateActivity.listed(context)) { DictateActivity.list(context, it) }
    Text(stringResource(if (maker.equals("samsung", ignoreCase = true)) R.string.key_app_samsung else R.string.key_app_then))
}

/** For people who agreed to less than the app does now. */
@Composable
fun NewsPage(done: () -> Unit) = SettingsPage(stringResource(R.string.news_title), done) {
    for ((title, about) in listOf(
        R.string.news_pill to R.string.news_pill_info, R.string.news_copy to R.string.news_copy_info,
        R.string.news_front to R.string.news_front_info, R.string.news_ways to R.string.news_ways_info,
    )) Column {
        Text(stringResource(title), fontWeight = FontWeight.Bold)
        Text(stringResource(about), color = palette.soft)
    }
    BigButton(stringResource(R.string.news_ok), onClick = done)
}
