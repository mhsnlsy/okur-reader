package app.okur.ui

import app.okur.engine.uiLocale
import app.okur.engine.tr
import app.okur.engine.plural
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
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back")) } })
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

    Page(tr("Kitap detayları", "Book details"), onBack) { padding ->
        val b = book ?: return@Page
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Cover(b, Modifier.width(150.dp))
                Spacer(Modifier.height(8.dp))
                Text(b.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(b.author.ifBlank { tr("Bilinmeyen yazar", "Unknown author") }, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                LinearProgressIndicator({ b.progress }, Modifier.width(200.dp).padding(top = 8.dp).height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
                Text(tr("%${(b.progress * 100).toInt()} okundu", "${(b.progress * 100).toInt()}% read"), style = MaterialTheme.typography.labelMedium)
                Button(onRead, Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp)) { Text(if (b.progress > 0f) tr("Okumaya devam et", "Continue reading") else tr("Oku", "Read")) }
            }
            OutlinedButton({ notesText = true }, Modifier.fillMaxWidth()) { Text(tr("Vurgu ve notlar (metin)", "Highlights and notes (text)") + if (marks.isNotEmpty()) " · ${marks.size}" else "") }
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
                Text(tr("Açıklama", "Description"), style = MaterialTheme.typography.titleMedium); Text(b.description)
            }
            Section(tr("Künye", "About this book")) {
            listOf(
                tr("Biçim", "Format") to b.format, tr("Yayınevi", "Publisher") to b.publisher, tr("Yayın tarihi", "Published") to b.publishDate, tr("Dil", "Language") to b.language, tr("Kimlik / ISBN", "Identifier / ISBN") to b.identifier,
                tr("Sayfa", "Page") to (if (b.totalPages > 0) b.totalPages.toString() else ""), tr("Dosya adı", "File name") to b.fileName, tr("Dosya boyutu", "File size") to "%.1f MB".format(b.fileSize / 1048576.0),
                tr("Eklenme", "Date added") to formatDate(b.addedAt), tr("Son okuma", "Last read") to formatDate(b.lastOpenedAt),
                tr("Toplam okuma süresi", "Total reading time") to formatDuration(times.firstOrNull { it.bookId == b.id }?.total ?: 0),
            ).filter { it.second.isNotBlank() }.forEach { (k, v) ->
                Row { Text(k, Modifier.width(150.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v) }
            }
            }
            OutlinedButton({ confirm = true }) { Text(tr("Kitaplıktan kaldır", "Remove from library")) }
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

    Page(tr("Okuma istatistikleri", "Reading statistics"), onBack) { padding ->
        val total = history.sumOf { it.readingTime }
        val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val days = (6 downTo 0).map { back ->
            val from = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -back) }.timeInMillis
            val to = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -back + 1) }.timeInMillis
            java.text.SimpleDateFormat("EEE", uiLocale).format(from) to history.filter { it.lastReadAt in from until to }.sumOf { it.readingTime }
        }
        val top = days.maxOf { it.second }.coerceAtLeast(1)
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(20.dp)) {
                        Text(tr("Toplam okuma süresi", "Total reading time"), style = MaterialTheme.typography.labelLarge)
                        Text(formatDuration(total), style = MaterialTheme.typography.headlineMedium)
                        Text(tr("${history.size} oturum · ${books.count { it.readingStatus == ReadingStatus.FINISHED }} kitap tamamlandı · ${books.count { it.readingStatus == ReadingStatus.READING }} okunuyor", "${plural(history.size, "session")} · ${plural(books.count { it.readingStatus == ReadingStatus.FINISHED }, "book")} finished · ${books.count { it.readingStatus == ReadingStatus.READING }} in progress"))
                    }
                }
            }
            item {
                Text(tr("Son 7 gün", "Last 7 days"), style = MaterialTheme.typography.titleMedium)
                days.forEach { (name, ms) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.width(44.dp))
                        LinearProgressIndicator({ ms.toFloat() / top }, Modifier.weight(1f).height(8.dp), drawStopIndicator = {})
                        Text(formatDuration(ms), Modifier.width(100.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { Text(tr("Kitap başına", "By book"), style = MaterialTheme.typography.titleMedium) }
            items(history.groupBy { it.bookId }.map { (id, rows) -> byId[id] to rows.sumOf { it.readingTime } }.filter { it.first != null }.sortedByDescending { it.second }) { (b, ms) ->
                Row { Text(tr("${b!!.title} · %${(b.progress * 100).toInt()}", "${b!!.title} · ${(b.progress * 100).toInt()}%"), Modifier.weight(1f)); Text(formatDuration(ms)) }
            }
            item { Text(tr("Okuma geçmişi", "Reading history"), style = MaterialTheme.typography.titleMedium) }
            items(history.take(100), key = { it.id }) { h ->
                Column {
                    Text(byId[h.bookId]?.title.orEmpty())
                    Text("${formatDate(h.lastReadAt)} · ${formatDuration(h.readingTime)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
