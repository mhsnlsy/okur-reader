package app.okur.reader

import app.okur.engine.DictEntry
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.okur.OkurApp
import app.okur.data.*
import app.okur.engine.*
import app.okur.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Status line and read progress bar under the page. */
@Composable
fun ReaderFooter(r: ReaderSettings, p: Position?, marks: List<Float>, onSeek: (Float) -> Unit) {
    val context = LocalContext.current
    val color = if (r.navTextColor.isEmpty()) hexColor(r.palette.text).copy(alpha = .75f) else hexColor(r.navTextColor)
    val time by produceState("") {
        while (true) { value = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()); delay(5000) }
    }
    var battery by remember { mutableIntStateOf(-1) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (level >= 0 && scale > 0) battery = level * 100 / scale
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    val style = TextStyle(color = color, fontSize = (r.navBarHeight * 0.5f).coerceIn(10f, 15f).sp)
    Column(Modifier.fillMaxWidth().testTag("footer")) {
        // battery, position and clock on one small line
        if (r.showNavBar) Box(Modifier.fillMaxWidth().height(r.navBarHeight.dp).padding(horizontal = 20.dp).testTag("navBar")) {
            val indicator = p?.let {
                val approx = if (it.approximate) "~" else ""
                val pages = "${it.page} / $approx${it.pages}"
                val percent = tr("%${(it.progress * 100).toInt()}", "${(it.progress * 100).toInt()}%", "${(it.progress * 100).toInt()} %")
                when (r.indicator) {
                    Indicator.PAGES -> if (r.showPageNumbers) "$pages · $percent" else percent
                    Indicator.PERCENT -> if (r.showPageNumbers) "$percent · $pages" else percent
                    Indicator.CHAPTERS -> tr("Bölüm ${it.chapterIndex + 1} / ${it.chapterCount}", "Chapter ${it.chapterIndex + 1} / ${it.chapterCount}", "Capítulo ${it.chapterIndex + 1} / ${it.chapterCount}") + " · $percent"
                }
            }.orEmpty()
            if (r.showBattery && battery >= 0) Text(tr("%$battery pil", "$battery% battery", "$battery % de batería"), style = style, modifier = Modifier.align(Alignment.CenterStart).testTag("battery"))
            Text(indicator, style = style, maxLines = 1, modifier = Modifier.align(Alignment.Center).testTag("indicator"))
            if (r.showTime) Text(time, style = style, modifier = Modifier.align(Alignment.CenterEnd).testTag("clock"))
        }
        if (r.showProgress) {
            val fill = hexColor(r.progressColor)
            val height = r.progressHeight.dp
            Box(Modifier.fillMaxWidth().height(maxOf(height, 8.dp)).testTag("progress").pointerInput(Unit) {
                detectTapGestures { onSeek(it.x / size.width) }
            }, Alignment.BottomCenter) {
                Canvas(Modifier.fillMaxWidth().height(height)) {
                    drawRect(color.copy(alpha = .14f))
                    drawRect(fill, size = Size(size.width * (p?.progress ?: 0f), size.height))
                    if (r.chapterMarks) marks.forEach { m ->
                        drawRect(color.copy(alpha = .5f), topLeft = Offset((size.width * m).coerceAtMost(size.width - 1.dp.toPx()), 0f), size = Size(1.dp.toPx(), size.height))
                    }
                }
            }
        }
    }
}

