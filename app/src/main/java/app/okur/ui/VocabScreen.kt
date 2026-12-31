package app.okur.ui

import app.okur.engine.tr
import app.okur.engine.plural
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.VocabEntry
import kotlinx.coroutines.launch

private fun csvCell(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

/** The notebook as a CSV file (UTF-8 with a byte-order mark, so Excel and Numbers read Turkish letters right). */
fun vocabularyCsv(list: List<VocabEntry>): String {
    val sb = StringBuilder("\uFEFF").append(tr("Kelime,Anlam,Kitap,Tarih,Kaç kez\r\n", "Word,Meaning,Book,Date,Times\r\n", "Palabra,Significado,Libro,Fecha,Veces\r\n"))
    for (e in list.sortedBy { it.createdAt })
        sb.append(listOf(e.word, e.meaning, e.bookTitle, formatDate(e.createdAt), e.count.toString()).joinToString(",") { csvCell(it) }).append("\r\n")
    return sb.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VocabScreen(app: OkurApp, onBack: () -> Unit) {
    val dao = app.db.dao()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by remember { dao.vocabulary() }.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<VocabEntry?>(null) }
    var clearing by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val csv = remember(list) { vocabularyCsv(list) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) } }
            .onSuccess { Toast.makeText(context, tr("Kaydedildi", "Saved", "Guardado"), Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(context, tr("Kaydedilemedi", "Couldn't save", "No se pudo guardar"), Toast.LENGTH_SHORT).show() }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("Sözcük defteri · ${list.size}", "Vocabulary notebook · ${list.size}", "Cuaderno de vocabulario · ${list.size}")) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) } },
            actions = {
                IconButton({ save.launch(tr("Sozcuk defteri.csv", "Vocabulary.csv", "Vocabulario.csv")) }, enabled = list.isNotEmpty(), modifier = Modifier.testTag("vocabSave")) { Icon(Icons.Default.Save, tr("CSV olarak kaydet", "Save as CSV", "Guardar como CSV")) }
                IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_SUBJECT, tr("Sözcük defteri.csv", "Vocabulary.csv", "Vocabulario.csv")).putExtra(Intent.EXTRA_TEXT, csv)
                    context.startActivity(Intent.createChooser(send, tr("Paylaş", "Share", "Compartir")))
                }, enabled = list.isNotEmpty()) { Icon(Icons.Default.Share, tr("Paylaş", "Share", "Compartir")) }
                IconButton({ clearing = true }, enabled = list.isNotEmpty()) { Icon(Icons.Default.Delete, tr("Hepsini sil", "Delete all", "Eliminar todo")) }
            })
    }) { padding ->
        if (list.isEmpty()) Column(Modifier.padding(padding).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
            Text(tr("Henüz sözcük yok", "No words yet", "Todavía no hay palabras"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(tr("Okurken bir kelime seçip “Çevir”e bastığında kelime buraya eklenir. Buradan CSV dosyası olarak dışa aktarabilirsin.", "When you select a word while reading and tap “Translate”, it's added here. You can export the list as a CSV file.", "Cuando seleccionas una palabra al leer y tocas “Traducir”, se añade aquí. Puedes exportar la lista como archivo CSV."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { e ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable { editing = e }) {
                    Row(Modifier.padding(14.dp, 10.dp, 4.dp, 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.word, style = MaterialTheme.typography.titleMedium)
                            Text(e.meaning.ifBlank { tr("Anlam yok — dokunup ekle", "No meaning — tap to add", "Sin significado: toca para añadirlo") }, style = MaterialTheme.typography.bodyMedium, color = if (e.meaning.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                            Text(listOf(e.bookTitle, formatDate(e.createdAt)).filter { it.isNotBlank() }.joinToString(" · ") + if (e.count > 1) tr(" · ${e.count} kez", " · ${plural(e.count, "time")}", " · ${plural(e.count, "vez", "veces")}") else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ scope.launch { dao.deleteVocab(e.id) } }) { Icon(Icons.Default.Delete, tr("Sil", "Delete", "Eliminar")) }
                    }
                }
            }
        }
    }
    editing?.let { e ->
        var meaning by remember(e.id) { mutableStateOf(e.meaning) }
        AlertDialog({ editing = null }, title = { Text(e.word) },
            text = { OutlinedTextField(meaning, { meaning = it }, Modifier.fillMaxWidth(), label = { Text(tr("Anlam", "Meaning", "Significado")) }, minLines = 2) },
            confirmButton = { TextButton({ scope.launch { dao.upsertVocab(e.copy(meaning = meaning.trim())) }; editing = null }) { Text(tr("Kaydet", "Save", "Guardar")) } },
            dismissButton = { TextButton({ editing = null }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
    }
    if (clearing) AlertDialog({ clearing = false }, title = { Text(tr("Tüm sözcükler silinsin mi?", "Delete all words?", "¿Eliminar todas las palabras?")) }, text = { Text(tr("Bu işlem geri alınamaz. Önce CSV olarak kaydetmek isteyebilirsin.", "This can't be undone. You may want to save them as CSV first.", "Esto no se puede deshacer. Quizá quieras guardarlas antes como CSV.")) },
        confirmButton = { TextButton({ scope.launch { dao.clearVocab() }; clearing = false }) { Text(tr("Sil", "Delete", "Eliminar")) } }, dismissButton = { TextButton({ clearing = false }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
}
