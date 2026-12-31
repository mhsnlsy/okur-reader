package app.okur.ui

import app.okur.engine.uiLocale
import app.okur.engine.tr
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

private val tabs get() = listOf(tr("Tümü", "All", "Todos") to "", tr("Okunacak", "To read", "Por leer") to "to-read", tr("Okunuyor", "Reading", "Leyendo") to "currently-reading", tr("Okundu", "Read", "Leídos") to "read")
private fun day(ms: Long) = DateFormat.getDateInstance(DateFormat.MEDIUM, uiLocale).format(Date(ms))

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
            TopAppBar(title = { Text("Goodreads") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) } },
                actions = { IconButton({ if (!running) onWeb() }, enabled = conn.userId.isNotEmpty() && !running) { Icon(Icons.Default.Refresh, tr("Raflarını güncelle", "Update your shelves", "Actualizar tus estanterías")) } })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (conn.userId.isEmpty()) { Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(tr("Goodreads'e giriş yap", "Sign in to Goodreads", "Iniciar sesión en Goodreads"), style = MaterialTheme.typography.titleLarge); Button({ onWeb() }) { Text(tr("Giriş yap", "Sign in", "Iniciar sesión")) } }; return@Column }
            val counts = tabs.map { (_, shelf) -> if (shelf.isEmpty()) books.size else books.count { it.shelf == shelf } }
            ScrollableTabRow(tab, edgePadding = 12.dp) {
                tabs.forEachIndexed { i, (label, _) -> Tab(tab == i, { tab = i }, Modifier.testTag("grTab:$label"), text = { Text("$label · ${counts[i]}") }) }
            }
            val shelf = tabs[tab].second
            val shown = books.filter { shelf.isEmpty() || it.shelf == shelf }.sortedWith(compareByDescending<GoodreadsBook> { if (it.shelf == "read") it.readAt else it.addedAt }.thenBy { it.title })
            if (conn.status == "error" || conn.status == "partial") Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp, 10.dp)) {
                Text(conn.message + if (conn.lastAt > 0) tr("\nSon başarılı güncelleme: ${formatDate(conn.lastAt)}", "\nLast successful update: ${formatDate(conn.lastAt)}", "\nÚltima actualización correcta: ${formatDate(conn.lastAt)}") else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton({ onWeb() }) { Text(tr("Goodreads'i açıp oku", "Open Goodreads and read the shelves", "Abrir Goodreads y leer las estanterías"), color = MaterialTheme.colorScheme.onErrorContainer) }
                }
            }
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (books.isEmpty()) tr("Henüz Goodreads kitabı yok", "No Goodreads books yet", "Todavía no hay libros de Goodreads") else tr("Bu rafta kitap yok", "This shelf is empty", "Esta estantería está vacía"), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(if (books.isEmpty()) tr("Profil: ${conn.profileUrl}", "Profile: ${conn.profileUrl}", "Perfil: ${conn.profileUrl}") else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (books.isEmpty()) { Spacer(Modifier.height(16.dp)); Button({ onWeb() }, enabled = !running) { Text(tr("Goodreads'i açıp oku (önerilen)", "Open Goodreads and read the shelves (recommended)", "Abrir Goodreads y leer las estanterías (recomendado)")) }
                    }
                }
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.bookId }) { GoodreadsCard(it) }
                item { Text(if (conn.lastAt > 0) tr("Son güncelleme: ${formatDate(conn.lastAt)}", "Last updated: ${formatDate(conn.lastAt)}", "Última actualización: ${formatDate(conn.lastAt)}") else "", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
                b.averageRating?.let { Text(tr("Goodreads puanı: ${"%.2f".format(java.util.Locale.US, it)} / 5", "Goodreads rating: ${"%.2f".format(java.util.Locale.US, it)} / 5", "Valoración en Goodreads: ${"%.2f".format(java.util.Locale.US, it)} / 5"), style = MaterialTheme.typography.bodySmall) }
                if (b.userRating > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Senin puanın: ", "Your rating: ", "Tu valoración: "), style = MaterialTheme.typography.bodySmall)
                    repeat(5) { Icon(if (it < b.userRating) Icons.Default.Star else Icons.Outlined.StarBorder, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary) }
                }
                if (b.readAt > 0) Text(tr("Okuma tarihi: ${day(b.readAt)}", "Date read: ${day(b.readAt)}", "Fecha de lectura: ${day(b.readAt)}"), style = MaterialTheme.typography.bodySmall)
                if (b.addedAt > 0) Text(tr("Rafa eklendi: ${day(b.addedAt)}", "Shelved: ${day(b.addedAt)}", "En la estantería: ${day(b.addedAt)}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
