package app.okur.ui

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
    val sb = StringBuilder("\uFEFF").append("Kelime,Anlam,Kitap,Tarih,Kaç kez\r\n")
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
            .onSuccess { Toast.makeText(context, "Kaydedildi", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(context, "Kaydedilemedi", Toast.LENGTH_SHORT).show() }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Sözcük defteri · ${list.size}") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } },
            actions = {
                IconButton({ save.launch("Sozcuk defteri.csv") }, enabled = list.isNotEmpty(), modifier = Modifier.testTag("vocabSave")) { Icon(Icons.Default.Save, "CSV olarak kaydet") }
                IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_SUBJECT, "Sözcük defteri.csv").putExtra(Intent.EXTRA_TEXT, csv)
                    context.startActivity(Intent.createChooser(send, "Paylaş"))
                }, enabled = list.isNotEmpty()) { Icon(Icons.Default.Share, "Paylaş") }
                IconButton({ clearing = true }, enabled = list.isNotEmpty()) { Icon(Icons.Default.Delete, "Hepsini sil") }
            })
    }) { padding ->
        if (list.isEmpty()) Column(Modifier.padding(padding).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
            Text("Henüz sözcük yok", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text("Okurken bir kelime seçip “Çevir”e bastığında kelime buraya eklenir. Buradan CSV dosyası olarak dışa aktarabilirsin.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { e ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable { editing = e }) {
                    Row(Modifier.padding(14.dp, 10.dp, 4.dp, 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.word, style = MaterialTheme.typography.titleMedium)
                            Text(e.meaning.ifBlank { "Anlam yok — dokunup ekle" }, style = MaterialTheme.typography.bodyMedium, color = if (e.meaning.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                            Text(listOf(e.bookTitle, formatDate(e.createdAt)).filter { it.isNotBlank() }.joinToString(" · ") + if (e.count > 1) " · ${e.count} kez" else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ scope.launch { dao.deleteVocab(e.id) } }) { Icon(Icons.Default.Delete, "Sil") }
                    }
                }
            }
        }
    }
    editing?.let { e ->
        var meaning by remember(e.id) { mutableStateOf(e.meaning) }
        AlertDialog({ editing = null }, title = { Text(e.word) },
            text = { OutlinedTextField(meaning, { meaning = it }, Modifier.fillMaxWidth(), label = { Text("Anlam") }, minLines = 2) },
            confirmButton = { TextButton({ scope.launch { dao.upsertVocab(e.copy(meaning = meaning.trim())) }; editing = null }) { Text("Kaydet") } },
            dismissButton = { TextButton({ editing = null }) { Text("Vazgeç") } })
    }
    if (clearing) AlertDialog({ clearing = false }, title = { Text("Tüm sözcükler silinsin mi?") }, text = { Text("Bu işlem geri alınamaz. Önce CSV olarak kaydetmek isteyebilirsin.") },
        confirmButton = { TextButton({ scope.launch { dao.clearVocab() }; clearing = false }) { Text("Sil") } }, dismissButton = { TextButton({ clearing = false }) { Text("Vazgeç") } })
}
