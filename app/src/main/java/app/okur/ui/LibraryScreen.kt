package app.okur.ui

import app.okur.engine.tr
import app.okur.engine.plural
import androidx.compose.foundation.clickable
import app.okur.reader.Dict
import app.okur.reader.DictPrefs
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.*
import app.okur.engine.TextIndex
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(app: OkurApp, settings: AppSettings, onOpen: (Long) -> Unit, onDetails: (Long) -> Unit, onStats: () -> Unit, onSettings: () -> Unit, onGoodreads: () -> Unit, onGoodreadsLogin: () -> Unit, onVocab: () -> Unit, onWords: () -> Unit) {
    val context = LocalContext.current
    val dao = app.db.dao()
    val books by remember { dao.books() }.collectAsState(initial = null)
    val shelves by remember { dao.shelves() }.collectAsState(initial = emptyList())
    val links by remember { dao.bookShelves() }.collectAsState(initial = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var shelf by rememberSaveable { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var appSheet by remember { mutableStateOf(false) }
    var shelfDialog by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<Book?>(null) }

    fun import(block: suspend () -> ImportResult) {
        app.scope.launch {
            busy = true
            val r = block()
            busy = false
            val message = buildList {
                if (r.added.isNotEmpty()) add(tr("${r.added.size} kitap eklendi", "${plural(r.added.size, "book")} added", "Añadidos: ${plural(r.added.size, "libro", "libros")}"))
                if (r.duplicates.isNotEmpty()) add(tr("${r.duplicates.size} kitap zaten vardı", "${plural(r.duplicates.size, "book")} already in the library", "Ya en la biblioteca: ${plural(r.duplicates.size, "libro", "libros")}"))
            }.joinToString(", ")
            if (message.isNotEmpty()) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            errors = r.errors
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) import { app.library.import(uris) }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) import { app.library.importFolder(uri) }
    }

    val all = books.orEmpty()
    val collator = remember { Collator.getInstance(Locale.getDefault()) }
    val inShelf = links.filter { it.collectionId == shelf }.map { it.bookId }.toSet()
    val q = TextIndex.fold(query)
    val shown = all.filter {
        (status.isEmpty() || it.readingStatus.name == status) && (shelf == 0L || it.id in inShelf) &&
            (q.isBlank() || TextIndex.fold("${it.title} ${it.author}").contains(q))
    }.let { list ->
        when (settings.sort) {
            SortBy.RECENT -> list.sortedByDescending { maxOf(it.lastOpenedAt, it.addedAt) }
            SortBy.ADDED -> list.sortedByDescending { it.addedAt }
            SortBy.TITLE -> list.sortedWith { a, b -> collator.compare(a.title, b.title) }
            SortBy.AUTHOR -> list.sortedWith { a, b -> collator.compare(a.author, b.author) }
            SortBy.PROGRESS -> list.sortedByDescending { it.progress }
        }
    }
    val recent = all.filter { it.lastOpenedAt > 0 && it.readingStatus != ReadingStatus.FINISHED }.sortedByDescending { it.lastOpenedAt }.take(8)
    val showRecent = recent.isNotEmpty() && status.isEmpty() && shelf == 0L && query.isEmpty()

    Scaffold(
        floatingActionButton = {
            if (all.isNotEmpty()) ExtendedFloatingActionButton(onClick = { adding = true }, modifier = Modifier.testTag("addBook"), shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Default.Add, null) }, text = { Text(tr("Kitap ekle", "Add books", "Añadir libros")) })
        },
    ) { padding ->
        LazyVerticalGrid(
            if (settings.grid) GridCells.Adaptive(96.dp) else GridCells.Fixed(1), Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 104.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(if (settings.grid) 22.dp else 10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Kitaplığım", "My Library", "Mi biblioteca"), style = MaterialTheme.typography.headlineLarge)
                            if (all.isNotEmpty()) Text(tr("${all.size} kitap · ${all.count { it.readingStatus == ReadingStatus.READING }} okunuyor", "${plural(all.size, "book")} · ${all.count { it.readingStatus == ReadingStatus.READING }} in progress", "${plural(all.size, "libro", "libros")} · leyendo: ${all.count { it.readingStatus == ReadingStatus.READING }}"),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        RoundButton(Icons.Outlined.AutoStories, tr("Goodreads kütüphanesi", "Goodreads library", "Biblioteca de Goodreads"), accent = true, onClick = onGoodreads)
                        Spacer(Modifier.width(8.dp))
                        RoundButton(Icons.Outlined.BarChart, tr("Okuma istatistikleri", "Reading statistics", "Estadísticas de lectura"), onClick = onStats)
                        Spacer(Modifier.width(8.dp))
                        RoundButton(Icons.Outlined.Settings, tr("Ayarlar", "Settings", "Ajustes")) { appSheet = true }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (all.isNotEmpty()) SearchPill(query) { query = it }
                    if (showRecent) ContinueCards(recent, onOpen)
                    if (all.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip(tr("Tümü", "All", "Todos"), status.isEmpty() && shelf == 0L) { status = ""; shelf = 0 }
                            ReadingStatus.entries.forEach { s -> Chip(s.label, status == s.name) { status = if (status == s.name) "" else s.name } }
                            shelves.forEach { s -> Chip(s.name, shelf == s.id) { shelf = if (shelf == s.id) 0 else s.id } }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Kitaplar", "Books", "Libros"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            TextButton({ sorting = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(settings.sort.label)
                            }
                            IconButton({ app.scope.launch { app.prefs.setApp(settings.copy(grid = !settings.grid)) } }) {
                                Icon(if (settings.grid) Icons.AutoMirrored.Filled.ViewList else Icons.Outlined.GridView, tr("Görünüm", "Appearance", "Apariencia"))
                            }
                        }
                    }
                }
            }
            if (books != null && shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.size(96.dp), CircleShape, MaterialTheme.colorScheme.primaryContainer) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary) }
                    }
                    Text(if (all.isEmpty()) tr("İlk kitabını ekle", "Add your first book", "Añade tu primer libro") else tr("Eşleşen kitap yok", "No matching books", "No hay libros que coincidan"), style = MaterialTheme.typography.titleLarge)
                    if (all.isEmpty()) {
                        Text(tr("EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT veya HTML", "EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT or HTML", "EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT o HTML"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button({ adding = true }, Modifier.testTag("addBook")) { Text(tr("Kitap ekle", "Add books", "Añadir libros")) }
                    }
                }
            }
            items(shown, key = { it.id }) { b -> BookCell(b, settings.grid, { onOpen(b.id) }) { menuFor = b.id } }
        }
    }

    if (adding) Sheet({ adding = false }) {
        SheetTitle(tr("Kitap ekle", "Add books", "Añadir libros"))
        SheetRow(Icons.Outlined.Description, tr("Dosya seç", "Choose files", "Elegir archivos"), tr("EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT, HTML; birden çok seçebilirsin", "EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT, HTML; you can choose several", "EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT, HTML; puedes elegir varios")) { adding = false; pickFiles.launch(arrayOf("*/*")) }
        SheetRow(Icons.Outlined.FolderOpen, tr("Klasör içe aktar", "Import a folder", "Importar una carpeta"), tr("Klasördeki tüm kitaplar", "Every book in the folder", "Todos los libros de la carpeta")) { adding = false; pickFolder.launch(null) }
    }
    if (sorting) Sheet({ sorting = false }) {
        SheetTitle(tr("Sırala", "Sort", "Ordenar"))
        SortBy.entries.forEach { s ->
            SheetRow(null, s.label, checked = s == settings.sort) { sorting = false; app.scope.launch { app.prefs.setApp(settings.copy(sort = s)) } }
        }
    }
    all.firstOrNull { it.id == menuFor }?.let { b ->
        Sheet({ menuFor = null }) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(b, Modifier.width(52.dp))
                Column(Modifier.padding(start = 16.dp)) {
                    Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(b.author.ifBlank { tr("Bilinmeyen yazar", "Unknown author", "Autor desconocido") }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingStatus.entries.forEach { s -> Chip(s.label, s == b.readingStatus) { app.scope.launch { dao.setStatus(b.id, s) } } }
            }
            SheetRow(Icons.Outlined.Info, tr("Kitap detayları", "Book details", "Detalles del libro")) { menuFor = null; onDetails(b.id) }
            shelves.forEach { s ->
                val member = links.any { it.bookId == b.id && it.collectionId == s.id }
                SheetRow(Icons.Outlined.Folder, s.name, checked = member) {
                    app.scope.launch { val x = BookShelf(b.id, s.id); if (member) dao.remove(x) else dao.add(x) }
                }
            }
            SheetRow(Icons.Outlined.DeleteOutline, tr("Kitaplıktan kaldır", "Remove from library", "Quitar de la biblioteca")) { menuFor = null; removing = b }
        }
    }
    removing?.let { b -> RemoveDialog(app, b, onDone = {}) { removing = null } }
    if (appSheet) Sheet({ appSheet = false }) {
        fun save(a: AppSettings) { app.scope.launch { app.prefs.setApp(a) } }
        SheetTitle(tr("Ayarlar", "Settings", "Ajustes"))
        SheetRow(Icons.Outlined.TextFields, tr("Okuma ayarları", "Reading settings", "Ajustes de lectura"), tr("Yazı, renk, sayfa ve metin stilleri", "Font, colors, page and text styles", "Tipo de letra, colores, página y estilos de texto")) { appSheet = false; onSettings() }
        SheetRow(Icons.Outlined.Translate, tr("Sözcük defteri", "Vocabulary notebook", "Cuaderno de vocabulario"), tr("Çevirdiğin kelimeler · CSV olarak dışa aktar", "Words you looked up · export as CSV", "Palabras que has consultado · exportar como CSV")) { appSheet = false; onVocab() }
        SheetRow(Icons.Outlined.School, tr("Kitaplara karışan kelimeler", "Words mixed into books", "Palabras mezcladas en libros"), tr("Okurken karşılaştıkların · kısa tekrar", "The ones you met while reading · short practice", "Las que has visto al leer · repaso breve")) { appSheet = false; onWords() }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var dictPick by remember { mutableStateOf(false) }
        var dictNow by remember { mutableStateOf(DictPrefs.selected(ctx)) }
        SheetRow(Icons.Outlined.Translate, tr("Çevrimdışı sözlük", "Offline dictionary", "Diccionario sin conexión"), dictNow.label) { dictPick = true }
        if (dictPick) AlertDialog({ dictPick = false }, title = { Text(tr("Çevrimdışı sözlük", "Offline dictionary", "Diccionario sin conexión")) },
            text = { Column {
                Dict.entries.forEach { d -> Row(Modifier.fillMaxWidth().clickable { DictPrefs.select(ctx, d); dictNow = d; dictPick = false }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(dictNow == d, { DictPrefs.select(ctx, d); dictNow = d; dictPick = false })
                    Column { Text(d.label); Text(d.credit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } }
            } }, confirmButton = { TextButton({ dictPick = false }) { Text(tr("Tamam", "OK", "Aceptar")) } })
        SheetRow(Icons.Outlined.Folder, tr("Koleksiyonlar", "Collections", "Colecciones"), tr("Kitaplarını grupla", "Group your books", "Agrupa tus libros")) { appSheet = false; shelfDialog = true }
        Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { WarmControls(app) }
        AccountSync(app, onGoodreads = { appSheet = false; onGoodreadsLogin() })
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("Uygulama teması", "App theme", "Tema de la app"), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { UiTheme.entries.forEach { t -> Chip(t.label, settings.uiTheme == t) { save(settings.copy(uiTheme = t)) } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Açılışta son kitabı aç", "Open the last book at launch", "Abrir el último libro al iniciar"), Modifier.weight(1f)); Switch(settings.openLastBook, { save(settings.copy(openLastBook = it)) })
            }
            Text(tr("Papyrio ${app.packageManager.getPackageInfo(app.packageName, 0).versionName} · İnternet yalnızca Google, Goodreads, çeviri ve kitap haritası için kullanılır. Çevrimdışı sözlük: FreeDict (GPL)", "Papyrio ${app.packageManager.getPackageInfo(app.packageName, 0).versionName} · The internet is used only for Google, Goodreads, translation and book maps. Offline dictionary: FreeDict (GPL)", "Papyrio ${app.packageManager.getPackageInfo(app.packageName, 0).versionName} · Internet solo se usa para Google, Goodreads, la traducción y los mapas de los libros. Diccionario sin conexión: FreeDict (GPL)"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (errors.isNotEmpty()) AlertDialog({ errors = emptyList() }, confirmButton = { TextButton({ errors = emptyList() }) { Text(tr("Tamam", "OK", "Aceptar")) } },
        title = { Text(tr("Bazı dosyalar eklenemedi", "Some files couldn't be added", "No se pudieron añadir algunos archivos")) }, text = { LazyColumn { items(errors) { Text(it, Modifier.padding(vertical = 4.dp)) } } })
    if (shelfDialog) ShelfDialog(app, shelves) { shelfDialog = false }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, accent: Boolean = false, onClick: () -> Unit) {
    Surface(onClick, Modifier.size(44.dp).testTag(if (accent) "goodreadsButton" else label), shape = CircleShape, color = if (accent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(22.dp), tint = if (accent) MaterialTheme.colorScheme.onPrimaryContainer else LocalContentColor.current) }
    }
}

@Composable
private fun SearchPill(query: String, onChange: (String) -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().height(50.dp).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(start = 12.dp)) {
                if (query.isEmpty()) Text(tr("Kitap veya yazar ara", "Search title or author", "Buscar título o autor"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(query, onChange, Modifier.fillMaxWidth().testTag("librarySearch"), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary))
            }
            if (query.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Close, tr("Aramayı temizle", "Clear search", "Borrar la búsqueda"), Modifier.size(20.dp)) }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick, shape = CircleShape, color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
    }
}

/** The books in progress, one wide card at a time. */
@Composable
private fun ContinueCards(books: List<Book>, onOpen: (Long) -> Unit) {
    BoxWithConstraints {
        val width = if (books.size == 1) maxWidth else maxWidth - 36.dp
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(books, key = { it.id }) { b ->
                Surface({ onOpen(b.id) }, Modifier.width(width), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(b, Modifier.width(84.dp))
                        Column(Modifier.padding(start = 18.dp).weight(1f)) {
                            Text(tr("OKUMAYA DEVAM ET", "CONTINUE READING", "SEGUIR LEYENDO"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.sp)
                            Text(b.title, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(b.author.ifBlank { tr("Bilinmeyen yazar", "Unknown author", "Autor desconocido") }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Progress(b.progress, Modifier.weight(1f))
                                Text(tr("%${(b.progress * 100).toInt()}", "${(b.progress * 100).toInt()}%", "${(b.progress * 100).toInt()} %"), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Progress(value: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator({ value }, modifier.height(3.dp), trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f), gapSize = 0.dp, drawStopIndicator = {})
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCell(b: Book, grid: Boolean, onOpen: () -> Unit, onMenu: () -> Unit) {
    val click = Modifier.combinedClickable(onClick = onOpen, onLongClick = onMenu).testTag("book")
    val author = b.author.ifBlank { tr("Bilinmeyen yazar", "Unknown author", "Autor desconocido") }
    if (grid) Column(click) {
        Cover(b, Modifier.fillMaxWidth())
        Text(b.title, Modifier.padding(top = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, lineHeight = 17.sp)
        Text(author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (b.progress > 0f) Progress(b.progress, Modifier.fillMaxWidth().padding(top = 6.dp))
    } else Row(click.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(b, Modifier.width(56.dp))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontSize = 15.sp)
            Text(author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("${b.fileType.name} · ${b.readingStatus.label} · %${(b.progress * 100).toInt()}", "${b.fileType.name} · ${b.readingStatus.label} · ${(b.progress * 100).toInt()}%", "${b.fileType.name} · ${b.readingStatus.label} · ${(b.progress * 100).toInt()} %"), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
            Progress(b.progress, Modifier.fillMaxWidth())
        }
        IconButton(onMenu) { Icon(Icons.Default.MoreVert, tr("Seçenekler", "Options", "Opciones")) }
    }
}

@Composable
fun RemoveDialog(app: OkurApp, b: Book, onDone: () -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    var deleteFile by remember { mutableStateOf(false) }
    AlertDialog(dismiss,
        title = { Text(tr("Kitaplıktan kaldır", "Remove from library", "Quitar de la biblioteca")) },
        text = {
            Column {
                Text(tr("“${b.title}” yer imleri, notları ve istatistikleriyle birlikte kaldırılacak.", "“${b.title}” will be removed together with its bookmarks, notes and statistics.", "Se quitará “${b.title}” junto con sus marcadores, notas y estadísticas."))
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(deleteFile, { deleteFile = it }); Text(tr("Cihazdaki dosyayı da sil", "Also delete the file from the device", "Eliminar también el archivo del dispositivo")) }
            }
        },
        confirmButton = {
            TextButton({
                dismiss()
                app.scope.launch {
                    if (!app.library.remove(b, deleteFile)) Toast.makeText(context, tr("Asıl dosya silinemedi; kitaplıktan kaldırıldı", "The original file couldn't be deleted; the book was removed from the library", "No se pudo eliminar el archivo original; el libro se quitó de la biblioteca"), Toast.LENGTH_LONG).show()
                    onDone()
                }
            }) { Text(tr("Kaldır", "Remove", "Quitar")) }
        },
        dismissButton = { TextButton(dismiss) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
}

@Composable
private fun ShelfDialog(app: OkurApp, shelves: List<Shelf>, dismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(dismiss, title = { Text(tr("Koleksiyonlar ve kategoriler", "Collections", "Colecciones")) }, confirmButton = { TextButton(dismiss) { Text(tr("Kapat", "Close", "Cerrar")) } }, text = {
        Column {
            shelves.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, Modifier.weight(1f))
                    IconButton({ app.scope.launch { app.db.dao().delete(s) } }) { Icon(Icons.Default.Delete, tr("Sil", "Delete", "Eliminar")) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Yeni koleksiyon", "New collection", "Nueva colección")) }, singleLine = true, modifier = Modifier.weight(1f))
                IconButton({ val n = name.trim(); if (n.isNotEmpty()) { name = ""; app.scope.launch { app.db.dao().insert(Shelf(name = n)) } } }) { Icon(Icons.Default.Add, tr("Ekle", "Add", "Añadir")) }
            }
            Text(tr("Bir kitabı koleksiyona eklemek için kitaba uzun bas.", "To add a book to a collection, press and hold the book.", "Para añadir un libro a una colección, mantén pulsado el libro."), style = MaterialTheme.typography.bodySmall)
        }
    })
}

