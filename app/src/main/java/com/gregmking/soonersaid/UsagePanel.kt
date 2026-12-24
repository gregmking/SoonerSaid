package com.gregmking.soonersaid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One amount, and what there is to say about it. */
class Gauge(
    val name: String,
    val amount: String,
    /** How much is used, from 0 to 1, or null when that isn't known. */
    val used: Float?,
    val about: String,
)

/** The account as ElevenLabs tells it. Without that, the minutes counted on this phone, and why it's only those. */
fun elevenLabsGauge(settings: Settings, now: Long): Gauge {
    val trouble = settings.noCredits
    val credits = settings.credits?.takeIf { it.holds(now) && (trouble == null || trouble == NoCredits.Unreachable) }
    if (credits == null) return Gauge(
        "Dictated this month", "${(settings.secondsThisMonth + 59) / 60} min", null,
        when {
            settings.elevenLabsKey.isEmpty() -> "Counted on this phone."
            trouble == NoCredits.NotAllowed ->
                "Counted on this phone. To see your ElevenLabs credits here, edit your key and let it read your user account."
            trouble == NoCredits.Refused -> "Counted on this phone. ElevenLabs doesn’t accept your key."
            trouble == NoCredits.Unreachable -> "Counted on this phone. ElevenLabs couldn’t be asked about your credits."
            else -> "Counted on this phone. Asking ElevenLabs about your credits…"
        },
    )
    val about = buildList {
        if (credits.left > 0) {
            val plan = credits.plan?.let { "${it.title} plan: " }.orEmpty()
            add("$plan${number(credits.used)} of ${number(credits.limit)} used.")
            credits.minutesLeft(withWords = settings.dictionary.isNotEmpty())?.let { add("Enough for about ${length(it)}.") }
        } else {
            add("Your plan’s credits are used up.")
            add(
                when {
                    credits.extraLeft -> "ElevenLabs bills what you dictate beyond them."
                    credits.extra > 0 -> "So is the extra use you allowed on your account."
                    else -> "Prepaid credit still works, but ElevenLabs doesn’t report it here."
                },
            )
        }
        credits.renewsAt?.takeIf { it > now }?.let { add("Renews ${date(it)}.") }
        if (credits.status in setOf("past_due", "incomplete", "free_disabled")) add("ElevenLabs reports a problem with your plan.")
        if (now - credits.readAt > STALE) add("As of ${date(credits.readAt)}, ${time(credits.readAt)}.")
    }
    val share = if (credits.limit > 0) (credits.used.toFloat() / credits.limit).coerceIn(0f, 1f) else 1f
    return Gauge("ElevenLabs credits left", number(credits.left), share, about.joinToString(" "))
}

/** Null without a key. Groq only counts requests for us: what they cost is on its own pages. */
fun groqGauge(settings: Settings, now: Long): Gauge? {
    if (settings.groqKey.isEmpty()) return null
    val (first, second) = Cleaner.MODELS.map(settings::requests)
    val shown = first ?: second
        ?: return Gauge("Groq requests left", "–", null, "Groq says how many with each cleanup, so dictate something to see it.")
    val left = shown.leftAt(now)
    val firstClosed = first != null && first.closedUntil > now
    val secondClosed = second != null && second.closedUntil > now
    val about = when {
        firstClosed && secondClosed ->
            "The limit is reached. Until ${time(minOf(first.closedUntil, second.closedUntil))}, your words are typed without cleanup."
        firstClosed -> "The limit of the best model is reached until ${time(first.closedUntil)}. The backup model steps in."
        // The best model can be out of order without saying what is left of it.
        first == null -> "Of ${number(shown.limit)} a day with the backup model" +
            if (secondClosed) ", which has reached its limit until ${time(shown.closedUntil)}." else ". The best model hasn’t answered yet."
        else -> listOfNotNull(
            "Of ${number(first.limit)} a day for cleanup. They come back little by little.",
            second?.let { "The backup model has ${number(it.leftAt(now))}." },
        ).joinToString(" ")
    }
    return Gauge("Groq requests left", number(left), 1 - left.toFloat() / shown.limit, about)
}

@Composable
fun UsagePanel(settings: Settings, now: Long, calm: Boolean) {
    val p = palette
    val dark = p.ground != Color.White
    val panel = if (calm) if (dark) p.field else Color(0xFFF1F2FB) else p.panel
    val ink = if (calm) p.ink else p.onPanel
    val track = if (calm) if (dark) p.line else Color(0xFFCFD4F5) else p.track
    val links = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().background(panel).padding(horizontal = 24.dp).padding(top = 18.dp, bottom = 6.dp), Arrangement.spacedBy(20.dp)) {
        for (gauge in listOfNotNull(elevenLabsGauge(settings, now), groqGauge(settings, now))) {
            Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(gauge.name, Modifier.weight(1f), ink)
                    Text(gauge.amount, color = ink, style = heavy(26))
                }
                if (gauge.used != null) Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(gauge.used).background(if (calm) p.accent else p.fill))
                }
                Text(gauge.about, color = ink, style = MaterialTheme.typography.bodyMedium)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            if (settings.elevenLabsKey.isNotEmpty()) {
                if (settings.noCredits == NoCredits.NotAllowed) QuietLink("Edit ElevenLabs key", color = ink) { links.openUri("https://elevenlabs.io/app/settings/api-keys") }
                else QuietLink("ElevenLabs plan", color = ink) { links.openUri("https://elevenlabs.io/app/subscription") }
            }
            if (settings.groqKey.isNotEmpty()) QuietLink("Groq limits", color = ink) { links.openUri("https://console.groq.com/settings/limits") }
        }
    }
}

/** After this long, it is said how old a number is. */
private const val STALE = 10 * 60_000L

private fun number(value: Long) = NumberFormat.getIntegerInstance().format(value)
private fun at(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
private fun date(time: Long) = DateTimeFormatter.ofPattern("MMM d").format(at(time))
private fun time(time: Long) = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(at(time))

/** Rounded down, since it's an estimate: "25 min", "3 h 20 min", "18 hours". */
fun length(minutes: Long) = when {
    minutes < 60 -> "$minutes min"
    minutes < 600 -> "${minutes / 60} h" + (minutes % 60 / 10 * 10).let { if (it > 0) " $it min" else "" }
    else -> "${number(minutes / 60)} hours"
}
