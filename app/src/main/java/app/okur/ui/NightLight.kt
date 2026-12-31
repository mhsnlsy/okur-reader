package app.okur.ui

import app.okur.engine.tr
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.AppSettings
import app.okur.data.WarmMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/*
 * The app's own blue light filter. Android does not let an app switch the phone's eye comfort
 * setting, so the windows of this app are multiplied by a warm colour instead: white turns amber,
 * black stays black.
 */

/** The colour to multiply with, 0 when the filter is off. */
val LocalWarmTint = compositionLocalOf { 0 }

object WarmFilter {
    /** Undoes the filter, for pictures taken of the screen that will be drawn under it again. */
    var inverse: ColorMatrixColorFilter? = null
        private set

    private fun green(warmth: Float) = 1f - 0.22f * warmth.coerceIn(0f, 1f)
    private fun blue(warmth: Float) = 1f - 0.55f * warmth.coerceIn(0f, 1f)

    fun tint(warmth: Float): Int = Color.rgb(255, Math.round(255 * green(warmth)), Math.round(255 * blue(warmth)))

    fun use(tint: Int) {
        inverse = if (tint == 0) null else ColorMatrixColorFilter(ColorMatrix().apply { setScale(1f, 255f / Color.green(tint), 255f / Color.blue(tint), 1f) })
    }
}

private fun isEvening() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 19 || it < 7 }

@Composable
fun rememberWarmTint(s: AppSettings): Int {
    val evening by produceState(isEvening()) { while (true) { value = isEvening(); delay(30_000) } }
    val on = s.warmMode == WarmMode.ON || s.warmMode == WarmMode.EVENING && evening
    val tint = if (on && s.warmth > 0f) WarmFilter.tint(s.warmth) else 0
    SideEffect { WarmFilter.use(tint) }
    return tint
}

// Drawn from the window's overlay, not added as a child view: a sheet's window is torn down while
// Compose disposes of it, and removing a child at that moment crashes the app.
private class WarmLayer : Drawable() {
    var warm = 0
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    override fun draw(canvas: Canvas) {
        if (warm != 0) canvas.drawColor(warm, PorterDuff.Mode.MULTIPLY)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Lays the filter over the window this is composed in; call it once per window (screen or sheet). */
@Composable
fun NightLight() {
    val tint = LocalWarmTint.current
    val view = LocalView.current
    val layer = remember(view) { WarmLayer().apply { setBounds(0, 0, 20_000, 20_000) } }
    DisposableEffect(view) {
        var host: View? = null
        // a new window is only attached after the first composition
        val attach = Runnable { host = view.rootView.also { it.overlay.add(layer) } }
        view.post(attach)
        onDispose { view.removeCallbacks(attach); host?.overlay?.remove(layer) }
    }
    SideEffect { layer.warm = tint }
}

/** Mode and colour temperature, used in the app settings and in the reading settings. */
@Composable
fun WarmControls(app: OkurApp) {
    val settings by remember { app.prefs.app }.collectAsState(initial = null)
    val s = settings ?: return
    var warmth by remember { mutableFloatStateOf(s.warmth) }
    fun save(a: AppSettings) { app.scope.launch { app.prefs.setApp(a) } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Göz koruma (mavi ışık filtresi)", "Eye comfort (blue light filter)", "Confort visual (filtro de luz azul)"), style = MaterialTheme.typography.labelLarge)
        ChoiceRow("", WarmMode.entries, s.warmMode, { it.label }) { save(s.copy(warmMode = it)) }
        if (s.warmMode != WarmMode.OFF) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Az", "Less", "Menos"), style = MaterialTheme.typography.labelSmall)
            ThinSlider(warmth, { warmth = it; save(s.copy(warmth = it)) }, Modifier.weight(1f), label = tr("Renk sıcaklığı", "Color temperature", "Temperatura de color"))
            Text(tr("Sıcak", "Warm", "Cálido"), style = MaterialTheme.typography.labelSmall)
        }
    }
}