/** The quick settings panel; every change applies at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickPanel(app: OkurApp, pdf: Boolean, config: ReadingConfig, session: ConfigSession, pdfSettings: PdfSettings, onAdvanced: () -> Unit, close: () -> Unit) {
    val r = config.reader
    fun set(x: ReaderSettings) = session.update(config.copy(reader = x))
    fun setPdf(p: PdfSettings) { app.scope.launch { app.prefs.setPdf(p) } }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), scrimColor = Color.Transparent) {
        NightLight()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("quickPanel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeSwatches(r) { set(r.copy(theme = it)) }
            if (pdf) {
                ChoiceRow(tr("Sayfa görünümü", "Page view", "Vista de página"), PdfMode.entries, pdfSettings.mode, { it.label }) { setPdf(pdfSettings.copy(mode = it)) }
                // pages below each other always fill the width
                if (pdfSettings.mode != PdfMode.CONT) ChoiceRow(tr("Sığdırma", "Fit", "Ajuste"), PdfFit.entries, pdfSettings.fit, { it.label }) { setPdf(pdfSettings.copy(fit = it)) }
                // scrolling never changes the zoom
                if (pdfSettings.mode != PdfMode.CONT) SwitchRow(tr("Sayfa değişince aynı zoom korunsun", "Keep the zoom when the page changes", "Conservar el zoom al cambiar de página"), pdfSettings.keepZoom, { setPdf(pdfSettings.copy(keepZoom = it)) })
                SwitchRow(tr("Temayı PDF sayfasına uygula", "Apply the theme to PDF pages", "Aplicar el tema a las páginas PDF"), pdfSettings.applyTheme, { setPdf(pdfSettings.copy(applyTheme = it)) }, tr("Yalnız renkler değişir, sayfa düzeni korunur", "Only the colors change; the layout stays the same", "Solo cambian los colores; la disposición sigue igual"))
                StepRow(tr("Karartma", "Dimming", "Atenuación"), pdfSettings.dim, 0f..0.7f, 0.05f, { tr("%${(it * 100).toInt()}", "${(it * 100).toInt()}%", "${(it * 100).toInt()} %") }) { setPdf(pdfSettings.copy(dim = it)) }
            } else {
                SwitchRow(tr("EPUB stil ayarlarını uygula", "Use the book's EPUB styles", "Usar los estilos EPUB del libro"), r.useBookCss, { set(r.copy(useBookCss = it)) }, tr("Kitabın kendi CSS'i", "The book's own CSS", "El CSS propio del libro"))
                DropRow(tr("Yazı tipi", "Font", "Tipo de letra"), app.fonts.families(), r.fontFamily, { it }) { set(r.copy(fontFamily = it)) }
                StepRow(tr("Yazı boyutu", "Font size", "Tamaño de letra"), r.fontSize.toFloat(), 10f..48f, 1f, { "${it.toInt()}" }) { set(r.copy(fontSize = it.toInt())) }
                val margin = (r.marginLeft + r.marginRight) / 2
                StepRow(tr("Kenar boşluğu", "Margins", "Márgenes"), margin.toFloat(), 0f..72f, 4f, { "${it.toInt()} dp" }) {
                    val v = it.toInt()
                    set(r.copy(marginLeft = v, marginRight = v, marginTop = (v * 5 / 6), marginBottom = (v * 2 / 3)))
                }
            }
            WarmControls(app)
            ChoiceRow(tr("Ekran yönü", "Screen orientation", "Orientación de la pantalla"), Orientation.entries, r.orientation, { mapOf(Orientation.AUTO to tr("Otomatik", "Automatic", "Automático"), Orientation.PORTRAIT to tr("Dikey", "Portrait", "Vertical"), Orientation.LANDSCAPE to tr("Yatay", "Landscape", "Horizontal")).getValue(it) }) { set(r.copy(orientation = it)) }
            SwitchRow(tr("Bu kitaba özel ayarlar", "Settings for this book only", "Ajustes solo para este libro"), session.perBook, session::changePerBook)
            Button(onAdvanced, Modifier.fillMaxWidth().testTag("advanced")) { Text(tr("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")) }
        }
    }
}

/** Day, Sepia and Night as little sheets of their own paper. */
@Composable
fun ThemeSwatches(r: ReaderSettings, onSelect: (Theme) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(Theme.DAY, Theme.SEPIA, Theme.NIGHT).forEach { t ->
            val p = r.palettes[t] ?: Palette.default(t)
            val chosen = r.theme == t
            Surface({ onSelect(t) }, Modifier.weight(1f).height(58.dp).testTag("theme:${t.name}"), shape = MaterialTheme.shapes.medium,
                color = hexColor(p.background), contentColor = hexColor(p.text),
                border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text("Aa", style = MaterialTheme.typography.titleMedium)
                    Text(themeName(t), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsSheet(app: OkurApp, controller: ReaderController, bookmarks: List<Bookmark>, highlights: List<Highlight>, onEditHighlight: (Long) -> Unit, close: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NightLight()
        TabRow(tab) {
            listOf(tr("İçindekiler", "Contents", "Índice"), tr("Yer imleri", "Bookmarks", "Marcadores"), tr("Notlar", "Notes", "Notas")).forEachIndexed { i, t -> Tab(tab == i, { tab = i }, Modifier.testTag("tab:$t"), text = { Text(t) }) }
        }
        fun go(location: String) { controller.jumpTo(location); close() }
        when (tab) {
            0 -> {
                val current = controller.position?.chapter
                val state = rememberLazyListState((controller.toc.indexOfFirst { it.title == current } - 3).coerceAtLeast(0))
                LazyColumn(Modifier.fillMaxSize(), state) {
                    if (controller.toc.isEmpty()) item { Text(tr("Bu kitapta içindekiler tablosu yok.", "This book has no table of contents.", "Este libro no tiene índice."), Modifier.padding(24.dp)) }
                    items(controller.toc) { t ->
                        Text(t.title, Modifier.fillMaxWidth().clickable { go(t.location) }.padding(start = (20 + t.depth * 18).dp, end = 20.dp, top = 14.dp, bottom = 14.dp).testTag("tocItem"),
                            color = if (t.title == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (t.title == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            1 -> LazyColumn(Modifier.fillMaxSize()) {
                if (bookmarks.isEmpty()) item { Text(tr("Henüz yer imi yok.", "No bookmarks yet.", "Todavía no hay marcadores."), Modifier.padding(24.dp)) }
                items(bookmarks, key = { it.id }) { b ->
                    ListItem({ Text(b.title, maxLines = 2) }, Modifier.clickable { go(controller.toPage(b.location)) }.testTag("bookmarkItem"),
                        supportingContent = { Text(formatDate(b.createdAt)) },
                        trailingContent = { IconButton({ app.scope.launch { app.db.dao().delete(b) } }) { Icon(Icons.Default.Delete, tr("Yer imini sil", "Delete bookmark", "Eliminar marcador")) } })
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize()) {
                if (highlights.isEmpty()) item { Text(tr("Metne uzun basıp seçerek vurgu ve not ekleyebilirsin.", "Press and hold text to select it, then highlight it or add a note.", "Mantén pulsado el texto para seleccionarlo y después resáltalo o añade una nota."), Modifier.padding(24.dp)) }
                items(highlights, key = { it.id }) { h ->
                    ListItem({ Text(h.selectedText, maxLines = 3) }, Modifier.clickable {
                        val p = controller.toPage(h.location).split(':'); go("${p[0]}:${if (controller is PdfController) 0 else p[1]}")
                    },
                        supportingContent = { if (h.note.isNotEmpty()) Text(h.note) },
                        leadingContent = { Box(Modifier.size(16.dp).clip(CircleShape).background(hexColor(h.color))) },
                        trailingContent = { IconButton({ close(); onEditHighlight(h.id) }) { Icon(Icons.Default.Edit, tr("Notu düzenle", "Edit note", "Editar nota")) } })
                }
            }
        }
    }
}

@Composable
fun SearchPanel(controller: ReaderController, query: String, onQuery: (String) -> Unit, hits: List<SearchItem>, onHits: (List<SearchItem>) -> Unit,
                onPick: (Int) -> Unit, close: () -> Unit) {
    var searched by remember { mutableStateOf(hits.isNotEmpty()) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run() {
        if (query.isBlank() || running) return
        running = true
        scope.launch { onHits(controller.search(query)); running = false; searched = true }
    }
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) }
                TextField(query, onQuery, Modifier.weight(1f).testTag("searchField"), placeholder = { Text(tr("Kitap içinde ara", "Search in book", "Buscar en el libro")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }))
                IconButton({ run() }, Modifier.testTag("runSearch")) { Icon(Icons.Default.Search, tr("Ara", "Search", "Buscar")) }
            }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (searched && !running) Text(if (hits.isEmpty()) tr("Sonuç bulunamadı", "No results", "Sin resultados") else tr("${hits.size}${if (hits.size >= 500) "+" else ""} sonuç", "${hits.size}${if (hits.size >= 500) "+" else ""} ${if (hits.size == 1) "result" else "results"}", "${hits.size}${if (hits.size >= 500) "+" else ""} ${if (hits.size == 1) "resultado" else "resultados"}"), Modifier.padding(16.dp, 8.dp))
            val mark = MaterialTheme.colorScheme.primary
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(hits) { i, h ->
                    ListItem({
                        Text(buildAnnotatedString {
                            append("…" + h.before)
                            withStyle(SpanStyle(color = mark, fontWeight = FontWeight.Bold)) { append(h.match) }
                            append(h.after + "…")
                        })
                    }, Modifier.clickable { onPick(i) }.testTag("hit"), supportingContent = { Text(h.label) })
                }
            }
        }
    }
}

val highlightColors = listOf("#FFD54F", "#81C784", "#64B5F6", "#F48FB1")

/** Floating menu next to the selected text: the translation of a short selection, highlight colours, copy, note, translate (Google Translate popup), web search, share. */
@Composable
fun SelectionPopup(
    sel: Selection, page: androidx.compose.ui.geometry.Rect,
    onHighlight: (String) -> Unit, onCopy: () -> Unit, onNote: () -> Unit, onTranslate: () -> Unit,
    onSearch: () -> Unit, onShare: () -> Unit, onClose: () -> Unit, translation: String? = null,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val gap = with(density) { 14.dp.roundToPx() }
    val handles = with(density) { 46.dp.roundToPx() }
    val selTop = page.top + sel.top * page.height
    val selBottom = page.top + sel.bottom * page.height
    var y = selTop - size.height - gap
    if (y < page.top + gap) y = selBottom + handles // no room above: go under the selection handles
    y = y.coerceIn(page.top, maxOf(page.top, page.bottom - size.height))
    val x = page.left + (page.width - size.width) / 2f
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 10.dp, shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .offset { androidx.compose.ui.unit.IntOffset(x.toInt(), y.toInt()) }
            .widthIn(max = with(density) { (page.width - 16.dp.toPx()).toDp() })
            .alpha(if (size == androidx.compose.ui.unit.IntSize.Zero) 0f else 1f)
            .onSizeChanged { size = it }.testTag("selectionBar"),
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!translation.isNullOrBlank()) {
                Text(translation, Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onTranslate).padding(horizontal = 12.dp, vertical = 8.dp).testTag("quickTranslation"),
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                HorizontalDivider(Modifier.padding(bottom = 2.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                highlightColors.forEach { c ->
                    Box(Modifier.padding(horizontal = 8.dp, vertical = 5.dp).size(30.dp).clip(CircleShape).background(hexColor(c)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { onHighlight(c) }.testTag("highlight:$c"))
                }
                IconButton(onClose, Modifier.size(40.dp)) { Icon(Icons.Default.Close, tr("Seçimi kaldır", "Clear selection", "Quitar la selección"), Modifier.size(20.dp)) }
            }
            HorizontalDivider(Modifier.padding(vertical = 2.dp))
            Row {
                PopupAction(Icons.Default.ContentCopy, tr("Kopyala", "Copy", "Copiar"), Modifier.testTag("copy"), onCopy)
                PopupAction(Icons.Default.EditNote, tr("Not", "Note", "Nota"), Modifier.testTag("note"), onNote)
                PopupAction(Icons.Default.Translate, tr("Çevir", "Translate", "Traducir"), Modifier, onTranslate)
                PopupAction(Icons.Default.Search, "Web", Modifier, onSearch)
                PopupAction(Icons.Default.Share, tr("Paylaş", "Share", "Compartir"), Modifier, onShare)
            }
        }
    }
}

@Composable
private fun PopupAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp).widthIn(min = 46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
fun NoteDialog(text: String, note: String, color: String, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (String, String) -> Unit) {
    var value by remember { mutableStateOf(note) }
    var chosen by remember { mutableStateOf(color) }
    AlertDialog(onDismiss, title = { Text(tr("Vurgu ve not", "Highlight and note", "Resaltado y nota")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("“${text.take(200)}”", style = MaterialTheme.typography.bodySmall)
                Row {
                    highlightColors.forEach { c ->
                        Box(Modifier.padding(4.dp).size(28.dp).clip(CircleShape).background(hexColor(c))
                            .border(if (c == chosen) 3.dp else 1.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { chosen = c })
                    }
                }
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().testTag("noteField"), label = { Text(tr("Not", "Note", "Nota")) }, minLines = 2)
            }
        },
        confirmButton = { TextButton({ onSave(value.trim(), chosen) }, Modifier.testTag("saveNote")) { Text(tr("Kaydet", "Save", "Guardar")) } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onDelete) { Text(tr("Sil", "Delete", "Eliminar")) }
                TextButton(onDismiss) { Text(tr("Vazgeç", "Cancel", "Cancelar")) }
            }
        })
}

@Composable
fun SpeechBar(speech: Speech, rate: Float, onSettings: () -> Unit, onRate: (Float) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth().testTag("speechBar")) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ speech.skip(-1) }) { Icon(Icons.Default.SkipPrevious, tr("Önceki cümle", "Previous sentence", "Frase anterior")) }
            IconButton({ if (speech.paused) speech.resume() else speech.pause() }) { Icon(if (speech.paused) Icons.Default.PlayArrow else Icons.Default.Pause, tr("Duraklat / devam", "Pause / resume", "Pausar / reanudar")) }
            IconButton({ speech.skip(1) }) { Icon(Icons.Default.SkipNext, tr("Sonraki cümle", "Next sentence", "Frase siguiente")) }
            TextButton({ val next = listOf(0.75f, 1f, 1.25f, 1.5f, 2f); onRate(next[(next.indexOf(rate) + 1) % next.size]) }) { Text("${rate}x") }
            Spacer(Modifier.weight(1f))
            IconButton(onSettings) { Icon(Icons.Default.Settings, tr("Ses ayarları", "Voice settings", "Ajustes de voz")) }
            IconButton({ speech.stopAll() }) { Icon(Icons.Default.Stop, tr("Sesli okumayı kapat", "Stop reading aloud", "Detener la lectura en voz alta")) }
        }
    }
}


