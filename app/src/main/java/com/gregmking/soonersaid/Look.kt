package com.gregmking.soonersaid

import android.app.Activity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

val Blue = Color(0xFF2438FF)
val Pink = Color(0xFFFFC6DA)
val Ink = Color(0xFF14161F)

/** Schibsted Grotesk: one file that holds every weight. Its license is in assets/licenses. */
@OptIn(ExperimentalTextApi::class)
private val AppFont = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.Bold, FontWeight.Black).map {
        Font(R.font.schibsted_grotesk, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

class Palette(
    val ground: Color, val ink: Color, val soft: Color, val line: Color, val accent: Color, val field: Color,
    val panel: Color, val onPanel: Color, val track: Color, val fill: Color,
)

private val Day = Palette(
    ground = Color.White, ink = Ink, soft = Color(0xFF555A70), line = Color(0xFFDCDFEE), accent = Blue, field = Color.White,
    panel = Pink, onPanel = Ink, track = Color.White, fill = Blue,
)
private val Night = Palette(
    ground = Color(0xFF111218), ink = Color(0xFFF3F3F8), soft = Color(0xFFB0B3C4), line = Color(0xFF2B2D38),
    accent = Color(0xFFAAB4FF), field = Color(0xFF1D1F29),
    panel = Color(0xFF3B1D2A), onPanel = Pink, track = Color(0xFF6B3A4D), fill = Pink,
)

private val LocalPalette = staticCompositionLocalOf { Day }
val palette: Palette @Composable get() = LocalPalette.current

@Composable
fun SoonerSaidTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) Night else Day
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent, onPrimary = if (dark) Ink else Color.White, surface = p.ground, onSurface = p.ink,
        background = p.ground, onBackground = p.ink, onSurfaceVariant = p.soft, outline = p.soft, outlineVariant = p.line,
        secondaryContainer = p.panel, onSecondaryContainer = p.onPanel,
    )
    val plain = Typography()
    fun TextStyle.app() = copy(fontFamily = AppFont)
    val type = Typography(
        bodyLarge = plain.bodyLarge.app().copy(fontSize = 17.sp, lineHeight = 24.sp, letterSpacing = 0.sp),
        bodyMedium = plain.bodyMedium.app().copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = plain.bodySmall.app().copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        labelLarge = plain.labelLarge.app(),
    )
    MaterialTheme(scheme, typography = type) {
        CompositionLocalProvider(LocalPalette provides p, LocalContentColor provides p.ink, content = content)
    }
}

/** Status and navigation bar icons that show up on the colors under them. */
@Composable
fun SystemBars(top: Color, bottom: Color) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = top.luminance() > 0.4f
            isAppearanceLightNavigationBars = bottom.luminance() > 0.4f
        }
    }
}

fun heavy(size: Int) = TextStyle(
    fontFamily = AppFont, fontSize = size.sp, lineHeight = 1.06.em, fontWeight = FontWeight.Black, letterSpacing = (-0.03).em,
)

@Composable
fun Title(text: String, modifier: Modifier = Modifier, size: Int = 40) =
    Text(text, modifier.semantics { heading() }, style = heavy(size))

@Composable
fun Glyph(@DrawableRes icon: Int, tint: Color, modifier: Modifier = Modifier, description: String? = null) =
    Icon(painterResource(icon), description, modifier, tint)

@Composable
fun Quote(open: Boolean, height: Dp, tint: Color, modifier: Modifier = Modifier) =
    Glyph(if (open) R.drawable.ic_quote_open else R.drawable.ic_quote_close, tint, modifier.size(height * 4 / 3, height))

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color = Blue, onColor: Color = Color.White, onClick: () -> Unit) =
    Button(
        onClick, modifier.fillMaxWidth().heightIn(min = 56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = onColor),
    ) { Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

@Composable
fun QuietLink(text: String, modifier: Modifier = Modifier, color: Color = palette.accent, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        Text(text, color = color, fontWeight = FontWeight.Bold)
    }

@Composable
private fun RowScope.Words(name: String, about: String) = Column(Modifier.weight(1f)) {
    Text(name)
    if (about.isNotEmpty()) Text(about, color = palette.soft, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ListRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) = Column {
    Row(
        modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 24.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content,
    )
    HorizontalDivider(color = palette.line)
}

@Composable
fun LinkRow(name: String, about: String, onClick: () -> Unit) = ListRow(Modifier.clickable(role = Role.Button, onClick = onClick)) {
    Words(name, about)
    Glyph(R.drawable.ic_next, palette.accent)
}

/** How far setup has come: [done] of four. */
@Composable
fun Progress(done: Int, color: Color, rest: Color) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
    repeat(4) { Box(Modifier.weight(1f).heightIn(min = 6.dp).background(if (it < done) color else rest, CircleShape)) }
}

/** The end of a keyboard, to show the button where it will be. */
@Composable
fun KeyboardEnd(dark: Boolean, modifier: Modifier = Modifier, strip: @Composable ColumnScope.() -> Unit) {
    val key = if (dark) Color(0xFF3A3C43) else Color.White
    val side = if (dark) Color(0xFF2B2D33) else Color(0xFFD3D6DE)
    Column(modifier.background(if (dark) Color(0xFF1D1E22) else Color(0xFFE9EBF0)).padding(8.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            for ((weight, color) in listOf(1.5f to side, 1f to side, 5f to key, 1f to side, 1.5f to if (dark) Color(0xFF8FA3CF) else Color(0xFF3C4A63))) {
                Box(Modifier.weight(weight).heightIn(min = 40.dp).background(color, RoundedCornerShape(7.dp)))
            }
        }
        strip()
    }
}

@Composable
fun ButtonPicture(look: ButtonLook, dark: Boolean, position: Float = 0f) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    Box(Modifier.size(48.dp, 44.dp), Alignment.Center) {
        Glyph(R.drawable.ic_hide_keyboard, if (dark) Color(0xFFECEEF3) else Color(0xFF1C1D20))
    }
    val start = anchor(maxWidth.value + 16f, position) - 8f
    Box(Modifier.padding(start = start.coerceAtLeast(0f).dp).size(56.dp, 44.dp).background(Color(look.button), CircleShape), Alignment.Center) {
        Quote(true, 17.dp, Color(look.onButton))
    }
}

@Composable
fun BarPicture(look: ButtonLook, position: Float = 0f) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val width = minOf(maxWidth.value, 200f)
    val start = (anchor(maxWidth.value + 16f, position) - 10f).coerceIn(0f, maxWidth.value - width)
    Row(
        Modifier.padding(start = start.dp).width(width.dp).height(48.dp).background(Color(look.bar), CircleShape).padding(end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp), Alignment.Center) { Glyph(R.drawable.ic_close, Color(look.onBar)) }
        Quote(true, 17.dp, Color(look.mark))
        val density = LocalDensity.current.density
        val writing = remember(density) { Handwriting(density) }
        Canvas(Modifier.weight(1f).height(48.dp)) {
            drawIntoCanvas {
                writing.draw(it.nativeCanvas, size.width, size.height, look.onBar, look.mark, Handwriting.SAMPLE_TIME, size = Handwriting::sample)
            }
        }
        Box(Modifier.size(60.dp, 44.dp).background(Color(look.end), CircleShape), Alignment.Center) {
            Quote(false, 16.dp, Color(look.onEnd))
        }
    }
}

@Composable
fun Modifier.safeTop() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

@Composable
fun Modifier.safeBottom() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
