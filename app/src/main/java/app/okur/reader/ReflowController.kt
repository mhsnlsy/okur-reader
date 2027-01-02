package app.okur.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.webkit.*
import android.widget.FrameLayout
import app.okur.data.FontStore
import app.okur.data.Highlight
import app.okur.engine.*
import app.okur.engine.weave.WovenBook
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.ceil

private const val HOST = "okur.local"

/** WebView that keeps Android's selection handles but replaces its action menu with the app's own. */
private class BookWebView(context: Context) : WebView(context) {
    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu) = callback.onCreateActionMode(mode, menu).also { menu.clear() }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { callback.onPrepareActionMode(mode, menu); menu.clear(); return true }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
        override fun onDestroyActionMode(mode: ActionMode) = callback.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: ActionMode, view: android.view.View, outRect: android.graphics.Rect) {
            (callback as? ActionMode.Callback2)?.onGetContentRect(mode, view, outRect) ?: super.onGetContentRect(mode, view, outRect)
        }
    }, type)
}

private data class Start(val offset: Int = 0, val anchor: String? = null, val last: Boolean = false) {
    fun json() = JSONObject().put("offset", offset).put("anchor", anchor).put("last", last).toString()
}

/** EPUB and MOBI: chapters are laid out by the WebView in screen sized columns (see reader.js). */
@SuppressLint("SetJavaScriptEnabled")
class ReflowController(
    private val context: Context,
    val book: ReflowBook,
    val index: TextIndex,
    private val fonts: FontStore,
    startLocation: String,
    visitedLinks: String,
    /** The text of the book itself, when [index] is that of a mixed one. */
    val bookIndex: TextIndex = index,
    private val onVisited: (String) -> Unit,
) : ReaderController(context) {
    private val woven = book as? WovenBook
    override fun toBook(location: String) = woven?.toBook(location) ?: location
    override fun toPage(location: String) = woven?.toPage(location) ?: location
    private val main = Handler(Looper.getMainLooper())
    private val visited = visitedLinks.lines().filter { it.isNotBlank() }.toMutableSet()
    private var chapter = 0
    private var offset = 0
    private var page = 0
    private var pages = 1
    private var visibleEnd = 0
    private var pending = Start()
    private var waiting: ((Boolean) -> Unit)? = null
    private var ready = false
    private var serial = 0
    private var highlights: List<Highlight> = emptyList()
    private var searchMark: IntArray? = null
    private var searchChapter = -1
    private var spoken: IntArray? = null
    private var counts = IntArray(book.chapters.size) { -1 }
    private var countingChapter = -1
    private var countingKey = ""
    private var closed = false
    private var configured = false

    val web: WebView = BookWebView(context)
    private val counter: WebView = WebView(context)

    init {
        setup(web, ::onEvent)
        setup(counter, ::onCounterEvent)
        counter.alpha = 0f
        counter.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.addView(counter, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        attach(web)
        web.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if ((r - l != or - ol || b - t != ob - ot) && ready) main.postDelayed(::recount, 600)
        }
        val (c, o) = parse(startLocation)
        chapter = c
        pending = Start(o)
        toc = book.toc.mapNotNull { e -> index.resolve(e.href)?.let { TocItem(e.title, e.depth, "${it.first}:${it.second}") } }
        chapterMarks = book.toc.filter { it.depth == 0 }.mapNotNull { e -> index.resolve(e.href)?.let { index.progress(it.first, it.second) } }.distinct()
    }

    private fun parse(location: String): Pair<Int, Int> {
        val p = location.split(':')
        val c = p.getOrNull(0)?.toIntOrNull()?.coerceIn(0, book.chapters.size - 1) ?: 0
        return c to (p.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    private fun setup(view: WebView, events: (JSONObject) -> Unit) {
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = WebView.OVER_SCROLL_NEVER
        view.addJavascriptInterface(object {
            @JavascriptInterface
            fun onEvent(json: String) {
                main.post { if (!closed) runCatching { events(JSONObject(json)) } }
            }
        }, "OkurBridge")
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                respond(request.url.host, request.url.path.orEmpty().removePrefix("/"), request.isForMainFrame)
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                error = tr("Görüntüleme motoru beklenmedik biçimde kapandı. Kitabı yeniden açın.", "The page viewer closed unexpectedly. Open the book again.", "El visor de páginas se cerró de forma inesperada. Vuelve a abrir el libro.")
                return true
            }
        }
    }

    private fun response(mime: String, data: ByteArray?): WebResourceResponse =
        if (data == null) WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        else WebResourceResponse(mime, if (mime.startsWith("text/") || mime == "application/javascript") "utf-8" else null,
            200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(data))

    /** Everything the page asks for is answered from the book or the app; nothing leaves the device. */
    private fun respond(host: String?, path: String, mainFrame: Boolean): WebResourceResponse = runCatching {
        if (host != HOST) return@runCatching response("text/plain", null)
        when {
            path.startsWith("_reader/") -> response(Mime.of(path), context.assets.open("reader/${path.substring(8)}").use { it.readBytes() })
            path.startsWith("_fonts/") -> response(Mime.of(path), context.assets.open("fonts/${path.substring(7)}").use { it.readBytes() })
            path.startsWith("_userfont/") -> response(Mime.of(path), fonts.userFontFile(path.substring(10))?.readBytes())
            path.startsWith("_bg/") -> response(Mime.of(path), fonts.backgroundFile(path.substring(4))?.readBytes())
            path.startsWith("book/") -> {
                val p = path.substring(5)
                val data = synchronized(book) { book.read(p) }
                if (mainFrame && data != null && p in book.chapters) response("text/html", page(p, data)) else response(book.mime(p), data)
            }
            else -> response("text/plain", null)
        }
    }.getOrElse { response("text/plain", null) }

    private fun backgroundUrl() = config.reader.backgroundImage.takeIf { it.isNotEmpty() }?.let { "/_bg/${android.net.Uri.encode(it)}" }
    private fun userCss() = Css.user(config.reader, config.styles, backgroundUrl())

    private fun page(path: String, data: ByteArray): ByteArray {
        val r = config.reader
        return HtmlProcessor.process(data, book.xhtml, path, HtmlProcessor.Options(
            useBookCss = r.useBookCss, overrideBook = r.userOverridesBook, hyphenate = r.hyphenation, language = book.meta.language,
            userCss = userCss(), fontCss = Css.fontFaces(fonts.definitions()), visited = visited.toSet(),
        )).toByteArray()
    }

    private fun url(c: Int): String {
        val path = book.chapters[c].split('/').joinToString("/") { android.net.Uri.encode(it) }
        return "https://$HOST/book/$path?v=${serial++}"
    }

    private fun load(c: Int, start: Start) {
        chapter = c.coerceIn(0, book.chapters.size - 1)
        pending = start
        ready = false
        selection = null
        web.loadUrl(url(chapter))
    }

    private fun js(script: String, result: ((String) -> Unit)? = null) = web.evaluateJavascript(script) { result?.invoke(it) }

    /** Calls [block] after the current DOM state has reached the screen. */
    private fun whenDrawn(block: () -> Unit) {
        var done = false
        val once = { if (!done) { done = true; block() } }
        web.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) { web.post { once() } }
        })
        main.postDelayed({ once() }, 350)
    }

    private fun onEvent(e: JSONObject) {
        when (e.getString("type")) {
            "loaded" -> js("MR.start(${pending.json()})")
            "ready" -> {
                ready = true
                update(e)
                pushMarks()
                if (countingKey.isEmpty()) recount()
                waiting?.let { w -> waiting = null; whenDrawn { w(true) } }
            }
            "page" -> if (ready) update(e)
            "tap" -> tap(e.getDouble("x").toFloat(), e.optDouble("y", 0.5).toFloat())
            "swipe" -> swipe(e.getInt("dir"))
            "link" -> open(e.getString("href"), e.getBoolean("external"), e.optJSONObject("hint"))
            "selection" -> selection = Selection(e.getString("text"), "$chapter:${e.getInt("start")}:${e.getInt("end")}",
                e.getDouble("top").toFloat(), e.getDouble("bottom").toFloat())
            "selectionClear" -> selection = null
            "word" -> if (footnote != null) footnote = null else tappedWord = TappedWord(e.getString("ids").split('|'), e.getString("text"), e.getString("original"))
            "highlight" -> tappedHighlight = e.getLong("id")
        }
    }

    private fun update(e: JSONObject) {
        page = e.getInt("page")
        pages = e.getInt("pages")
        offset = e.getInt("offset")
        visibleEnd = e.optInt("visibleEnd", offset)
        if (counts[chapter] != pages && countingKey.isNotEmpty()) counts[chapter] = pages
        publish()
    }

    private fun publish() {
        if (!ready) return
        val exact = counts.all { it > 0 }
        val perPage = (index.texts[chapter].length.toFloat() / pages).coerceAtLeast(150f)
        fun estimate(i: Int) = if (counts[i] > 0) counts[i] else ceil(index.texts[i].length / perPage).toInt().coerceAtLeast(1)
        val before = (0 until chapter).sumOf { estimate(it) }
        val total = before + pages + (chapter + 1 until counts.size).sumOf { estimate(it) }
        val atEnd = chapter == book.chapters.size - 1 && page == pages - 1
        val progress = if (atEnd) 1f else index.progress(chapter, offset)
        val here = "$chapter:$offset"
        val title = toc.lastOrNull { val (c, o) = parse(it.location); c < chapter || (c == chapter && o < maxOf(visibleEnd, offset + 1)) }?.title.orEmpty()
        val p = Position(here, progress, before + page + 1, total, !exact, title, chapter, book.chapters.size, "$chapter:${maxOf(visibleEnd, offset)}")
        position = p
        onPosition(p)
    }

    // ---------- page counting in a hidden view ----------

    private fun layoutKey(): String {
        val r = config.reader
        return "${web.width}x${web.height}|${r.copy(theme = Theme.DAY, palettes = emptyMap(), effect = Effect.NONE, showTime = true)
            .let { listOf(it.fontFamily, it.fontVariant, it.fontSize, it.lineSpacing, it.paragraphSpacing, it.firstLineIndent, it.align, it.hyphenation,
                it.useBookCss, it.userOverridesBook, it.marginLeft, it.marginRight, it.marginTop, it.marginBottom) }}|${config.styles}"
    }

    private fun recount() {
        if (closed || web.width == 0) return
        val key = layoutKey()
        if (key == countingKey) return
        countingKey = key
        counts = IntArray(book.chapters.size) { -1 }
        if (ready) counts[chapter] = pages
        countNext(0)
    }

    private fun countNext(from: Int) {
        val next = (from until counts.size).firstOrNull { counts[it] < 0 }
        countingChapter = next ?: -1
        if (next == null) { counter.loadUrl("about:blank"); publish(); return }
        counter.loadUrl(url(next))
    }

    private fun onCounterEvent(e: JSONObject) {
        val c = countingChapter
        if (c < 0) return
        when (e.getString("type")) {
            "loaded" -> counter.evaluateJavascript("MR.start({})", null)
            "ready" -> { counts[c] = e.getInt("pages"); if (c % 8 == 7) publish(); countNext(c + 1) }
        }
    }

    // ---------- navigation ----------

    override fun apply(config: ReadingConfig) {
        val old = this.config
        this.config = config
        val r = config.reader
        root.setBackgroundColor(runCatching { Color.parseColor(r.palette.background) }.getOrDefault(Color.WHITE))
        web.setBackgroundColor(runCatching { Color.parseColor(r.palette.background) }.getOrDefault(Color.WHITE))
        val o = old.reader
        when {
            !configured -> { configured = true; load(chapter, pending) }
            old == config -> {}
            // these change the document itself, so it is built again at the same position
            o.useBookCss != r.useBookCss || o.userOverridesBook != r.userOverridesBook || o.hyphenation != r.hyphenation -> load(chapter, Start(offset))
            ready -> js("MR.setStyle(${JSONObject.quote(userCss())}, ${JSONObject.quote(Css.fontFaces(fonts.definitions()))})")
            else -> load(chapter, pending)
        }
        if (old != config && countingKey.isNotEmpty()) { main.removeCallbacks(recountTask); main.postDelayed(recountTask, 900) }
    }
    private val recountTask = Runnable { recount() }

    override fun move(forward: Boolean, done: (Boolean) -> Unit) {
        if (!ready) return done(false)
        js(if (forward) "MR.next()" else "MR.prev()") { moved ->
            when {
                moved == "true" -> whenDrawn { done(true) }
                forward && chapter < book.chapters.size - 1 -> { waiting = done; load(chapter + 1, Start()) }
                !forward && chapter > 0 -> { waiting = done; load(chapter - 1, Start(last = true)) }
                else -> done(false)
            }
        }
    }

    private fun jump(c: Int, start: Start) {
        if (c == chapter && ready) {
            if (start.anchor != null) js("MR.goAnchor(${JSONObject.quote(start.anchor)})") else js("MR.goOffset(${start.offset})")
        } else load(c, start)
    }

    override fun goTo(location: String) {
        val (c, o) = parse(location)
        jump(c, Start(o))
    }

    private fun remember(link: String) {
        if (visited.add(link)) onVisited(visited.joinToString("\n"))
    }

    /** A note opens over the page; the book moves only for real links. */
    private fun open(href: String, external: Boolean, hint: JSONObject?) {
        if (external || hint == null) return follow(href, external)
        val from = chapter
        Thread {
            val h = Footnotes.Hint(hint.optBoolean("ref"), hint.optBoolean("sup"), hint.optString("label"), hint.optBoolean("leading"), hint.optBoolean("inNote"))
            val text = runCatching { synchronized(book) { if (closed) null else Footnotes.find(book, book.chapters[from], href, h) } }.getOrNull()
            main.post {
                if (closed || chapter != from) return@post
                if (text == null) return@post follow(href, false)
                val path = Paths.resolve(book.chapters[from], href)
                remember(path)
                footnote = Footnote(text, if (index.resolve(path) == null) null else ({ footnote = null; follow(href, false) }))
            }
        }.start()
    }

    private fun follow(href: String, external: Boolean) {
        if (external) {
            remember(href)
            externalLink = href
            return
        }
        val path = Paths.resolve(book.chapters[chapter], href)
        val target = index.resolve(path) ?: return
        remember(path)
        markOrigin()
        jump(target.first, Start(target.second, path.substringAfter('#', "").ifEmpty { null }))
    }

    override fun seek(fraction: Float) {
        val (c, o) = index.locate(fraction)
        jump(c, Start(o))
    }

    // ---------- marks, search, speech ----------

    override fun setHighlights(list: List<Highlight>) {
        if (list == highlights) return
        highlights = list
        pushMarks()
    }

    private fun pushMarks() {
        if (!ready) return
        val items = JSONArray()
        for (h in highlights) {
            val p = h.location.split(':').mapNotNull { it.toIntOrNull() }
            if (p.size == 3 && p[0] == chapter) items.put(JSONObject().put("id", h.id).put("start", p[1]).put("end", p[2]).put("color", h.color).put("note", h.note.isNotBlank()))
        }
        val m = JSONObject().put("highlights", items)
        searchMark?.takeIf { searchChapter == chapter }?.let { m.put("search", JSONArray(it)) }
        spoken?.let { m.put("tts", JSONArray(it)) }
        js("MR.setMarks($m)")
    }

    override fun clearSelection() {
        selection = null
        js("MR.clearSelection()")
    }

    override suspend fun search(query: String): List<SearchItem> = index.search(query).map {
        SearchItem("${it.chapter}:${it.start}:${it.end}", it.before, it.match, it.after, percent((index.progress(it.chapter, it.start) * 100).toInt()))
    }

    override fun showSearchResult(item: SearchItem) {
        val (c, s, e) = item.location.split(':').map { it.toInt() }
        searchChapter = c
        searchMark = intArrayOf(s, e)
        if (c == chapter && ready) { pushMarks(); js("MR.goOffset($s)") } else load(c, Start(s))
    }

    override fun clearSearchResult() {
        if (searchMark == null) return
        searchMark = null
        pushMarks()
    }

    override fun sentences(result: (List<Sentence>) -> Unit) {
        if (!ready) return result(emptyList())
        js("JSON.stringify(MR.sentences($offset))") { raw ->
            val list = runCatching {
                val a = JSONArray(org.json.JSONTokener(raw).nextValue() as String)
                (0 until a.length()).map { val o = a.getJSONObject(it); Sentence("$chapter:${o.getInt("s")}:${o.getInt("e")}", o.getString("t")).let(::plain) }
            }.getOrDefault(emptyList())
            result(list)
        }
    }

    /** The voice speaks the language of the book: a sentence with mixed-in words is read as the author wrote it. */
    private fun plain(s: Sentence): Sentence {
        val w = woven ?: return s
        val (c, from, to) = s.location.split(':').map { it.toInt() }
        if (w.result.chapters[c].spots.none { it.offset in from until to }) return s
        val (_, a, b) = w.toBook(s.location).split(':').map { it.toInt() }
        val t = bookIndex.texts[c]
        return s.copy(text = t.substring(a.coerceIn(0, t.length), b.coerceIn(a.coerceIn(0, t.length), t.length)).replace(Regex("\\s+"), " ").trim())
    }

    override fun showSpoken(sentence: Sentence?) {
        if (sentence == null) { spoken = null; pushMarks(); return }
        val (c, s, e) = sentence.location.split(':').map { it.toInt() }
        if (c != chapter) return
        spoken = intArrayOf(s, e)
        pushMarks()
        if (s >= visibleEnd || s < offset) js("MR.goOffset($s)")
    }

    override fun nextSection(done: () -> Unit): Boolean {
        if (chapter >= book.chapters.size - 1) return false
        spoken = null
        waiting = { done() }
        load(chapter + 1, Start())
        return true
    }

    override fun excerpt(result: (String) -> Unit) {
        val text = index.texts[chapter]
        result(text.substring(offset.coerceIn(0, text.length), (offset + 90).coerceAtMost(text.length)).replace(Regex("\\s+"), " ").trim())
    }

    override fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        root.removeAllViews()
        web.destroy()
        counter.destroy()
        synchronized(book) { book.close() }
    }
}
