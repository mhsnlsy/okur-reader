package app.okur.reader

import app.okur.engine.tr
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.okur.engine.Orientation
import app.okur.ui.ThinSlider

@Composable
private fun Action(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, dim: Boolean = false) {
    IconButton(onClick, Modifier.testTag(tag)) {
        Icon(icon, label, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dim) .45f else .82f), modifier = Modifier.size(23.dp))
    }
}

/** Actions, then the title between the brightness and bookmark buttons, then the brightness line. */
@Composable
fun ReaderTopPanel(
    title: String, author: String, bookmarked: Boolean, brightness: Float, systemBrightness: Boolean,
    onBack: () -> Unit, onSpeak: () -> Unit, onMap: (() -> Unit)?, onContents: () -> Unit, onSettings: () -> Unit, onInfo: () -> Unit, onSearch: () -> Unit,
    onBookmark: () -> Unit, onBrightness: (Float) -> Unit, onBrightnessDone: () -> Unit, onSystemBrightness: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface.copy(alpha = .97f), shadowElevation = 6.dp) {
        Column(Modifier.windowInsetsPadding(topInsets())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Action(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás"), "back", onBack)
                Spacer(Modifier.weight(1f))
                if (onMap != null) Action(Icons.Outlined.Map, tr("Harita", "Map", "Mapa"), "map", onMap)
                Action(Icons.AutoMirrored.Outlined.VolumeUp, tr("Sesli okuma", "Read aloud", "Leer en voz alta"), "tts", onSpeak)
                Action(Icons.AutoMirrored.Outlined.FormatListBulleted, tr("İçindekiler", "Contents", "Índice"), "toc", onContents)
                Action(Icons.Outlined.Settings, tr("Okuma ayarları", "Reading settings", "Ajustes de lectura"), "quick", onSettings)
                Action(Icons.Outlined.Info, tr("Kitap bilgileri", "Book details", "Detalles del libro"), "info", onInfo)
                Action(Icons.Outlined.Search, tr("Kitap içinde ara", "Search in book", "Buscar en el libro"), "search", onSearch)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Action(if (systemBrightness) Icons.Outlined.BrightnessAuto else Icons.Outlined.LightMode,
                    if (systemBrightness) tr("Parlaklık telefona bağlı", "Brightness follows the phone", "El brillo sigue al del teléfono") else tr("Telefon parlaklığına dön", "Use the phone's brightness", "Usar el brillo del teléfono"), "systemBrightness", onSystemBrightness)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (author.isNotBlank()) Text(author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Action(if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd, tr("Yer imi", "Bookmark", "Marcador"), "bookmark", onBookmark)
            }
            ThinSlider(brightness, onBrightness, Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("brightness"),
                label = tr("Ekran parlaklığı", "Screen brightness", "Brillo de la pantalla"), onFinished = onBrightnessDone)
        }
    }
}

/** One thin position line with the chapter and page under it. */
@Composable
fun ReaderBottomPanel(
    chapter: String, page: String, progress: Float, orientation: Orientation,
    onSeek: (Float) -> Unit, onOrientation: () -> Unit, modifier: Modifier = Modifier,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var open by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface.copy(alpha = .97f), shadowElevation = 6.dp) {
        Column(Modifier.windowInsetsPadding(bottomInsets())) {
            ThinSlider(drag ?: progress, { drag = it }, Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("seek"),
                label = tr("Okuma konumu", "Reading position", "Posición de lectura"), onFinished = { drag?.let(onSeek); drag = null })
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).offset(y = (-6).dp), verticalAlignment = Alignment.CenterVertically) {
                Action(when (orientation) {
                    Orientation.AUTO -> Icons.Outlined.ScreenRotation
                    Orientation.PORTRAIT -> Icons.Outlined.StayCurrentPortrait
                    Orientation.LANDSCAPE -> Icons.Outlined.StayCurrentLandscape
                }, tr("Ekran yönü", "Screen orientation", "Orientación de la pantalla"), "rotate", onOrientation, dim = orientation == Orientation.AUTO)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(chapter, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(drag?.let { tr("%${(it * 100).toInt()}", "${(it * 100).toInt()}%", "${(it * 100).toInt()} %") } ?: page, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    Action(Icons.Filled.MoreVert, tr("Diğer", "More", "Más"), "more", { open = true })
                    DropdownMenu(open, { open = false }) { menu { open = false } }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun topInsets() = WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun bottomInsets() = WindowInsets.navigationBarsIgnoringVisibility
