package app.okur.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.BookShelf
import app.okur.data.ReadingStatus
import kotlinx.coroutines.launch
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } })
    }) { content(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(app: OkurApp, id: Long, onBack: () -> Unit, onRead: () -> Unit) {
    val dao = app.db.dao()
    val book by remember { dao.bookFlow(id) }.collectAsState(initial = null)
    val times by remember { dao.readingTimes() }.collectAsState(initial = emptyList())
    val shelves by remember { dao.shelves() }.collectAsState(initial = emptyList())
    val links by remember { dao.bookShelves() }.collectAsState(initial = emptyList())
    var confirm by remember { mutableStateOf(false) }
    var notesText by remember { mutableStateOf(false) }
    val marks by remember { dao.highlights(id) }.collectAsState(initial = emptyList())
    if (notesText) { HighlightsTextScreen(app, id) { notesText = false }; return }

    Page("Kitap detayları", onBack) { padding ->
        val b = book ?: return@Page
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Cover(b, Modifier.width(150.dp))
                Spacer(Modifier.height(8.dp))
                Text(b.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(b.author.ifBlank { "Bilinmeyen yazar" }, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                LinearProgressIndicator({ b.progress }, Modifier.width(200.dp).padding(top = 8.dp).height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
                Text("%${(b.progress * 100).toInt()} okundu", style = MaterialTheme.typography.labelMedium)
                Button(onRead, Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp)) { Text(if (b.progress > 0f) "Okumaya devam et" else "Oku") }
            }
            OutlinedButton({ notesText = true }, Modifier.fillMaxWidth()) { Text("Vurgu ve notlar (metin)" + if (marks.isNotEmpty()) " · ${marks.size}" else "") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingStatus.entries.forEach { s -> FilterChip(b.readingStatus == s, { app.scope.launch { dao.setStatus(b.id, s) } }, { Text(s.label) }) }
            }
            if (shelves.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shelves.forEach { s ->
                    val member = links.any { it.bookId == b.id && it.collectionId == s.id }
                    FilterChip(member, { app.scope.launch { if (member) dao.remove(BookShelf(b.id, s.id)) else dao.add(BookShelf(b.id, s.id)) } }, { Text(s.name) })
                }
            }
            if (b.description.isNotBlank()) {
                Text("Açıklama", style = MaterialTheme.typography.titleMedium); Text(b.description)
            }
            Section("Künye") {
            listOf(
                "Biçim" to b.format, "Yayınevi" to b.publisher, "Yayın tarihi" to b.publishDate, "Dil" to b.language, "Kimlik / ISBN" to b.identifier,
                "Sayfa" to (if (b.totalPages > 0) b.totalPages.toString() else ""), "Dosya adı" to b.fileName, "Dosya boyutu" to "%.1f MB".format(b.fileSize / 1048576.0),
                "Eklenme" to formatDate(b.addedAt), "Son okuma" to formatDate(b.lastOpenedAt),
                "Toplam okuma süresi" to formatDuration(times.firstOrNull { it.bookId == b.id }?.total ?: 0),
            ).filter { it.second.isNotBlank() }.forEach { (k, v) ->
                Row { Text(k, Modifier.width(150.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v) }
            }
            }
            OutlinedButton({ confirm = true }) { Text("Kitaplıktan kaldır") }
        }
        if (confirm) RemoveDialog(app, b, onDone = onBack) { confirm = false }
    }
}

@Composable
fun StatsScreen(app: OkurApp, onBack: () -> Unit) {
    val dao = app.db.dao()
    val history by remember { dao.history() }.collectAsState(initial = emptyList())
    val books by remember { dao.books() }.collectAsState(initial = emptyList())
    val byId = books.associateBy { it.id }

    Page("Okuma istatistikleri", onBack) { padding ->
        val total = history.sumOf { it.readingTime }
        val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val days = (6 downTo 0).map { back ->
            val from = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -back) }.timeInMillis
            val to = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -back + 1) }.timeInMillis
            java.text.SimpleDateFormat("EEE", java.util.Locale.forLanguageTag("tr-TR")).format(from) to history.filter { it.lastReadAt in from until to }.sumOf { it.readingTime }
        }
        val top = days.maxOf { it.second }.coerceAtLeast(1)
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(20.dp)) {
                        Text("Toplam okuma süresi", style = MaterialTheme.typography.labelLarge)
                        Text(formatDuration(total), style = MaterialTheme.typography.headlineMedium)
                        Text("${history.size} oturum · ${books.count { it.readingStatus == ReadingStatus.FINISHED }} kitap tamamlandı · ${books.count { it.readingStatus == ReadingStatus.READING }} okunuyor")
                    }
                }
            }
            item {
                Text("Son 7 gün", style = MaterialTheme.typography.titleMedium)
                days.forEach { (name, ms) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.width(44.dp))
                        LinearProgressIndicator({ ms.toFloat() / top }, Modifier.weight(1f).height(8.dp), drawStopIndicator = {})
                        Text(formatDuration(ms), Modifier.width(100.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { Text("Kitap başına", style = MaterialTheme.typography.titleMedium) }
            items(history.groupBy { it.bookId }.map { (id, rows) -> byId[id] to rows.sumOf { it.readingTime } }.filter { it.first != null }.sortedByDescending { it.second }) { (b, ms) ->
                Row { Text("${b!!.title} · %${(b.progress * 100).toInt()}", Modifier.weight(1f)); Text(formatDuration(ms)) }
            }
            item { Text("Okuma geçmişi", style = MaterialTheme.typography.titleMedium) }
            items(history.take(100), key = { it.id }) { h ->
                Column {
                    Text(byId[h.bookId]?.title.orEmpty())
                    Text("${formatDate(h.lastReadAt)} · ${formatDuration(h.readingTime)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