/** What the in-app dictionary dialog shows: the selection, what the offline dictionary found (or null), and whether the phone is online. */
class DictView(val text: String, val entry: DictEntry?, val online: Boolean, val saved: Boolean)

/** The offline dictionary, shown by the "Çevir" button when there is no connection (or no Google Translate app) to show its popup. */
@Composable
fun DictionaryDialog(v: DictView, bookLanguage: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var dict by remember { mutableStateOf(DictPrefs.selected(context)) }
    val entry by produceState(v.entry, dict) { value = if (dict == DictPrefs.selected(context) && v.entry != null) v.entry else OfflineDictionary.lookup(context, v.text, dict) }
    AlertDialog(onDismiss,
        title = { Text(v.text.trim().take(60)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dict.entries.forEach { d -> FilterChip(dict == d, { dict = d; DictPrefs.select(context, d) }, { Text(d.label, style = MaterialTheme.typography.labelSmall) }) }
                }
                val e = entry
                if (e != null) {
                    if (!e.headword.equals(v.text.trim(), ignoreCase = true) && !v.text.trim().contains(' ')) Text(tr("Sözlük maddesi: ${e.headword}", "Dictionary entry: ${e.headword}", "Entrada del diccionario: ${e.headword}"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    OfflineDictionary.lines(e.meaning).forEachIndexed { i, line ->
                        val n = OfflineDictionary.lines(e.meaning).size
                        // long entries run on into idioms and phrases: the senses first, the rest on a tap
                        var open by remember(line) { mutableStateOf(false) }
                        val long = line.length > 260
                        val shown = if (!long || open) line else line.take(260).let { cut -> val k = maxOf(cut.lastIndexOf(';'), cut.lastIndexOf(',')); (if (k > 80) cut.take(k) else cut).trim() + " …" }
                        Text(if (n > 1 && !line.contains(": ")) "${i + 1}. $shown" else shown, style = MaterialTheme.typography.bodyLarge,
                            modifier = if (long && !open) Modifier.clickable { open = true } else Modifier)
                    }
                } else Text(if (v.online) tr("Sözlükte bulunamadı.", "Not found in the dictionary.", "No está en el diccionario.") else tr("Sözlükte bulunamadı. İnternete bağlanınca “Çevir” Google Çeviri'yi açar.", "Not found in the dictionary. When you're online, “Translate” opens Google Translate.", "No está en el diccionario. Con conexión, “Traducir” abre el Traductor de Google."), style = MaterialTheme.typography.bodyMedium)
                if (v.saved) Text(tr("Sözcük defterine eklendi.", "Added to your vocabulary notebook.", "Añadida a tu cuaderno de vocabulario."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("Çevrimdışı sözlük: ${dict.label} · ${dict.credit}", "Offline dictionary: ${dict.label} · ${dict.credit}", "Diccionario sin conexión: ${dict.label} · ${dict.credit}"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Kapat", "Close", "Cerrar")) } },
        dismissButton = if (v.online) ({ TextButton({ TextActions.translate(context, v.text, bookLanguage); onDismiss() }) { Text(tr("Google Çeviri'de aç", "Open in Google Translate", "Abrir en el Traductor de Google")) } }) else null)
}
