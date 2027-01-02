package app.okur.reader

import app.okur.engine.DictEntry
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.okur.KeyRouter
import app.okur.OkurApp
import app.okur.data.*
import app.okur.engine.*
import app.okur.engine.weave.*
import app.okur.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The effective reading configuration of one book, saved as it changes. */
class ConfigSession(private val app: OkurApp, private val bookId: Long) {
    var config by mutableStateOf<ReadingConfig?>(null)
        private set
    var perBook by mutableStateOf(false)
        private set

    suspend fun load() {
        val own = readingConfig(app.db.dao().bookConfig(bookId).first())
        perBook = own != null
        config = own ?: app.prefs.config.first()
    }

    fun update(c: ReadingConfig) {
        config = c
        val own = perBook
        app.scope.launch { if (own) app.db.dao().setBookConfig(BookSettings(bookId, c.toJson())) else app.prefs.setConfig(c) }
    }

    fun changePerBook(enabled: Boolean) {
        perBook = enabled
        app.scope.launch {
            if (enabled) app.db.dao().setBookConfig(BookSettings(bookId, config!!.toJson()))
            else { app.db.dao().clearBookConfig(bookId); config = app.prefs.config.first() }
        }
    }
}

private class Opened(val book: Book, val controller: ReflowController, val woven: WovenBook?)

private suspend fun open(app: OkurApp, context: Context, id: Long): Opened {
    val dao = app.db.dao()
    val book = dao.book(id) ?: error(tr("Kitap kitaplıkta bulunamadı", "The book isn't in the library", "El libro no está en la biblioteca"))
    check(app.library.file(book).exists()) { tr("Kitap dosyası bulunamadı. Kitabı kaldırıp yeniden ekleyin.", "The book file is missing. Remove the book and add it again.", "Falta el archivo del libro. Quita el libro y vuelve a añadirlo.") }
    val plan = WeavePlan.parse(book.weave)
    val (content, index) = withContext(Dispatchers.IO) {
        val raw = app.library.openReflow(book)
        val content = if (plan == null) raw else WovenBook(raw, plan)
        content to TextIndex.build(content)
    }
    val woven = content as? WovenBook
    if (woven != null) dao.setMix(id, woven.result.share, woven.result.introduced.size)
    // views may only be created on the main thread, whatever dispatcher the caller resumes on
    return withContext(Dispatchers.Main) {
        Opened(book, ReflowController(context, content, index, app.fonts, book.location, book.visited) { v -> app.scope.launch { dao.setVisited(id, v) } }, woven)
    }
}

@Composable
fun ReaderScreen(app: OkurApp, id: Long, onBack: () -> Unit, onDetails: () -> Unit) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf<Opened?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val session = remember { ConfigSession(app, id) }
    // a new mixture builds the text again at the same place
    var version by remember { mutableIntStateOf(0) }

    LaunchedEffect(version) {
        try {
            if (version == 0) session.load()
            opened = open(app, context, id)
        } catch (e: OutOfMemoryError) {
            failure = tr("Bu kitap cihazın belleği için çok büyük.", "This book is too large for the device's memory.", "Este libro es demasiado grande para la memoria del dispositivo.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: tr("Kitap açılamadı", "The book couldn't be opened", "No se pudo abrir el libro")
        }
    }
    DisposableEffect(Unit) { onDispose { opened?.controller?.close() } }

    val o = opened
    val config = session.config
    val error = failure ?: o?.controller?.error
    when {
        error != null -> Page(tr("Kitap açılamadı", "The book couldn't be opened", "No se pudo abrir el libro"), onBack) { p -> Text(error, Modifier.padding(p).padding(24.dp).testTag("readerError")) }
        o == null || config == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        else -> key(o) { Reader(app, o.book, o.controller, o.woven, session, config, onBack) { change ->
            val at = o.controller.position?.location ?: o.book.location
            opened = null
            app.scope.launch { Mixing.change(app, o.book.id, o.woven!!, at, change); o.controller.close(); version++ }
        } }
    }
}

