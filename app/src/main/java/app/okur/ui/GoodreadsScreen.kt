package app.okur.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.*
import app.okur.engine.GoodreadsRss
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val tabs = listOf("Tümü" to "", "Okunacak" to "to-read", "Okunuyor" to "currently-reading", "Okundu" to "read")
private fun day(ms: Long) = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

/** The user's Goodreads shelves (public RSS), a library view of its own: these books are not in the Papyrio library. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoodreadsScreen(app: OkurApp, onBack: () -> Unit, onWeb: () -> Unit) {
    val dao = app.db.dao()
    val books by remember { dao.goodreads() }.collectAsState(initial = emptyList())
    val conn by remember { app.prefs.goodreads }.collectAsState(initial = GoodreadsConnection(""))
    val running by app.goodreads.running.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch { snackbar.showSnackbar(app.goodreads.importCsv(uri)) }
    }
    fun sync() { app.scope.launch { val r = app.goodreads.sync(); snackbar.showSnackbar(r) } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(title = { Text("Goodreads") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } },
                actions = { IconButton({ if (!running) onWeb() }, enabled = conn.userId.isNotEmpty() && !running) { Icon(Icons.Default.Refresh, "Raflarını güncelle") } })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (conn.userId.isEmpty()) { Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Text("Goodreads'e giriş yap", style = MaterialTheme.typography.titleLarge); Button({ onWeb() }) { Text("Giriş yap") } }; return@Column }
            val counts = tabs.map { (_, shelf) -> if (shelf.isEmpty()) books.size else books.count { it.shelf == shelf } }
            ScrollableTabRow(tab, edgePadding = 12.dp) {
                tabs.forEachIndexed { i, (label, _) -> Tab(tab == i, { tab = i }, Modifier.testTag("grTab:$label"), text = { Text("$label · ${counts[i]}") }) }
            }
            val shelf = tabs[tab].second
            val shown = books.filter { shelf.isEmpty() || it.shelf == shelf }.sortedWith(compareByDescending<GoodreadsBook> { if (it.shelf == "read") it.readAt else it.addedAt }.thenBy { it.title })
            if (conn.status == "error" || conn.status == "partial") Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp, 10.dp)) {
                Text(conn.message + if (conn.lastAt > 0) "\nSon başarılı güncelleme: ${formatDate(conn.lastAt)}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton({ onWeb() }) { Text("Goodreads'i açıp oku", color = MaterialTheme.colorScheme.onErrorContainer) }
                }
            }
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (books.isEmpty()) "Henüz Goodreads kitabı yok" else "Bu rafta kitap yok", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(if (books.isEmpty()) "Profil: ${conn.profileUrl}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (books.isEmpty()) { Spacer(Modifier.height(16.dp)); Button({ onWeb() }, enabled = !running) { Text("Goodreads'i açıp oku (önerilen)") }
                    }
                }
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.bookId }) { GoodreadsCard(it) }
                item { Text(if (conn.lastAt > 0) "Son güncelleme: ${formatDate(conn.lastAt)}" else "", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun GoodreadsCard(b: GoodreadsBook) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            GoodreadsCover(b, Modifier.width(64.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (b.author.isNotBlank()) Text(b.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AssistChip({}, label = { Text(GoodreadsRss.shelfLabel(b.shelf)) }, modifier = Modifier.height(28.dp))
                val isbn = b.isbn13.ifBlank { b.isbn }
                if (isbn.isNotBlank()) Text("ISBN $isbn", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                b.averageRating?.let { Text("Goodreads puanı: ${"%.2f".format(java.util.Locale.US, it)} / 5", style = MaterialTheme.typography.bodySmall) }
                if (b.userRating > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Senin puanın: ", style = MaterialTheme.typography.bodySmall)
                    repeat(5) { Icon(if (it < b.userRating) Icons.Default.Star else Icons.Outlined.StarBorder, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary) }
                }
                if (b.readAt > 0) Text("Okuma tarihi: ${day(b.readAt)}", style = MaterialTheme.typography.bodySmall)
                if (b.addedAt > 0) Text("Rafa eklendi: ${day(b.addedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GoodreadsCover(b: GoodreadsBook, modifier: Modifier) {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, b.coverUrl) { value = if (b.coverUrl.isBlank()) null else RemoteCover.load(context, b.coverUrl) }
    Box(modifier) {
        val bmp = image
        if (bmp != null) Image(bmp.asImageBitmap(), b.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp, 8.dp, 8.dp, 4.dp)), contentScale = ContentScale.Crop)
        else Cover(Book(title = b.title, author = b.author, fileUri = "", fileType = FileType.EPUB, addedAt = 0, fingerprint = ""), Modifier.fillMaxWidth())
    }
}
