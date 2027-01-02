package app.okur.reader

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditLocationAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.okur.OkurApp
import app.okur.data.Book
import app.okur.data.BookPlace
import app.okur.engine.places.*
import app.okur.engine.*
import app.okur.ui.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream

private val BookPlace.first get() = mentions.substringBefore(';')
private val BookPlace.kindLabel get() = (PlaceKind.entries.firstOrNull { it.name == kind } ?: PlaceKind.PLACE).label

private fun Color.css() = "#%06X".format(toArgb() and 0xFFFFFF)

/** The map page (assets/map) in a WebView of its own: it may load the map's background and nothing else. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class MapPage(context: Context, private val setup: JSONObject, private val onEvent: (JSONObject) -> Unit) : WebView(context) {
    private val main = Handler(Looper.getMainLooper())
    private var loaded = false
    private val waiting = ArrayList<String>()

    init {
        settings.apply {
            javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; textZoom = 100
            cacheMode = if (Connectivity.online(context)) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
        }
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        // a page in a view that wraps its content has no height of its own
        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        addJavascriptInterface(object {
            @JavascriptInterface fun onEvent(json: String) { main.post { runCatching { event(JSONObject(json)) } } }
        }, "OkurBridge")
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean { if (app.okur.BuildConfig.DEBUG) android.util.Log.i("PLACES", "page: ${m.message().take(300)} (${m.sourceId()?.takeLast(30)}:${m.lineNumber()})"); return true }
        }
        webViewClient = object : WebViewClient() {
            // the credits under the map are links
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.hasGesture() && r.url.scheme == "https") runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, r.url)) }
                return true
            }
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = when {
                r.url.host == "okur.local" && r.url.path.orEmpty().startsWith("/map/") -> runCatching {
                    val name = r.url.lastPathSegment.orEmpty()
                    WebResourceResponse(Mime.of(name), "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), context.assets.open("map/$name"))
                }.getOrElse { nothing() }
                r.url.host == "tiles.openfreemap.org" && r.url.scheme == "https" -> null
                r.url.scheme == "blob" || r.url.scheme == "data" -> null
                else -> nothing()
            }
            private fun nothing() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        loadUrl("https://okur.local/map/map.html")
    }
    private fun event(e: JSONObject) {
        if (e.getString("type") == "loaded") { loaded = true; evaluateJavascript("PM.init($setup)", null); waiting.forEach { evaluateJavascript(it, null) }; waiting.clear() }
        else onEvent(e)
    }
    fun run(script: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { run(script) }; return }
        if (loaded) evaluateJavascript(script, null) else waiting += script
    }
    fun close() { main.removeCallbacksAndMessages(null); loaded = false; destroy() }
    fun center(result: (Double, Double) -> Unit) = evaluateJavascript("PM.center()") { raw ->
        runCatching { JSONArray(JSONTokener(raw).nextValue() as String) }.getOrNull()?.let { result(it.getDouble(0), it.getDouble(1)) }
    }
}

/** What the edit sheet works on: a place that is being moved, or a new one. */
private data class Edit(val place: BookPlace?, val name: String)

