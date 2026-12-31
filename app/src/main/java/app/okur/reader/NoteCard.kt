package app.okur.reader

import app.okur.engine.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.okur.engine.ReadingConfig
import app.okur.ui.rememberSerif

/** A note at the foot of the page, as on the iPhone: the page stays visible above it and does not move. */
@Composable
fun NoteCard(note: ReaderController.Footnote?, config: ReadingConfig, modifier: Modifier, onClose: () -> Unit) {
    // the last note stays on the card while it slides away
    var last by remember { mutableStateOf(note) }
    if (note != null) last = note
    val size = (config.reader.fontSize - 2).coerceIn(14, 24)
    AnimatedVisibility(note != null, modifier, fadeIn() + slideInVertically { it / 2 }, fadeOut() + slideOutVertically { it / 2 }) {
        val n = last ?: return@AnimatedVisibility
        Surface(Modifier.padding(12.dp).padding(bottom = 16.dp).widthIn(max = 560.dp).fillMaxWidth().testTag("footnote"), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
            Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Dipnot", "Footnote", "Nota al pie"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClose, Modifier.testTag("footnoteClose")) { Icon(Icons.Default.Close, tr("Kapat", "Close", "Cerrar")) }
                }
                key(n) {
                    SelectionContainer(Modifier.padding(end = 12.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        Text(n.text, Modifier.testTag("footnoteText"), fontFamily = rememberSerif(), fontSize = size.sp, lineHeight = (size * 1.45f).sp)
                    }
                }
                if (n.go != null) TextButton(n.go, Modifier.offset(x = (-12).dp).testTag("footnoteGo")) { Text(tr("Notun yerine git", "Go to the note", "Ir a la nota")) } else Spacer(Modifier.height(10.dp))
            }
        }
    }
}