private enum class Panel { NONE, TOC, QUICK, ADVANCED, SEARCH, INFO, MIX }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Reader(app: OkurApp, book: Book, controller: ReflowController, woven: WovenBook?, session: ConfigSession, config: ReadingConfig, onBack: () -> Unit, onMix: ((WeavePlan, Int) -> WeavePlan) -> Unit) {
    val context = LocalContext.current
    val activity = context as Activity
    val dao = app.db.dao()
    // opening a book makes it the most recent one, even before a page is turned
    LaunchedEffect(book.id) { dao.touch(book.id, System.currentTimeMillis()) }
    val r = config.reader
    var chrome by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    val highlights by remember { dao.highlights(book.id) }.collectAsState(initial = emptyList())
    val bookmarks by remember { dao.bookmarks(book.id) }.collectAsState(initial = emptyList())
    val appSettings by remember { app.prefs.app }.collectAsState(initial = AppSettings())
    val appDark = MaterialTheme.colorScheme.surface.luminance() < .5f
    var hits by remember { mutableStateOf<List<SearchItem>>(emptyList()) }
    var hit by remember { mutableIntStateOf(-1) }
    var query by rememberSaveable { mutableStateOf("") }
    var noteFor by remember { mutableStateOf<Selection?>(null) }
    var pageRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var jumping by remember { mutableStateOf(false) }
    // null until the slider is used in this visit
    var brightness by remember { mutableStateOf<Float?>(null) }
    val phoneBrightness = remember {
        (android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0f, 1f)
    }
    val position = controller.position