/** Before the first map: what is sent where. Nothing is asked and no map is loaded until the reader agrees. */
@Composable
fun BookMapScreen(app: OkurApp, book: Book, controller: ReflowController, dark: Boolean, onClose: () -> Unit, onGo: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val allowed by remember { app.prefs.mapAllowed }.collectAsState(initial = null)
    if (allowed == true) { BookMap(app, book, controller, dark, onClose, onGo); return }
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize().testTag("bookMap"), color = MaterialTheme.colorScheme.surface) {
        if (allowed == false) Column(Modifier.windowInsetsPadding(topInsets()).windowInsetsPadding(bottomInsets()).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp).testTag("mapNote"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("Kitabın haritası", "Map of the book", "Mapa del libro"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("Papyrio kitapta geçen yer adlarını bu telefonda bulur. Nerede olduklarını öğrenmek için yalnızca bu adları internette Wikidata ve OpenStreetMap'e sorar.",
                "Papyrio finds the place names in the book on this phone. To learn where they are, it looks up only these names on the internet, at Wikidata and OpenStreetMap.", "Papyrio busca en este teléfono los nombres de lugar del libro. Para saber dónde están, consulta en internet, en Wikidata y OpenStreetMap, solo esos nombres."), style = MaterialTheme.typography.bodyLarge)
            Text(tr("Kitabın metni telefondan çıkmaz.", "The text of the book never leaves the phone.", "El texto del libro nunca sale del teléfono."), style = MaterialTheme.typography.bodyLarge)
            Text(tr("Arama birkaç dakika sürer, bu sırada okumaya devam edebilirsin. Harita görüntüsü OpenFreeMap'ten gelir.", "The search takes a few minutes; you can keep reading meanwhile. The map itself comes from OpenFreeMap.", "La búsqueda tarda unos minutos; mientras tanto puedes seguir leyendo. El mapa procede de OpenFreeMap."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({ scope.launch { app.prefs.setMapAllowed(true) } }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("mapAllow")) { Text(tr("Yerleri ara", "Find the places", "Buscar los lugares")) }
            TextButton(onClose, Modifier.fillMaxWidth()) { Text(tr("Vazgeç", "Cancel", "Cancelar")) }
        }
    }
}

/** The places of the book on a map, as far as it has been read. */
@Composable
private fun BookMap(app: OkurApp, book: Book, controller: ReflowController, dark: Boolean, onClose: () -> Unit, onGo: (String) -> Unit) {
    val context = LocalContext.current
    val dao = app.db.dao()
    val scope = rememberCoroutineScope()
    val all by remember { dao.places(book.id) }.collectAsState(initial = null)
    val scan by remember { dao.placeScan(book.id) }.collectAsState(initial = null)
    val live by remember { dao.bookFlow(book.id) }.collectAsState(initial = book)
    val running by app.places.running.collectAsState()
    var everything by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(0L) }
    var listing by rememberSaveable { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Edit?>(null) }
    var picking by remember { mutableStateOf<Edit?>(null) }
    var removed by remember { mutableStateOf<BookPlace?>(null) }
    var failed by remember { mutableStateOf(false) }
    val starts = controller.bookIndex.starts
    val reach = live?.reach.orEmpty()

    LaunchedEffect(Unit) { app.places.open(book, controller.bookIndex) }

    val shown = remember(all, reach, everything) {
        all.orEmpty().filter { !it.hidden }.filter { p -> everything || p.first.split(':').let { Reach.covers(starts, reach, it[0].toInt(), it[1].toInt()) } }
            .sortedBy { p -> p.first.split(':').let { starts[it[0].toInt()] + it[1].toInt() } }
    }
    /** How often a place was named so far; the rest of the book is not given away by the size of a number. */
    fun count(p: BookPlace) = p.mentions.split(';').count { m -> everything || m.split(':').let { Reach.covers(starts, reach, it[0].toInt(), it[1].toInt()) } }

    val colors = MaterialTheme.colorScheme
    val page = remember {
        MapPage(context, JSONObject().put("dark", dark).put("warm", !dark && colors.surface.let { it.red - it.blue > 0.04f })
            .put("colors", JSONObject().put("paper", colors.surface.css()).put("ink", colors.onSurface.css()).put("accent", colors.primary.css()))) { e ->
            when (e.getString("type")) {
                "place" -> chosen = e.getLong("id")
                "failed" -> failed = true
                "ready" -> failed = false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { page.close() } }
    var fitted by remember { mutableIntStateOf(-1) }
    LaunchedEffect(shown) {
        val points = shown.filter { it.lat != null }
        val list = JSONArray(points.map { JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lon", it.lon).put("sure", it.status == PlaceStatus.SURE.name).put("count", count(it)) })
        // the view moves only when places come or the choice between read and whole book changes, never because one was corrected
        val refit = points.isNotEmpty() && (fitted < 0 || kotlin.math.abs(points.size - fitted) > 1)
        page.run("PM.places($list, $refit, $everything)")
        if (points.isNotEmpty()) fitted = points.size
    }
    val place = shown.firstOrNull { it.id == chosen }
    LaunchedEffect(place?.id, place?.lat) { page.run("PM.select(${place?.id ?: 0}, ${place?.lat != null})") }

    fun startPick(e: Edit) {
        edit = null; chosen = 0; picking = e
        page.run(if (e.place?.lat != null) "PM.pick(true, ${e.place.lat}, ${e.place.lon})" else "PM.pick(true)")
    }
    fun stopPick() { picking = null; page.run("PM.pick(false)") }
    fun save(e: Edit, name: String, lat: Double, lon: Double, about: String, kind: PlaceKind?) {
        edit = null
        if (e.place != null) app.places.move(e.place, name, lat, lon, about, kind)
        else scope.launch {
            val id = app.places.add(book, controller.bookIndex, name, lat, lon, about, kind, controller.position?.location?.let(controller::toBook) ?: "0:0")
            // the book names it only further on: it is kept, and shown when the reader gets there
            val at = dao.placesNow(book.id).firstOrNull { it.id == id }?.first?.split(':')
            if (!everything && at != null && !Reach.covers(starts, reach, at[0].toInt(), at[1].toInt()))
                Toast.makeText(context, tr("$name eklendi. Kitapta geçtiği yere gelince haritada görünecek.", "$name was added. It will appear on the map when you reach it in the book.", "Se añadió $name. Aparecerá en el mapa cuando llegues a él en el libro."), Toast.LENGTH_LONG).show()
            else { chosen = id; page.run("PM.select($id, true)") }
        }
    }

    BackHandler {
        when {
            picking != null -> stopPick()
            chosen != 0L -> chosen = 0
            else -> onClose()
        }
    }

    Surface(Modifier.fillMaxSize().testTag("bookMap"), color = colors.surface) {
        Column(Modifier.windowInsetsPadding(topInsets())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ if (picking != null) stopPick() else onClose() }, Modifier.testTag("mapBack")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) }
                Text(tr("Kitabın haritası", "Map of the book", "Mapa del libro"), Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton({ edit = Edit(null, "") }, Modifier.testTag("mapAdd")) { Icon(Icons.Outlined.AddLocationAlt, tr("Yer ekle", "Add a place", "Añadir un lugar"), Modifier.size(23.dp)) }
                IconButton({ listing = true }, Modifier.testTag("mapList")) { Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, tr("Yer listesi", "List of places", "Lista de lugares"), Modifier.size(23.dp)) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val now = running?.takeIf { it.bookId == book.id }
                Text(when {
                    now != null -> tr("Yerler aranıyor… %${(now.part * 100).toInt()}", "Looking for places… ${(now.part * 100).toInt()}%", "Buscando lugares… ${(now.part * 100).toInt()} %")
                    scan?.state == "offline" -> tr("Bazı yerler sorulamadı", "Some places couldn't be looked up", "Algunos lugares no se pudieron consultar")
                    everything -> tr("Kitabın tamamı: ${shown.size} yer", "The whole book: ${plural(shown.size, "place")}", "Todo el libro: ${plural(shown.size, "lugar", "lugares")}")
                    else -> tr("Okuduğun yere kadar: ${shown.size} yer", "As far as you've read: ${plural(shown.size, "place")}", "Hasta donde has leído: ${plural(shown.size, "lugar", "lugares")}")
                }, Modifier.weight(1f).testTag("mapStatus"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (now == null && scan?.state == "offline") TextButton({ app.places.start(book, controller.bookIndex) }) { Text(tr("Yeniden dene", "Try again", "Intentar de nuevo")) }
                FilterChip(everything, { everything = !everything; chosen = 0; fitted = -1 }, { Text(tr("Hepsini göster", "Show all", "Mostrar todo")) }, Modifier.testTag("mapAll"))
            }
            running?.takeIf { it.bookId == book.id }?.let { LinearProgressIndicator({ it.part }, Modifier.fillMaxWidth().height(2.dp)) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView({ page }, Modifier.fillMaxSize().testTag("mapPage"))
                if (failed) Surface(Modifier.align(Alignment.Center).padding(24.dp), shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerHigh) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("Harita yüklenemedi. İnternet gelince yeniden dene. Yerler listede duruyor.", "The map couldn't be loaded. Try again when you're online. The places are in the list.", "No se pudo cargar el mapa. Inténtalo de nuevo cuando tengas conexión. Los lugares están en la lista."), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ failed = false; page.run("PM.again()") }) { Text(tr("Yeniden dene", "Try again", "Intentar de nuevo")) }
                    }
                } else if (scan?.state == "done" && running == null && shown.isEmpty()) Surface(Modifier.align(Alignment.Center).padding(24.dp), shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerHigh) {
                    Text(tr("Okuduğun yere kadar bir yer geçmedi. Okudukça burada açılacak.", "No place has been named so far. They will appear here as you read.", "Todavía no se ha nombrado ningún lugar. Se irán mostrando aquí a medida que leas."), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
                picking?.let { e ->
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = colors.surfaceContainerHigh, shadowElevation = 6.dp) {
                        Column(Modifier.padding(16.dp).windowInsetsPadding(bottomInsets())) {
                            Text(tr("Haritayı kaydır, artı işareti ${e.name} için doğru yere gelsin.", "Move the map until the cross is on the right spot for ${e.name}.", "Mueve el mapa hasta que la cruz quede en el punto correcto de ${e.name}."), style = MaterialTheme.typography.bodyMedium)
                            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                                TextButton({ stopPick() }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) }
                                TextButton({ page.center { lat, lon -> stopPick(); save(e, e.name, lat, lon, "", null) } }, Modifier.testTag("mapHere")) { Text(tr("Buraya koy", "Put it here", "Ponerlo aquí")) }
                            }
                        }
                    }
                }
                if (picking == null) place?.let { p -> PlaceCard(controller, p, count(p), Modifier.align(Alignment.BottomCenter), onClose = { chosen = 0 }, onGo = { onGo(p.first) },
                    onEdit = { edit = Edit(p, p.name) }, onRemove = { chosen = 0; app.places.hide(p); removed = p }) }
                removed?.let { p ->
                    LaunchedEffect(p.id) { kotlinx.coroutines.delay(6000); removed = null }
                    Snackbar(Modifier.align(Alignment.BottomCenter).padding(12.dp).windowInsetsPadding(bottomInsets()), action = { TextButton({ app.places.restore(p); removed = null }) { Text(tr("Geri al", "Undo", "Deshacer")) } }) {
                        Text(tr("${p.name} silindi", "${p.name} removed", "eliminados: ${p.name}"))
                    }
                }
            }
        }
    }

    if (listing) Sheet({ listing = false }) {
        SheetTitle(tr("Yerler", "Places", "Lugares"))
        if (shown.isEmpty()) Text(tr("Henüz yer yok", "No places yet", "Todavía no hay lugares"), Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        shown.forEach { p -> SheetRow(null, p.name, listOfNotNull(p.kindLabel, statusText(p), chapterOf(controller, p).ifEmpty { null }).joinToString(" · ")) { listing = false; chosen = p.id } }
    }
    edit?.let { e -> EditDialog(app, e, near = shown.lastOrNull { it.lat != null }?.let { it.lat!! to it.lon!! }, onDismiss = { edit = null }, onPick = { name -> startPick(e.copy(name = name)) }) { name, o -> save(e, name, o.lat, o.lon, o.about, o.kind) } }
}

