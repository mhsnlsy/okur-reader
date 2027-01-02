package app.okur.ui

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.height
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** A colour scheme built from a sheet of paper, its ink and one accent. */
fun paperScheme(paper: Color, ink: Color, accent: Color, dark: Boolean): ColorScheme {
    fun tint(f: Float) = lerp(paper, ink, f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = if (dark) Color(0xFF0B2038) else Color.White,
        primaryContainer = lerp(paper, accent, if (dark) .30f else .22f), onPrimaryContainer = ink,
        secondary = accent, onSecondary = if (dark) Color(0xFF0B2038) else Color.White,
        secondaryContainer = lerp(paper, accent, if (dark) .24f else .18f), onSecondaryContainer = ink,
        tertiary = accent,
        background = paper, onBackground = ink,
        surface = paper, onSurface = ink, surfaceVariant = tint(.07f), onSurfaceVariant = lerp(ink, paper, .28f),
        surfaceTint = paper,
        surfaceContainerLowest = paper, surfaceContainerLow = tint(.035f), surfaceContainer = tint(.055f),
        surfaceContainerHigh = tint(.075f), surfaceContainerHighest = tint(.10f),
        outline = tint(.40f), outlineVariant = tint(.14f),
    )
}

val lightAccent = Color(0xFF1766C2)
val darkAccent = Color(0xFF9CCBFF)

@Composable
fun rememberSerif(): FontFamily {
    val assets = LocalContext.current.assets
    return remember { FontFamily(Font("fonts/Literata-r.ttf", assets, FontWeight.Normal), Font("fonts/Literata-b.ttf", assets, FontWeight.Bold)) }
}

/** Book-like headings in Literata, everything else in the system sans. */
@Composable
private fun typography(): Typography {
    val serif = rememberSerif()
    val t = Typography()
    fun androidx.compose.ui.text.TextStyle.serif() = copy(fontFamily = serif, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
    return t.copy(
        headlineLarge = t.headlineLarge.serif(), headlineMedium = t.headlineMedium.serif(), headlineSmall = t.headlineSmall.serif(),
        titleLarge = t.titleLarge.serif(), titleMedium = t.titleMedium.serif(),
    )
}

@Composable
fun SchemeTheme(colors: ColorScheme, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = colors, typography = typography(), shapes = Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), large = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
    ), content = content)

@Composable
fun OkurTheme(dark: Boolean, /** The screen starts with the night sky, whatever the theme. */ nightSky: Boolean = false, content: @Composable () -> Unit) {
    val colors = if (dark) paperScheme(Color(0xFF0E1A2B), Color(0xFFE8EEF5), darkAccent, true)
    else paperScheme(Color(0xFFFFFFFF), Color(0xFF14202E), lightAccent, false)
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark && !nightSky
            isAppearanceLightNavigationBars = !dark
        }
    }
    SchemeTheme(colors, content)
}

/** A hairline slider with a small round thumb. [value] is 0..1. */
@Composable
fun ThinSlider(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, label: String = "",
    onFinished: () -> Unit = {}, color: Color = MaterialTheme.colorScheme.primary,
) {
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    val track = color.copy(alpha = .25f)
    Canvas(modifier.height(32.dp).semantics {
        if (label.isNotEmpty()) contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
        setProgress { change(it.coerceIn(0f, 1f)); finished(); true }
    }.pointerInput(Unit) {
        val pad = 10.dp.toPx()
        fun at(x: Float) = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        awaitEachGesture {
            val down = awaitFirstDown()
            // wait for a horizontal move so a vertical scroll passing over the slider changes nothing
            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
            if (drag != null) {
                change(at(drag.position.x))
                horizontalDrag(drag.id) { change(at(it.position.x)); it.consume() }
                finished()
            } else {
                val up = currentEvent.changes.firstOrNull { it.id == down.id }
                if (up != null && !up.pressed && !up.isConsumed) { change(at(up.position.x)); finished() }
            }
        }
    }) {
        val pad = 10.dp.toPx()
        val y = size.height / 2
        val x = pad + (size.width - 2 * pad) * value.coerceIn(0f, 1f)
        drawLine(track, Offset(pad, y), Offset(size.width - pad, y), 3.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(pad, y), Offset(x, y), 3.dp.toPx(), StrokeCap.Round)
        drawCircle(color, 8.dp.toPx(), Offset(x, y))
    }
}