    /** The place last saved. */
    val saved = remember(controller) { arrayOf(book.location) }
    remember(controller) {
        controller.onCenterTap = { chrome = !chrome }
        controller.onPosition = { p ->
            // opening a book or laying the page out anew is no reading, and must not win over what was read on another device (as in library.js)
            val moved = saved[0].isNotEmpty() && !p.shows(saved[0]); val same = if (moved) p.location else saved[0].ifEmpty { p.location }
            saved[0] = same
            val at = System.currentTimeMillis()
            app.scope.launch {
                val old = dao.book(book.id) ?: return@launch
                val status = if (p.progress >= 0.999f || old.readingStatus == ReadingStatus.FINISHED) ReadingStatus.FINISHED else ReadingStatus.READING
                if (moved) dao.savePosition(book.id, p.location, p.progress, p.page, p.pages, at, status)
                else { dao.saveSamePlace(book.id, same, p.progress, p.page, p.pages); if (status != old.readingStatus) dao.setStatus(book.id, status) }
                if (p.end.isNotEmpty()) {
                    val reach = Reach.next(controller.index.starts, old.reach, p.location, p.end, controller.turnsSinceJump)
                    if (reach != old.reach) { dao.setReach(book.id, reach); if (woven != null) Mixing.met(app, woven, controller.index, old.reach, reach) }
                }
            }
        }
    }
    LaunchedEffect(config) { controller.apply(config) }
    LaunchedEffect(highlights) { controller.setHighlights(highlights) }
    // reading time: one history row per stretch of time on screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var since = 0L
        fun begin() { if (since == 0L) since = SystemClock.elapsedRealtime() }
        fun end() {
            if (since == 0L) return
            val spent = SystemClock.elapsedRealtime() - since
            since = 0
            val at = controller.position?.location ?: return
            if (spent >= 3000) app.scope.launch {
                if (dao.book(book.id) != null) dao.insert(ReadingHistory(bookId = book.id, lastPosition = at, readingTime = spent, lastReadAt = System.currentTimeMillis()))
            }
        }
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) begin() else if (e == Lifecycle.Event.ON_PAUSE) end()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); end() }
    }

    // window level settings, undone when the reader closes
    val bars = remember { WindowCompat.getInsetsController(activity.window, activity.window.decorView) }
    val showBars = chrome || panel != Panel.NONE
    LaunchedEffect(showBars) {
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (showBars) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
    }
    val paperDark = contrast(r.palette.background, "#FFFFFF") > contrast(r.palette.background, "#000000")
    SideEffect { bars.isAppearanceLightStatusBars = !paperDark; bars.isAppearanceLightNavigationBars = !paperDark }
    LaunchedEffect(r.orientation) {
        activity.requestedOrientation = when (r.orientation) {
            Orientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            Orientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Orientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    val wanted = brightness ?: appSettings.brightness
    LaunchedEffect(wanted) {
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = if (wanted < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else wanted.coerceIn(0.01f, 1f)
        }
    }
    LaunchedEffect(r.keepScreenOn) { controller.root.keepScreenOn = r.keepScreenOn }
    DisposableEffect(r.volumeKeys) {
        KeyRouter.volume = if (r.volumeKeys) { down -> controller.turn(down); true } else null
        onDispose { KeyRouter.volume = null }
    }
    DisposableEffect(Unit) {
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.isAppearanceLightStatusBars = !appDark
            bars.isAppearanceLightNavigationBars = !appDark
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    BackHandler {
        when {
            controller.footnote != null -> controller.footnote = null
            controller.selection != null -> controller.clearSelection()
            controller.tappedWord != null -> controller.tappedWord = null
            hit >= 0 -> { hit = -1; controller.clearSearchResult(); controller.goBack() }
            controller.returnTo != null -> controller.goBack()
            else -> onBack()
        }
    }

    val paper = hexColor(r.palette.background)
    val scheme = paperScheme(paper, hexColor(r.palette.text), if (paperDark) darkAccent else lightAccent, paperDark)
    SchemeTheme(scheme) {
    Surface(Modifier.fillMaxSize(), color = paper) {
        Box(Modifier.fillMaxSize()) {
            // insets are applied whether or not the bars are visible, so showing them never reflows the text
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout))) {
                AndroidView({ controller.root }, Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { pageRect = it.boundsInRoot() }.testTag("page"))
                ReaderFooter(r, position, controller.chapterMarks) { controller.jumpSeek(it) }
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBarsIgnoringVisibility))
            }

            // the strip beside the camera, above the page
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout))
                .pointerInput(controller) { detectTapGestures { if (controller.footnote != null) controller.footnote = null else if (controller.tappedWord != null) controller.tappedWord = null else chrome = !chrome } })

            AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), fadeIn() + slideInVertically { -it / 3 }, fadeOut() + slideOutVertically { -it / 3 }) {
                val here = bookmarks.firstOrNull { it.location == position?.location }
                ReaderTopPanel(
                    title = book.title, author = book.author, bookmarked = here != null,
                    brightness = brightness ?: if (appSettings.brightness < 0) phoneBrightness else appSettings.brightness,
                    systemBrightness = brightness == null && appSettings.brightness < 0,
                    onBack = onBack, onMix = if (woven != null) ({ panel = Panel.MIX; chrome = false }) else null,
                    onContents = { panel = Panel.TOC },
                    onSettings = { panel = Panel.QUICK }, onInfo = { panel = Panel.INFO }, onSearch = { panel = Panel.SEARCH },
                    onBookmark = {
                        if (here != null) app.scope.launch { dao.delete(here) }
                        else position?.let { p ->
                            controller.excerpt { text ->
                                app.scope.launch { dao.insert(Bookmark(bookId = book.id, location = p.location, title = text, createdAt = System.currentTimeMillis())) }
                            }
                        }
                    },
                    onBrightness = { brightness = it },
                    onBrightnessDone = { brightness?.let { v -> app.scope.launch { app.prefs.setApp(appSettings.copy(brightness = v)) } } },
                    onSystemBrightness = { brightness = null; app.scope.launch { app.prefs.setApp(appSettings.copy(brightness = -1f)) } },
                )
            }

            controller.selection?.let { sel ->
                val quick by produceState<String?>(null, sel.text) {
                    value = OfflineDictionary.any(context, sel.text, woven?.plan)
                }
                if (pageRect.height > 0f) SelectionPopup(sel, pageRect, translation = quick,
                    onHighlight = { color ->
                        app.scope.launch { dao.insert(Highlight(bookId = book.id, selectedText = sel.text, location = sel.location, color = color, createdAt = System.currentTimeMillis())) }
                        controller.clearSelection()
                    },
                    onCopy = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(book.title, sel.text))
                        Toast.makeText(context, tr("Kopyalandı", "Copied", "Copiado"), Toast.LENGTH_SHORT).show()
                        controller.clearSelection()
                    },
                    onNote = { noteFor = sel },
                    onTranslate = { TextActions.translate(context, sel.text, book.language) },
                    onSearch = { TextActions.webSearch(context, sel.text) },
                    onShare = { TextActions.share(context, sel.text, book.title, book.author) },
                    onClose = { controller.clearSelection() })
            }
            Column(Modifier.align(Alignment.BottomCenter).then(if (chrome && controller.selection == null) Modifier else Modifier.windowInsetsPadding(bottomInsets()))) {
                // offered with the panels, and for a few pages after a jump without them
                controller.returnTo?.takeIf { controller.selection == null && (chrome || controller.turnsSinceJump < 3) }?.let { origin ->
                    val above = if (chrome) 0 else (if (r.showNavBar) r.navBarHeight else 0) + (if (r.showProgress) maxOf(r.progressHeight, 8) else 0)
                    Surface(Modifier.align(Alignment.CenterHorizontally).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = (above + 8).dp).testTag("return"),
                        shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ controller.goBack() }) {
                                Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(tr("Sayfa ${origin.page} · geri dön", "Back to page ${origin.page}", "Volver a la página ${origin.page}"))
                            }
                            IconButton({ controller.forgetOrigin() }) { Icon(Icons.Default.Close, tr("Kapat", "Close", "Cerrar"), Modifier.size(18.dp)) }
                        }
                    }
                }
                if (hit >= 0 && hit < hits.size) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Sonuç ${hit + 1}/${hits.size}", "Result ${hit + 1}/${hits.size}", "Resultado ${hit + 1}/${hits.size}"), Modifier.weight(1f).padding(start = 8.dp))
                        IconButton({ if (hit > 0) { hit--; controller.jumpToResult(hits[hit]) } }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("Önceki sonuç", "Previous result", "Resultado anterior")) }
                        IconButton({ if (hit < hits.size - 1) { hit++; controller.jumpToResult(hits[hit]) } }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Sonraki sonuç", "Next result", "Resultado siguiente")) }
                        IconButton({ hit = -1; controller.clearSearchResult() }) { Icon(Icons.Default.Close, tr("Aramayı kapat", "Close search", "Cerrar la búsqueda")) }
                    }
                }
                AnimatedVisibility(chrome && controller.selection == null, enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }) {
                    ReaderBottomPanel(
                        chapter = position?.chapter?.ifEmpty { book.title } ?: book.title,
                        page = position?.let { tr("${it.page} / ${if (it.approximate) "~" else ""}${it.pages} · %${(it.progress * 100).toInt()}", "${it.page} / ${if (it.approximate) "~" else ""}${it.pages} · ${(it.progress * 100).toInt()}%", "${it.page} / ${if (it.approximate) "~" else ""}${it.pages} · ${(it.progress * 100).toInt()} %") }.orEmpty(),
                        progress = position?.progress ?: 0f, orientation = r.orientation, onSeek = { controller.jumpSeek(it) },
                        onOrientation = {
                            val next = Orientation.entries[(r.orientation.ordinal + 1) % Orientation.entries.size]
                            session.update(config.copy(reader = r.copy(orientation = next)))
                        },
                    ) { close ->
                        DropdownMenuItem({ Text(tr("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")) }, { close(); panel = Panel.ADVANCED })
                        DropdownMenuItem({ Text(tr("Sayfaya veya yüzdeye git", "Go to page or percent", "Ir a página o porcentaje")) }, { close(); jumping = true })
                        DropdownMenuItem({ Text(tr("Yer imleri ve notlar", "Bookmarks and notes", "Marcadores y notas")) }, { close(); panel = Panel.TOC })
                    }
                }
            }

            NoteCard(controller.footnote, config, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bottomInsets())) { controller.footnote = null }
            WordCard(app, controller.tappedWord, woven, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bottomInsets()), onHide = { ids -> controller.tappedWord = null; onMix { p, _ -> p.copy(hidden = (p.hidden + ids).distinct()) } }) { controller.tappedWord = null }

            when (panel) {
                Panel.TOC -> ContentsSheet(app, controller, bookmarks, highlights, onEditHighlight = { controller.tappedHighlight = it }) { panel = Panel.NONE }
                Panel.QUICK -> QuickPanel(app, config, session, onAdvanced = { panel = Panel.ADVANCED }) { panel = Panel.NONE; chrome = false }
                Panel.ADVANCED -> AdvancedSettings(app, config, session::update, session.perBook, session::changePerBook) { panel = Panel.NONE }
                Panel.SEARCH -> SearchPanel(controller, query, { query = it }, hits, { hits = it }, onPick = { i ->
                    hit = i; panel = Panel.NONE; chrome = false; controller.jumpToResult(hits[i])
                }) { panel = Panel.NONE }
                Panel.MIX -> if (woven != null) MixPanel(app, woven, position, onChange = { c -> panel = Panel.NONE; onMix(c) }) { panel = Panel.NONE }
                Panel.INFO -> {
                    BackHandler { panel = Panel.NONE }
                    BookDetailScreen(app, book.id, onBack = {
                        app.scope.launch { if (dao.book(book.id) == null) onBack() else panel = Panel.NONE }
                    }, onRead = { panel = Panel.NONE })
                }
                Panel.NONE -> {}
            }
        }
    }

    if (jumping) position?.let { p -> PageDialog(p.page, p.pages, p.progress, { jumping = false }) { f -> jumping = false; controller.jumpSeek(f) } }
    controller.externalLink?.let { link ->
        AlertDialog({ controller.externalLink = null }, title = { Text(tr("Dış bağlantı", "External link", "Enlace externo")) }, text = { Text(link) },
            confirmButton = {
                TextButton({
                    controller.externalLink = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                        .onFailure { Toast.makeText(context, tr("Bu bağlantıyı açacak uygulama yok", "No app can open this link", "Ninguna app puede abrir este enlace"), Toast.LENGTH_SHORT).show() }
                }) { Text(tr("Tarayıcıda aç", "Open in browser", "Abrir en el navegador")) }
            }, dismissButton = { TextButton({ controller.externalLink = null }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
    }
    noteFor?.let { sel ->
        NoteDialog(sel.text, "", "#FFD54F", onDismiss = { noteFor = null }, onDelete = null) { note, color ->
            app.scope.launch { dao.insert(Highlight(bookId = book.id, selectedText = sel.text, location = sel.location, color = color, note = note, createdAt = System.currentTimeMillis())) }
            noteFor = null
            controller.clearSelection()
        }
    }
    highlights.firstOrNull { it.id == controller.tappedHighlight }?.let { h ->
        NoteDialog(h.selectedText, h.note, h.color, onDismiss = { controller.tappedHighlight = null },
            onDelete = { controller.tappedHighlight = null; app.scope.launch { dao.delete(h) } }) { note, color ->
            controller.tappedHighlight = null
            app.scope.launch { dao.update(h.copy(note = note, color = color)) }
        }
    }
    }
}

/** Jump by page number or by percent (e.g. "42%" on a Kindle); the field touched last decides. */
@Composable
private fun PageDialog(page: Int, pages: Int, progress: Float, dismiss: () -> Unit, go: (Float) -> Unit) {
    var pageText by remember { mutableStateOf("") }
    var pctText by remember { mutableStateOf("") }
    var byPercent by remember { mutableStateOf(false) }
    val n = pageText.toIntOrNull()?.takeIf { it in 1..pages }
    val pct = pctText.replace(',', '.').toFloatOrNull()?.takeIf { it in 0f..100f }
    val target: Float? = if (byPercent) pct?.let { (it / 100f).coerceIn(0f, 0.9999f) }
        else n?.let { if (it == 1) 0f else ((it - 0.5f) / pages).coerceIn(0f, 0.9999f) }
    AlertDialog(dismiss, title = { Text(tr("Sayfaya veya yüzdeye git", "Go to page or percent", "Ir a página o porcentaje")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(pageText, {
                    pageText = it.filter(Char::isDigit).take(6); byPercent = false
                    pageText.toIntOrNull()?.takeIf { v -> v in 1..pages }?.let { v -> pctText = Math.round((v - 1f) / maxOf(pages - 1, 1) * 100f).toString() }
                }, label = { Text(tr("Sayfa: 1 – $pages (şu an $page)", "Page: 1 – $pages (now $page)", "Página: 1 – $pages (ahora $page)")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(pctText, {
                    pctText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5); byPercent = true
                    pctText.replace(',', '.').toFloatOrNull()?.takeIf { v -> v in 0f..100f }?.let { v -> pageText = minOf(pages, (v / 100f * pages).toInt() + 1).toString() }
                }, label = { Text(tr("Yüzde: 0 – 100 (şu an ${Math.round(progress * 100f)})", "Percent: 0 – 100 (now ${Math.round(progress * 100f)})", "Porcentaje: 0 – 100 (ahora ${Math.round(progress * 100f)})")) }, singleLine = true,
                    supportingText = { Text(tr("Kindle'da %42 yazan yere gitmek için yüzdeyi yaz.", "To go where your Kindle says 42%, type the percent.", "Para ir adonde tu Kindle indica 42 %, escribe el porcentaje.")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = { TextButton({ target?.let(go) }, enabled = target != null) { Text(tr("Git", "Go", "Ir")) } },
        dismissButton = { TextButton(dismiss) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
}