private fun statusText(p: BookPlace) = when (p.status) {
    PlaceStatus.APPROX.name -> tr("yaklaşık", "approximate", "aproximado")
    PlaceStatus.UNKNOWN.name -> tr("yeri bilinmiyor", "location unknown", "ubicación desconocida")
    else -> null
}

private fun chapterOf(controller: ReflowController, p: BookPlace): String {
    val (c, o) = controller.toPage(p.first).split(':').map { it.toInt() }
    return controller.toc.lastOrNull { t -> t.location.split(':').map { it.toInt() }.let { (tc, to) -> tc < c || tc == c && to <= o } }?.title.orEmpty()
}

@Composable
private fun PlaceCard(controller: ReflowController, p: BookPlace, count: Int, modifier: Modifier, onClose: () -> Unit, onGo: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    Surface(modifier.fillMaxWidth().testTag("placeCard"), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp).windowInsetsPadding(bottomInsets())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("placeName"))
                    Text(listOfNotNull(p.kindLabel, statusText(p), if (count > 1) tr("$count kez geçti", "named $count times", "nombrado $count veces") else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClose) { Icon(Icons.Default.Close, tr("Kapat", "Close", "Cerrar"), Modifier.size(20.dp)) }
            }
            chapterOf(controller, p).takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            // a place that came from another device has no sentence yet
            val sentence = remember(p) { p.sentence.ifBlank { p.first.split(':').map { it.toInt() }.let { (c, o) -> Sentences.around(controller.bookIndex.texts[c], o, o + p.name.length) } } }
            if (sentence.isNotBlank()) Text(sentence, Modifier.padding(top = 4.dp, end = 12.dp).testTag("placeSentence"), style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, maxLines = 5, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onGo, Modifier.testTag("placeGo"), contentPadding = PaddingValues(horizontal = 0.dp)) { Text(tr("Sayfaya git", "Go to the page", "Ir a la página")) }
                Spacer(Modifier.weight(1f))
                IconButton(onEdit, Modifier.testTag("placeEdit")) { Icon(Icons.Outlined.EditLocationAlt, tr("Yerini düzelt", "Correct the location", "Corregir la ubicación"), Modifier.size(22.dp)) }
                IconButton(onRemove, Modifier.testTag("placeRemove")) { Icon(Icons.Outlined.DeleteOutline, tr("Yeri sil", "Remove the place", "Quitar el lugar"), Modifier.size(22.dp)) }
            }
        }
    }
}

