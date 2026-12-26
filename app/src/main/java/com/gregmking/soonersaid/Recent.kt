package com.gregmking.soonersaid

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** What the main screen says about them. */
fun recentLine(said: List<Said>, waiting: Int) = when {
    waiting == 1 -> "1 recording is waiting to be sent"
    waiting > 1 -> "$waiting recordings are waiting to be sent"
    said.isEmpty() -> "The last ${History.MOST}, to copy again"
    else -> said.first().text.replace(Regex("\\s+"), " ").let { if (it.length > 60) it.take(60).trim() + "…" else it }
}

@Composable
fun RecentPage(history: History, sendNow: () -> Unit, back: () -> Unit) = SettingsPage("Recent dictations", back) {
    val context = LocalContext.current
    val p = palette
    val said by history.said.collectAsState()
    val unsent by history.unsent.collectAsState()
    Text("The last ${History.MOST} stay on this phone. Unsent recordings expire after seven days.")
    for (file in unsent) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val seconds = file.length() / BYTES_PER_SECOND
        Text("${date(file.madeAt)}, ${time(file.madeAt)}", color = p.soft, style = MaterialTheme.typography.bodyMedium)
        Text("A recording of ${seconds / 60}:${"%02d".format(seconds % 60)}, waiting to be sent", fontWeight = FontWeight.Bold)
        Links("Try again" to sendNow, "Delete" to { history.drop(file) })
        HorizontalDivider(color = p.line)
    }
    for (one in said) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${date(one.at)}, ${time(one.at)}", color = p.soft, style = MaterialTheme.typography.bodyMedium)
        Text(one.text)
        QuietLink("Copy") { context.copy(one.text) }
        HorizontalDivider(color = p.line)
    }
    if (said.isNotEmpty()) QuietLink("Clear the list", onClick = history::clear)
}

@Composable
private fun Links(vararg links: Pair<String, () -> Unit>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
    for ((name, action) in links) QuietLink(name, onClick = action)
}

/** False when Android won't take it, as with a text that is too long. */
fun Context.copy(text: String) = try {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictation", text).apply {
        description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    })
    true
} catch (_: RuntimeException) {
    false
}

private fun at(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
private fun date(time: Long) = DateTimeFormatter.ofPattern("MMM d").format(at(time))
private fun time(time: Long) = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(at(time))
