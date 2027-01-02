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
import androidx.compose.material.icons.outlined.Translate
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
import app.okur.engine.places.Reach
import app.okur.engine.speech.SpeechState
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

private class Opened(val book: Book, val controller: ReaderController, val woven: WovenBook? = null)

private suspend fun open(app: OkurApp, context: Context, id: Long): Opened {
    val dao = app.db.dao()
    val book = dao.book(id) ?: error(tr("Kitap kitaplıkta bulunamadı", "The book isn't in the library", "El libro no está en la biblioteca"))
    check(app.library.file(book).exists()) { tr("Kitap dosyası bulunamadı. Kitabı kaldırıp yeniden ekleyin.", "The book file is missing. Remove the book and add it again.", "Falta el archivo del libro. Quita el libro y vuelve a añadirlo.") }
    // views may only be created on the main thread, whatever dispatcher the caller resumes on
    if (book.fileType == FileType.PDF) return withContext(Dispatchers.Main) { Opened(book, PdfController(context, app.library.file(book), book.location)) }
    val plan = WeavePlan.parse(book.weave)
    return withContext(Dispatchers.IO) {
        val content = app.library.openReflow(book)
        val plain = TextIndex.build(content)
        // should the mixing ever fail, the book still opens as it is
        val woven = plan?.let { try { WovenBook(content, it) } catch (e: Exception) { android.util.Log.e("Okur", "weave", e); null } }
        val index = if (woven == null) plain else TextIndex.build(woven)
        withContext(Dispatchers.Main) {
            Opened(book, ReflowController(context, woven ?: content, index, app.fonts, woven?.toPage(book.location) ?: book.location, book.visited, plain) { v -> app.scope.launch { dao.setVisited(id, v) } }, woven)
        }
    }
}

@Composable
fun ReaderScreen(app: OkurApp, id: Long, onBack: () -> Unit, onDetails: () -> Unit) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf<Opened?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val session = remember { ConfigSession(app, id) }

    // another mixture builds the text again at the same place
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
        else -> key(o) { Reader(app, o.book, o.controller, o.woven, session, config, onBack) { plan ->
            opened = null
            app.scope.launch { app.db.dao().setWeave(id, plan?.toJson().orEmpty()); version++ }
            // the old page leaves the screen before it is closed
            o.controller.root.post { o.controller.close() }
        } }
    }
}