/** A name, what the map services know under it, and the way to a spot chosen by hand. */
@Composable
private fun EditDialog(app: OkurApp, e: Edit, near: Pair<Double, Double>?, onDismiss: () -> Unit, onPick: (String) -> Unit, onSave: (String, Option) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(e.name) }
    var ask by remember { mutableStateOf(e.name) }
    var results by remember { mutableStateOf<List<Option>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun search() {
        val q = (if (e.place == null) name else ask).trim()
        if (q.length < 2 || busy) return
        busy = true
        scope.launch {
            results = runCatching { app.places.lookUp(q, near) }.onFailure { Toast.makeText(context, tr("İnternet bağlantısı yok", "No internet connection", "Sin conexión a internet"), Toast.LENGTH_SHORT).show() }.getOrNull()
            busy = false
        }
    }
    AlertDialog(onDismiss, title = { Text(if (e.place == null) tr("Yer ekle", "Add a place", "Añadir un lugar") else tr("Yerini düzelt", "Correct the location", "Corregir la ubicación")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("placeField"), label = { Text(tr("Kitaptaki adı", "Name in the book", "Nombre en el libro")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { search() })
            if (e.place != null) OutlinedTextField(ask, { ask = it }, Modifier.fillMaxWidth(), label = { Text(tr("Aranacak ad", "Name to search for", "Nombre que se busca")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { search() })
            Row { TextButton({ search() }, Modifier.testTag("placeSearch"), enabled = !busy && name.trim().length > 1) { Text(if (busy) tr("Aranıyor…", "Searching…", "Buscando…") else tr("Ara", "Search", "Buscar")) }
                TextButton({ onPick(name.trim()) }, Modifier.testTag("placePick"), enabled = name.trim().length > 1) { Text(tr("Haritadan seç", "Choose on the map", "Elegir en el mapa")) } }
            results?.let { list ->
                if (list.isEmpty()) Text(tr("Bu adla bir yer bulunamadı", "No place found under this name", "No se encontró ningún lugar con este nombre"), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(list) { o ->
                        Column(Modifier.fillMaxWidth().clickable { onSave(name.trim().ifEmpty { o.name }, o) }.padding(vertical = 10.dp).testTag("placeResult")) {
                            Text(o.name, style = MaterialTheme.typography.bodyLarge)
                            Text(listOf(o.kind.label, o.about).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text(tr("Kapat", "Close", "Cerrar")) } })
}
