package app.okur.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.*
import app.okur.engine.percent
import app.okur.engine.plural
import app.okur.engine.tr
import app.okur.engine.weave.Lexicon
import app.okur.engine.weave.WeavePlan
import app.okur.reader.languageName
import app.okur.reader.shown
import kotlinx.coroutines.launch

/** The street at night: a green, a white and a blue door, and a lamp over the blue one. */
@Composable
private fun Street(modifier: Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val u = h / 100f
    drawRect(Brush.verticalGradient(listOf(Color(0xFF14304F), Color(0xFF2B5577))))
    drawRect(Color(0xFF274F74), Offset(0f, 22 * u), Size(w, 66 * u)); drawRect(Color(0xFF1A3A5A), Offset(0f, 19 * u), Size(w, 4 * u))
    drawRect(Color(0xFF0F2740), Offset(0f, 88 * u), Size(w, 12 * u))
    fun DrawScope.door(x: Float, wide: Float, tall: Float, c: Color, panel: Color) {
        val top = 88 * u - tall
        drawRect(Color(0xFF183450), Offset(x - 2.5f * u, top - 2.5f * u), Size(wide + 5 * u, tall + 2.5f * u)); drawRect(c, Offset(x, top), Size(wide, tall))
        for (r in 0..1) for (k in 0..1) drawRect(panel, Offset(x + wide * (.12f + k * .42f), top + tall * (.1f + r * .44f)), Size(wide * .33f, tall * .34f))
        drawCircle(Color(0xFFF4CF73), 1.4f * u, Offset(x + wide * .92f, top + tall * .52f))
    }
    val blue = w - 46 * u
    val cone = Path().apply { moveTo(blue + 9 * u, 30 * u); lineTo(blue + 21 * u, 30 * u); lineTo(blue + 42 * u, 88 * u); lineTo(blue - 12 * u, 88 * u); close() }
    door(blue - 88 * u, 24 * u, 42 * u, Color(0xFF3F8A63), Color(0xFF327350)); door(blue - 45 * u, 24 * u, 42 * u, Color(0xFFE9EEF2), Color(0xFFCBD6DF))
    drawPath(cone, Color(0xFFF9DD92), alpha = .2f)
    door(blue, 30 * u, 50 * u, Color(0xFF2F86E6), Color(0xFF1256A8))
    drawRoundRect(Color(0xFFF4CF73), Offset(blue + 10 * u, 26 * u), Size(10 * u, 5 * u), CornerRadius(u))
    for (i in 0..26) { val x = (i * 73 % 100) / 100f * w; val y = (i * 41 % 84) * u; drawLine(Color(0xFFB9D6EF), Offset(x, y), Offset(x - 2 * u, y + 7 * u), .6f * u, alpha = .45f) }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(app: OkurApp, settings: AppSettings, onOpen: (Book) -> Unit, onDetails: (Long) -> Unit, onWords: () -> Unit, onStats: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val dao = app.db.dao()
    val books by remember { dao.books() }.collectAsState(initial = null)
    val words by remember { dao.words() }.collectAsState(initial = emptyList())
    var busy by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var more by remember { mutableStateOf(false) }
    // the clock stands on the night sky here, whatever the theme
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    DisposableEffect(dark) {
        val window = (context as android.app.Activity).window
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = false
        onDispose { bars.isAppearanceLightStatusBars = !dark }
    }
    fun import(block: suspend () -> ImportResult) = app.scope.launch {
        busy = true
        val r = block()
        busy = false
        if (r.added.isEmpty() && r.errors.isEmpty()) Toast.makeText(context, tr("Bu kitap zaten var", "This book is already here", "Este libro ya está aquí"), Toast.LENGTH_SHORT).show()
        errors = r.errors
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) import { app.library.import(uris) } }
    val all = books.orEmpty().sortedByDescending { maxOf(it.lastOpenedAt, it.addedAt) }

    Scaffold(contentWindowInsets = WindowInsets.navigationBars, floatingActionButton = {
        ExtendedFloatingActionButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.testTag("addBook"), containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            icon = { Icon(Icons.Default.Add, null) }, text = { Text(tr("Kitap ekle", "Add books", "Añadir libros")) })
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 104.dp)) {
            item {
                Box(Modifier.fillMaxWidth()) {
                    Street(Modifier.matchParentSize())
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color(0xCC14304F), .5f to Color.Transparent)))
                    Column(Modifier.statusBarsPadding().padding(20.dp, 12.dp, 8.dp, 0.dp).height(210.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Papyrio Dil", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = Color.White)
                            IconButton({ more = true }, Modifier.testTag("settings")) { Icon(Icons.Outlined.Settings, tr("Ayarlar", "Settings", "Ajustes"), tint = Color.White) }
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (words.isNotEmpty()) item {
                Column(Modifier.padding(20.dp, 18.dp, 20.dp, 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("${words.size} kelimeyle karşılaştın", "You have met ${plural(words.size, "word")}", "Has visto ${plural(words.size, "palabra")}"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onWords, Modifier.testTag("words")) { Text(tr("Hepsi", "All", "Todas")) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), maxLines = 2) {
                        words.filter { !it.known }.take(8).forEach { w -> Lexicon.byId[w.entry]?.let { e -> SuggestionChip(onWords, { Text(e.shown(w.target)) }) } }
                    }
                }
            }
            if (books != null && all.isEmpty()) item {
                Column(Modifier.padding(20.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("Okudukça dil değiştiren kitaplar", "Books that change language as you read", "Libros que cambian de idioma al leer"), style = MaterialTheme.typography.headlineSmall)
                    Text(tr("Türkçe ya da İngilizce bir kitap ekle. Sayfalar ilerledikçe araya İspanyolca kelimeler karışır; takıldığına dokununca anlamı çıkar. Kitabın telefondan dışarı gitmez.",
                        "Add a book in Turkish or English. As the pages go by, Spanish words slip in; touch one to see what it means. Your book never leaves the phone.",
                        "Añade un libro en turco o en inglés. A medida que avanzas aparecen palabras en español; toca una para ver qué significa. El libro nunca sale del teléfono."))
                    OutlinedButton({ import { app.library.importSample() } }, Modifier.testTag("sample")) { Text(tr("Örnek öyküyle dene", "Try the sample story", "Probar con el cuento de ejemplo")) }
                }
            }
            items(all, key = { it.id }) { b ->
                val plan = remember(b.weave) { WeavePlan.parse(b.weave) }
                Row(Modifier.combinedClickable(onLongClick = { onDetails(b.id) }) { onOpen(b) }.fillMaxWidth().padding(20.dp, 12.dp).testTag("book"), verticalAlignment = Alignment.CenterVertically) {
                    Cover(b, Modifier.width(66.dp))
                    Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (b.author.isNotBlank()) Text(b.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(when {
                            b.weave.isEmpty() -> tr("Hazır değil, dokunup dilini seç", "Touch to choose its language", "Toca para elegir el idioma")
                            plan == null -> tr("Karıştırmadan", "Without mixing", "Sin mezclar")
                            b.mixWords == 0 -> languageName(plan.target)
                            else -> tr("${languageName(plan.target)} · ${percent((b.mixShare * 100).toInt())} · ${b.mixWords} yeni kelime", "${languageName(plan.target)} · ${percent((b.mixShare * 100).toInt())} · ${plural(b.mixWords, "new word")}", "${languageName(plan.target)} · ${percent((b.mixShare * 100).toInt())} · ${plural(b.mixWords, "palabra nueva", "palabras nuevas")}")
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (b.progress > 0f) LinearProgressIndicator({ b.progress }, Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp), gapSize = 0.dp, drawStopIndicator = {})
                    }
                }
            }
        }
    }
    if (more) Sheet({ more = false }) {
        fun save(a: AppSettings) { app.scope.launch { app.prefs.setApp(a) } }
        SheetTitle(tr("Ayarlar", "Settings", "Ajustes"))
        SheetRow(Icons.Outlined.TextFields, tr("Okuma ayarları", "Reading settings", "Ajustes de lectura"), tr("Yazı, renk, sayfa", "Font, colors, page", "Letra, colores, página")) { more = false; onSettings() }
        SheetRow(Icons.Outlined.Translate, tr("Kelimelerim", "My words", "Mis palabras")) { more = false; onWords() }
        SheetRow(Icons.Outlined.BarChart, tr("Okuma istatistikleri", "Reading statistics", "Estadísticas de lectura")) { more = false; onStats() }
        Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { WarmControls(app) }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("Uygulama teması", "App theme", "Tema de la app"), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { UiTheme.entries.forEach { t -> FilterChip(settings.uiTheme == t, { save(settings.copy(uiTheme = t)) }, { Text(t.label) }) } }
            val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
            Text(tr("Papyrio Dil $version · İnternet kullanmaz. Sözlükler: FreeDict (GPL), Wiktionary (CC BY-SA), WordNet", "Papyrio Dil $version · Uses no internet. Dictionaries: FreeDict (GPL), Wiktionary (CC BY-SA), WordNet", "Papyrio Dil $version · No usa internet. Diccionarios: FreeDict (GPL), Wiktionary (CC BY-SA), WordNet"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (errors.isNotEmpty()) AlertDialog({ errors = emptyList() }, confirmButton = { TextButton({ errors = emptyList() }) { Text(tr("Tamam", "OK", "Aceptar")) } },
        title = { Text(tr("Eklenemedi", "Couldn't add", "No se pudo añadir")) }, text = { LazyColumn { items(errors) { Text(it, Modifier.padding(vertical = 4.dp)) } } })
}

@Composable
fun RemoveDialog(app: OkurApp, b: Book, onDone: () -> Unit, dismiss: () -> Unit) = AlertDialog(dismiss,
    title = { Text(tr("Kitabı kaldır", "Remove the book", "Quitar el libro")) },
    text = { Text(tr("“${b.title}” yer imleri ve notlarıyla birlikte uygulamadan kaldırılacak. Öğrendiğin kelimeler ve telefondaki asıl dosya kalır.", "“${b.title}” will be removed from the app with its bookmarks and notes. The words you learned and the original file stay.", "“${b.title}” se quitará de la app con sus marcadores y notas. Las palabras aprendidas y el archivo original se conservan.")) },
    confirmButton = { TextButton({ dismiss(); app.scope.launch { app.library.remove(b, false); onDone() } }) { Text(tr("Kaldır", "Remove", "Quitar")) } },
    dismissButton = { TextButton(dismiss) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