private enum class Panel { NONE, TOC, QUICK, ADVANCED, SEARCH, INFO, MAP, MIX, WORDS }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Reader(app: OkurApp, book: Book, controller: ReaderController, woven: WovenBook?, session: ConfigSession, config: ReadingConfig, onBack: () -> Unit, onMix: (WeavePlan?) -> Unit) {
    val context = LocalContext.current
    val activity = context as Activity
    val dao = app.db.dao()
    // opening a book makes it the most recent one, even before a page is turned
    LaunchedEffect(book.id) { dao.touch(book.id, System.currentTimeMillis()) }
    val r = config.reader
    var chrome by rememberSaveable { mutableStateOf(false) }
    /** PDF highlight mode: a finished selection becomes a highlight in this colour at once (null: off). */
    var autoColor by rememberSaveable { mutableStateOf<String?>(null) }
    var colorMenu by remember { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    val highlights by remember { dao.highlights(book.id) }.collectAsState(initial = emptyList())
    val bookmarks by remember { dao.bookmarks(book.id) }.collectAsState(initial = emptyList())
    val pdfSettings by remember { app.prefs.pdf }.collectAsState(initial = PdfSettings())
    val appSettings by remember { app.prefs.app }.collectAsState(initial = AppSettings())
    val speech = remember { Speech(context, controller, book.language, book.id, book.title) }
    var speechSettings by remember { mutableStateOf(false) }
    val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val appDark = MaterialTheme.colorScheme.surface.luminance() < .5f
    var hits by remember { mutableStateOf<List<SearchItem>>(emptyList()) }
    var hit by remember { mutableIntStateOf(-1) }
    var query by rememberSaveable { mutableStateOf("") }
    var noteFor by remember { mutableStateOf<Selection?>(null) }
    var dictFor by remember { mutableStateOf<DictView?>(null) }
    var pageRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var jumping by remember { mutableStateOf(false) }
    // null until the slider is used in this visit
    var brightness by remember { mutableStateOf<Float?>(null) }
    val phoneBrightness = remember {
        (android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0f, 1f)
    }
    val position = controller.position

    /** The place this device last saved, the times it did so, and a newer place that a sync brought meanwhile. */
    val saved = remember(controller) { arrayOf(book.location) }
    val stamps = remember(controller) { java.util.Collections.synchronizedSet(HashSet<Long>()) }
    var elsewhere by remember(controller) { mutableStateOf<Book?>(null) }
    LaunchedEffect(controller) {
        dao.bookFlow(book.id).collect { b ->
            if (b != null && b.movedAt > maxOf(book.movedAt, book.lastOpenedAt) && b.movedAt !in stamps && b.location != saved[0] && controller.position?.shows(controller.toPage(b.location)) != true) elsewhere = b
        }
    }

    remember(controller) {
        controller.onCenterTap = { chrome = !chrome }
        controller.onPosition = { p ->
            // opening a book or laying the page out anew is no reading, and must not win over what was read on another device (as in library.js)
            // what is stored is always the place in the book itself, whether or not words are mixed in
            val here = controller.toBook(p.location)
            val moved = saved[0].isNotEmpty() && here != saved[0] && !p.shows(controller.toPage(saved[0])); val same = if (moved) here else saved[0].ifEmpty { here }
            saved[0] = same
            val at = System.currentTimeMillis(); if (moved) stamps += at
            app.scope.launch {
                val old = dao.book(book.id) ?: return@launch
                val status = if (p.progress >= 0.999f || old.readingStatus == ReadingStatus.FINISHED) ReadingStatus.FINISHED else ReadingStatus.READING
                if (moved) dao.savePosition(book.id, here, p.progress, p.page, p.pages, at, status)
                else { dao.saveSamePlace(book.id, same, p.progress, p.page, p.pages); if (status != old.readingStatus) dao.setStatus(book.id, status) }
                if (controller is ReflowController && p.end.isNotEmpty()) {
                    val reach = Reach.next(controller.bookIndex.starts, old.reach, here, controller.toBook(p.end), controller.turnsSinceJump)
                    if (reach != old.reach) { dao.setReach(book.id, reach); if (woven != null) Mixing.met(app, woven, woven.toPage(old.reach), woven.toPage(reach)) }
                }
            }
        }
    }
    LaunchedEffect(config) { controller.apply(config); speech.rate = appSettings.speechRate }
    LaunchedEffect(pdfSettings) { (controller as? PdfController)?.setPdf(pdfSettings) }
    LaunchedEffect(controller.selection, autoColor) {
        val sel = controller.selection; val c = autoColor
        if (c != null && sel != null && controller is PdfController) {
            dao.insert(Highlight(bookId = book.id, selectedText = sel.text, location = controller.toBook(sel.location), color = c, createdAt = System.currentTimeMillis()))
            controller.clearSelection()
        }
    }
    // a search for places that was cut short goes on as soon as the book is open again
    LaunchedEffect(controller) { if (book.fileType == FileType.EPUB && controller is ReflowController) app.places.resume(book, controller.bookIndex) }
    LaunchedEffect(highlights) { controller.setHighlights(highlights.map { it.copy(location = controller.toPage(it.location)) }) }
    LaunchedEffect(appSettings.speechRate) { speech.rate = appSettings.speechRate }

    // reading time: one history row per stretch of time on screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var since = 0L
        fun begin() { if (since == 0L) since = SystemClock.elapsedRealtime() }
        fun end() {
            if (since == 0L) return
            val spent = SystemClock.elapsedRealtime() - since
            since = 0
            val at = controller.position?.location?.let(controller::toBook) ?: return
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
    DisposableEffect(r.volumeKeys, speech.active) {
        KeyRouter.volume = if (r.volumeKeys && !speech.active) { down -> controller.turn(down); true } else null
        onDispose { KeyRouter.volume = null }
    }
    DisposableEffect(Unit) {
        onDispose {
            speech.shutdown()
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.isAppearanceLightStatusBars = !appDark
            bars.isAppearanceLightNavigationBars = !appDark
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    LaunchedEffect(speech.state) { if (speech.state == SpeechState.Error && speech.needsSetup) speechSettings = true }
    if (speechSettings) SpeechSettingsDialog(speech, appSettings.speechRate, { rate -> app.scope.launch { app.prefs.setApp(appSettings.copy(speechRate = rate)) } }) { speechSettings = false; speech.message = null }
    else speech.message?.let { LaunchedEffect(it) { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); speech.message = null } }

    BackHandler {
        when {
            controller.footnote != null -> controller.footnote = null
            controller.selection != null -> controller.clearSelection()
            controller.tappedWord != null -> controller.tappedWord = null
            speech.active -> speech.stopAll()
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
                val here = position?.location?.let(controller::toBook).let { at -> bookmarks.firstOrNull { it.location == at } }
                ReaderTopPanel(
                    title = book.title, author = book.author, bookmarked = here != null,
                    brightness = brightness ?: if (appSettings.brightness < 0) phoneBrightness else appSettings.brightness,
                    systemBrightness = brightness == null && appSettings.brightness < 0,
                    onBack = onBack, onSpeak = {
                        chrome = false
                        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        speech.start()
                    }, onMap = if (book.fileType == FileType.EPUB && controller is ReflowController) ({ panel = Panel.MAP; chrome = false }) else null,
                    onContents = { panel = Panel.TOC },
                    onSettings = { panel = Panel.QUICK }, onInfo = { panel = Panel.INFO }, onSearch = { panel = Panel.SEARCH },
                    onBookmark = {
                        if (here != null) app.scope.launch { dao.delete(here) }
                        else position?.let { p ->
                            controller.excerpt { text ->
                                app.scope.launch { dao.insert(Bookmark(bookId = book.id, location = controller.toBook(p.location), title = text, createdAt = System.currentTimeMillis())) }
                            }
                        }
                    },
                    onBrightness = { brightness = it },
                    onBrightnessDone = { brightness?.let { v -> app.scope.launch { app.prefs.setApp(appSettings.copy(brightness = v)) } } },
                    onSystemBrightness = { brightness = null; app.scope.launch { app.prefs.setApp(appSettings.copy(brightness = -1f)) } },
                )
            }

            controller.selection?.let { sel ->
                val uiScope = rememberCoroutineScope()
                // the offline dictionary answers at once, with no connection; the web endpoint only fills in what the dictionary lacks
                val quick by produceState<String?>(null, sel.text) {
                    // in a book with Spanish mixed in, a marked word may be Spanish
                    value = (if (woven?.plan?.target == "es") OfflineDictionary.lookup(context, sel.text, Dict.ES_EN)?.short else null) ?: OfflineDictionary.lookup(context, sel.text)?.short ?: TextActions.quickTranslate(sel.text, TextActions.targetLanguage(book.language))
                }
                if (pageRect.height > 0f) SelectionPopup(sel, pageRect, translation = quick,
                    onHighlight = { color ->
                        app.scope.launch { dao.insert(Highlight(bookId = book.id, selectedText = sel.text, location = controller.toBook(sel.location), color = color, createdAt = System.currentTimeMillis())) }
                        controller.clearSelection()
                    },
                    onCopy = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(book.title, sel.text))
                        Toast.makeText(context, tr("Kopyalandı", "Copied", "Copiado"), Toast.LENGTH_SHORT).show()
                        controller.clearSelection()
                    },
                    onNote = { noteFor = sel },
                    onTranslate = {
                        uiScope.launch {
                            val entry = OfflineDictionary.lookup(context, sel.text)
                            val saved = Vocabulary.qualifies(sel.text)
                            if (saved) Vocabulary.save(app, sel.text, entry?.short.orEmpty(), book)
                            val online = Connectivity.online(context)
                            when {
                                online && TextActions.translateInApp(context, sel.text) -> if (saved) Toast.makeText(context, tr("Sözcük defterine eklendi", "Added to your vocabulary notebook", "Añadida a tu cuaderno de vocabulario"), Toast.LENGTH_SHORT).show()
                                entry != null || !online -> dictFor = DictView(sel.text, entry, online, saved)
                                else -> TextActions.translate(context, sel.text, book.language)
                            }
                        }
                    },
                    onSearch = { TextActions.webSearch(context, sel.text) },
                    onShare = { TextActions.share(context, sel.text, book.title, book.author) },
                    onClose = { controller.clearSelection() })
            }
            dictFor?.let { v -> DictionaryDialog(v, book.language, onDismiss = { dictFor = null }) }
            Column(Modifier.align(Alignment.BottomCenter).then(if (chrome && controller.selection == null) Modifier else Modifier.windowInsetsPadding(bottomInsets()))) {
                elsewhere?.takeIf { controller.selection == null }?.let { e ->
                    Surface(Modifier.align(Alignment.CenterHorizontally).padding(12.dp).testTag("elsewhere"), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val p = (e.progress * 100).toInt()
                            TextButton({ elsewhere = null; controller.jumpTo(controller.toPage(e.location)) }) { Text(tr("Diğer cihazda kaldığın yer: %$p · git", "Your place on another device: $p% · go", "Tu posición en otro dispositivo: $p % · ir")) }
                            IconButton({ elsewhere = null }) { Icon(Icons.Default.Close, tr("Burada kal", "Stay here", "Quedarme aquí"), Modifier.size(18.dp)) }
                        }
                    }
                }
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
                if (speech.active) SpeechBar(speech, appSettings.speechRate, { speechSettings = true }) { rate -> app.scope.launch { app.prefs.setApp(appSettings.copy(speechRate = rate)) } }
                if (hit >= 0 && hit < hits.size) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Sonuç ${hit + 1}/${hits.size}", "Result ${hit + 1}/${hits.size}", "Resultado ${hit + 1}/${hits.size}"), Modifier.weight(1f).padding(start = 8.dp))
                        IconButton({ if (hit > 0) { hit--; controller.jumpToResult(hits[hit]) } }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("Önceki sonuç", "Previous result", "Resultado anterior")) }
                        IconButton({ if (hit < hits.size - 1) { hit++; controller.jumpToResult(hits[hit]) } }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Sonraki sonuç", "Next result", "Resultado siguiente")) }
                        IconButton({ hit = -1; controller.clearSearchResult() }) { Icon(Icons.Default.Close, tr("Aramayı kapat", "Close search", "Cerrar la búsqueda")) }
                    }
                }
                if (controller is PdfController && controller.selection == null && (chrome || controller.zoom > 1.01f)) {
                    Row(Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box {
                                    IconButton({ if (autoColor == null) autoColor = highlightColors[0] else colorMenu = true }, Modifier.testTag("pdfHighlightMode")) {
                                        Icon(Icons.Default.Edit, tr("Vurgu modu", "Highlight mode", "Modo de resaltado"), tint = autoColor?.let { androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(it)) } ?: LocalContentColor.current)
                                    }
                                    DropdownMenu(colorMenu, { colorMenu = false }) {
                                        highlightColors.forEachIndexed { i, c ->
                                            DropdownMenuItem({ Text(listOf(tr("Sarı", "Yellow", "Amarillo"), tr("Yeşil", "Green", "Verde"), tr("Mavi", "Blue", "Azul"), tr("Pembe", "Pink", "Rosa"))[i]) }, { autoColor = c; colorMenu = false },
                                                leadingIcon = { Box(Modifier.size(16.dp).background(androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(c)), androidx.compose.foundation.shape.CircleShape)) })
                                        }
                                        DropdownMenuItem({ Text(tr("Vurgu modunu kapat", "Turn off highlight mode", "Desactivar el modo de resaltado")) }, { autoColor = null; colorMenu = false })
                                    }
                                }
                                IconButton({ controller.zoomBy(1 / 1.3f) }, Modifier.testTag("pdfZoomOut")) { Icon(Icons.Default.Remove, tr("Uzaklaştır", "Zoom out", "Alejar")) }
                                TextButton({ controller.zoomTo(1f) }, Modifier.testTag("pdfZoomFit")) { Text(if (controller.zoom > 1.01f) tr("%${(controller.zoom * 100).toInt()} · sığdır", "${(controller.zoom * 100).toInt()}% · fit", "${(controller.zoom * 100).toInt()} % · ajustar") else tr("%100", "100%", "100 %")) }
                                IconButton({ controller.zoomBy(1.3f) }, Modifier.testTag("pdfZoomIn")) { Icon(Icons.Default.Add, tr("Yakınlaştır", "Zoom in", "Acercar")) }
                                IconButton({ panel = Panel.SEARCH }) { Icon(Icons.Default.Search, tr("Ara", "Search", "Buscar")) }
                            }
                        }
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
                        if (controller is ReflowController) DropdownMenuItem({ Text(if (woven == null) tr("Kitaba başka dil karıştır", "Mix another language in", "Mezclar otro idioma") else tr("Dil karışımı", "Language mix", "Mezcla de idiomas")) }, { close(); panel = Panel.MIX; chrome = false }, Modifier.testTag("mix"), leadingIcon = { Icon(Icons.Outlined.Translate, null) })
                        DropdownMenuItem({ Text(tr("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")) }, { close(); panel = Panel.ADVANCED })
                        DropdownMenuItem({ Text(tr("Sayfaya veya yüzdeye git", "Go to page or percent", "Ir a página o porcentaje")) }, { close(); jumping = true })
                        DropdownMenuItem({ Text(tr("Yer imleri ve notlar", "Bookmarks and notes", "Marcadores y notas")) }, { close(); panel = Panel.TOC })
                    }
                }
            }

            WordCard(app, controller.tappedWord, woven, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bottomInsets()), onHide = { ids -> controller.tappedWord = null; woven?.let { w -> onMix(w.plan.copy(hidden = w.plan.hidden + ids)) } }) { controller.tappedWord = null }
            NoteCard(controller.footnote, config, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bottomInsets())) { controller.footnote = null }

            when (panel) {
                Panel.TOC -> ContentsSheet(app, controller, bookmarks, highlights, onEditHighlight = { controller.tappedHighlight = it }) { panel = Panel.NONE }
                Panel.QUICK -> QuickPanel(app, controller is PdfController, config, session, pdfSettings, onAdvanced = { panel = Panel.ADVANCED }) { panel = Panel.NONE; chrome = false }
                Panel.ADVANCED -> AdvancedSettings(app, config, session::update, session.perBook, session::changePerBook) { panel = Panel.NONE }
                Panel.SEARCH -> SearchPanel(controller, query, { query = it }, hits, { hits = it }, onPick = { i ->
                    hit = i; panel = Panel.NONE; chrome = false; controller.jumpToResult(hits[i])
                }) { panel = Panel.NONE }
                Panel.MAP -> (controller as? ReflowController)?.let { c ->
                    BookMapScreen(app, book, c, dark = paperDark, onClose = { panel = Panel.NONE }) { at -> panel = Panel.NONE; chrome = false; c.jumpTo(c.toPage(at)) }
                }
                Panel.INFO -> {
                    BackHandler { panel = Panel.NONE }
                    BookDetailScreen(app, book.id, onBack = {
                        app.scope.launch { if (dao.book(book.id) == null) onBack() else panel = Panel.NONE }
                    }, onRead = { panel = Panel.NONE })
                }
                Panel.MIX -> (controller as? ReflowController)?.let { c ->
                    if (woven == null) { BackHandler { panel = Panel.NONE }; SetupScreen(app, book, c, onBack = { panel = Panel.NONE }, onDone = onMix) }
                    else MixPanel(woven, position, onChange = onMix, onWords = { panel = Panel.WORDS }) { panel = Panel.NONE }
                }
                Panel.WORDS -> { BackHandler { panel = Panel.NONE }; WordsScreen(app) { panel = Panel.NONE } }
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
            app.scope.launch { dao.insert(Highlight(bookId = book.id, selectedText = sel.text, location = controller.toBook(sel.location), color = color, note = note, createdAt = System.currentTimeMillis())) }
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
