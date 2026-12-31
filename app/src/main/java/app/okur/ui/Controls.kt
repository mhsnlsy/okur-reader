package app.okur.ui

import app.okur.engine.tr
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

fun hexColor(hex: String, fallback: Color = Color.Gray): Color = runCatching { Color(AndroidColor.parseColor(hex)) }.getOrDefault(fallback)

@Composable
fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 4.dp))

/** A titled group of settings on its own soft card. */
@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(title)
            content()
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, supporting: String? = null) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange, Modifier.testTag("switch:$label"))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceRow(label: String, options: List<T>, selected: T?, name: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        if (label.isNotEmpty()) Text(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> FilterChip(o == selected, { onSelect(o) }, { Text(name(o)) }, Modifier.testTag("chip:${name(o)}")) }
        }
    }
}

/** Slider with fine -/+ buttons; [step] is the smallest change. */
@Composable
fun StepRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, format: (Float) -> String, onChange: (Float) -> Unit) {
    fun snap(v: Float) = (Math.round(v / step) * step).coerceIn(range.start, range.endInclusive).let { Math.round(it * 100) / 100f }
    val span = range.endInclusive - range.start
    Column {
        Row { Text(label, Modifier.weight(1f)); Text(format(value), color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("value:$label")) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onChange(snap(value - step)) }, Modifier.size(36.dp).testTag("minus:$label")) { Icon(Icons.Default.Remove, tr("$label azalt", "Decrease $label", "Reducir $label"), Modifier.size(18.dp)) }
            ThinSlider((value - range.start) / span, { val v = snap(range.start + it * span); if (v != value) onChange(v) }, Modifier.weight(1f), label = label)
            IconButton({ onChange(snap(value + step)) }, Modifier.size(36.dp).testTag("plus:$label")) { Icon(Icons.Default.Add, tr("$label artır", "Increase $label", "Aumentar $label"), Modifier.size(18.dp)) }
        }
    }
}

@Composable
fun <T> DropRow(label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Box {
            OutlinedButton({ open = true }, Modifier.testTag("drop:$label")) { Text(name(selected), maxLines = 1); Icon(Icons.Default.ArrowDropDown, null) }
            DropdownMenu(open, { open = false }) { options.forEach { o -> DropdownMenuItem({ Text(name(o)) }, { open = false; onSelect(o) }) } }
        }
    }
}

@Composable
fun ColorRow(label: String, hex: String, onChange: (String) -> Unit, onReset: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp).testTag("color:$label"), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(hex.ifEmpty { tr("Varsayılan", "Default", "Predeterminado") }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 10.dp))
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (hex.isEmpty()) Color.Transparent else hexColor(hex)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
    }
    if (open) ColorPickerDialog(label, hex.ifEmpty { "#888888" }, onDismiss = { open = false }, onPick = { open = false; onChange(it) },
        onReset = onReset?.let { r -> { open = false; r() } })
}

private val presets = listOf("#000000", "#1C1B1F", "#C9C7C2", "#FFFFFF", "#F5ECD9", "#4A3B2A", "#121316", "#102030", "#C00000", "#E65100", "#F9A825", "#FFE066",
    "#2E7D32", "#1A5FB4", "#7FB4FF", "#6750A4", "#AD1457", "#607D8B")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerDialog(title: String, initial: String, onDismiss: () -> Unit, onPick: (String) -> Unit, onReset: (() -> Unit)? = null) {
    val start = remember { FloatArray(3).also { AndroidColor.colorToHSV(runCatching { AndroidColor.parseColor(initial) }.getOrDefault(AndroidColor.GRAY), it) } }
    var h by remember { mutableFloatStateOf(start[0]) }
    var s by remember { mutableFloatStateOf(start[1]) }
    var v by remember { mutableFloatStateOf(start[2]) }
    var text by remember { mutableStateOf(initial.uppercase()) }
    fun current() = "#%06X".format(0xFFFFFF and AndroidColor.HSVToColor(floatArrayOf(h, s, v)))
    fun moved() { text = current() }
    fun set(hex: String) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(AndroidColor.parseColor(hex), hsv)
        h = hsv[0]; s = hsv[1]; v = hsv[2]
    }
    val valid = Regex("#[0-9A-Fa-f]{6}").matches(text)

    AlertDialog(onDismiss, title = { Text(title) },
        confirmButton = { TextButton({ onPick(text.uppercase()) }, enabled = valid) { Text(tr("Seç", "Choose", "Elegir")) } },
        dismissButton = {
            Row {
                if (onReset != null) TextButton(onReset) { Text(tr("Varsayılan", "Default", "Predeterminado")) }
                TextButton(onDismiss) { Text(tr("Vazgeç", "Cancel", "Cancelar")) }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)).pointerInput(Unit) {
                    fun pick(p: Offset) { s = (p.x / size.width).coerceIn(0f, 1f); v = 1f - (p.y / size.height).coerceIn(0f, 1f); moved() }
                    awaitEachGesture {
                        val down = awaitFirstDown(); pick(down.position); down.consume()
                        drag(down.id) { pick(it.position); it.consume() }
                    }
                }) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    drawCircle(if (v > .6f) Color.Black else Color.White, 8.dp.toPx(), Offset(s * size.width, (1 - v) * size.height), style = Stroke(2.dp.toPx()))
                }
                Canvas(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(14.dp)).pointerInput(Unit) {
                    fun pick(p: Offset) { h = (p.x / size.width).coerceIn(0f, 1f) * 359.9f; moved() }
                    awaitEachGesture {
                        val down = awaitFirstDown(); pick(down.position); down.consume()
                        drag(down.id) { pick(it.position); it.consume() }
                    }
                }) {
                    drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }))
                    drawCircle(Color.White, 11.dp.toPx(), Offset(h / 360f * size.width, size.height / 2), style = Stroke(3.dp.toPx()))
                }
                OutlinedTextField(text, { t ->
                    text = t.take(7)
                    if (Regex("#[0-9A-Fa-f]{6}").matches(text)) set(text)
                }, label = { Text(tr("Hex kodu", "Hex code", "Código hexadecimal")) }, isError = !valid, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("hex"),
                    trailingIcon = { Box(Modifier.size(24.dp).clip(CircleShape).background(if (valid) hexColor(text) else Color.Transparent)) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { p ->
                        Box(Modifier.size(30.dp).clip(CircleShape).background(hexColor(p)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { text = p; set(p) })
                    }
                }
            }
        })
}
