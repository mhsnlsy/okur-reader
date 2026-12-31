package app.okur.reader

import app.okur.engine.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.okur.data.Highlight
import app.okur.data.PdfFit
import app.okur.data.PdfMode
import app.okur.data.PdfSettings
import app.okur.engine.ReadingConfig
import app.okur.engine.TextIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

class PdfController(context: Context, file: File, startLocation: String) : ReaderController(context), PdfPageView.Host {
    private val main = Handler(Looper.getMainLooper())
    /** PdfRenderer may only be used by one thread at a time. */
    private val worker = Executors.newSingleThreadExecutor()
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(descriptor)
    private val text = PdfText(file)
    val pageCount = renderer.pageCount
    var page = (startLocation.substringBefore(':').toIntOrNull() ?: 0).coerceIn(0, pageCount - 1)
        private set
    val view = PdfPageView(context)
    var pdf = PdfSettings()
        private set
    private var highlights: List<Highlight> = emptyList()
    private var found: Triple<Int, Int, Int>? = null
    private var spoken: Triple<Int, Int, Int>? = null
    private var picked: Triple<Int, Int, Int>? = null
    private var closed = false
    /** Width and height of every page in points; read once, on the worker. */
    private val sizes = arrayOfNulls<Pair<Int, Int>>(pageCount)
    private fun size(p: Int) = sizes[p] ?: renderer.openPage(p).use { it.width to it.height }.also { sizes[p] = it }
    /** All pages below each other; laid out when first needed. */
    private var column: Triple<List<PdfSlot>, Float, Float>? = null
    /** The page being read aloud: with two or more pages in view it need not be the first one. */
    private var reading = page
    /** Zoom relative to the fitted page, for the zoom controls. */
    var zoom by mutableStateOf(1f)
        private set

    init {
        view.host = this
        view.onZoom = { zoom = it }
        attach(view)
        worker.execute {
            val outline = text.outline()
            main.post {
                if (closed) return@post
                toc = outline.map { TocItem(it.first, it.second, "${it.third}:0") }
                chapterMarks = outline.filter { it.second == 0 }.map { fraction(it.third) }.distinct()
                publish()
            }
        }
        show(page)
    }

    private fun fraction(p: Int) = if (pageCount <= 1) 1f else p.toFloat() / (pageCount - 1)

    private fun publish() {
        val chapter = toc.lastOrNull { it.location.substringBefore(':').toInt() <= page }
        val end = minOf(if (pdf.mode == PdfMode.TWO) page + 2 else page + 1, pageCount)
        val p = Position("$page:0", end.toFloat() / pageCount, page + 1, pageCount, false, chapter?.title.orEmpty(),
            chapter?.let { toc.indexOf(it) } ?: 0, toc.size.coerceAtLeast(1), "$end:0")
        position = p
        onPosition(p)
    }

    private fun show(target: Int, atBottom: Boolean = false, read: Int = target, done: (() -> Unit)? = null) {
        val mode = pdf.mode
        page = target.coerceIn(0, pageCount - 1).let { if (mode == PdfMode.TWO) it - it % 2 else it }
        reading = read.coerceIn(0, pageCount - 1)
        picked = null
        selection = null
        val first = page
        worker.execute {
            if (closed) return@execute
            val (slots, w, h) = layout(mode, first)
            main.post {
                if (closed || mode != pdf.mode || first != page) { done?.invoke(); return@post }
                if (mode != PdfMode.CONT) afterRender = done
                view.setPages(slots, w, h, mode == PdfMode.CONT, first, atBottom, keepZoom = mode == PdfMode.CONT || pdf.keepZoom)
                if (mode == PdfMode.CONT || view.width == 0) { afterRender = null; done?.invoke() }
                refreshOverlays()
            }
        }
        publish()
    }

    /** Where the pages lie on the sheet, with the sheet's size. */
    private fun layout(mode: PdfMode, first: Int): Triple<List<PdfSlot>, Float, Float> {
        fun size(p: Int) = this.size(p).let { it.first.toFloat() to it.second.toFloat() }
        if (mode == PdfMode.CONT) return column ?: run {
            var y = 0f
            val list = List(pageCount) { p -> val (w, h) = size(p); val k = 1000f / w; PdfSlot(p, RectF(0f, y, 1000f, y + h * k), k).also { y += h * k + 16f } }
            Triple(list, 1000f, y - 16f).also { column = it }
        }
        val (w, h) = size(first)
        if (mode == PdfMode.SINGLE || first + 1 >= pageCount) {
            // a last page without a neighbour stays on its own half
            return Triple(listOf(PdfSlot(first, RectF(0f, 0f, w, h), 1f)), if (mode == PdfMode.TWO && pageCount > 1) w * 2 + w * .02f else w, h)
        }
        val (w2, h2) = size(first + 1); val k = h / h2; val gap = w * .02f   // both pages are equally high
        return Triple(listOf(PdfSlot(first, RectF(0f, 0f, w, h), 1f), PdfSlot(first + 1, RectF(w + gap, 0f, w + gap + w2 * k, h), k)), w + gap + w2 * k, h)
    }

    private var afterRender: (() -> Unit)? = null

    override fun render(bitmap: Bitmap, pages: List<Pair<Int, Matrix>>, wanted: () -> Boolean, done: (Boolean) -> Unit) {
        worker.execute {
            if (closed) return@execute
            val go = wanted()
            if (go) runCatching {
                val all = android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
                for ((index, transform) in pages) renderer.openPage(index).use { p ->
                    // paper behind the page: PDF pages are transparent where nothing is drawn
                    val area = RectF(0f, 0f, p.width.toFloat(), p.height.toFloat()).also { transform.mapRect(it) }
                    android.graphics.Canvas(bitmap).apply { drawRect(area, android.graphics.Paint().apply { color = Color.WHITE }) }
                    val clip = android.graphics.Rect().also { area.roundOut(it) }
                    if (clip.intersect(all)) p.render(bitmap, clip, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
            main.post {
                done(go)
                if (go) afterRender?.let { a -> afterRender = null; view.postOnAnimation { a() } }
            }
        }
    }

    override fun scrolledTo(page: Int) {
        this.page = page
        if (spoken == null) reading = page
        pageScrolled()
        publish()
    }
    override fun shownChanged() = refreshOverlays()

    override fun tap(x: Float, y: Float) = super<ReaderController>.tap(if (pdf.mode == PdfMode.CONT) 0.5f else x, y)
    /** Scrolling has no page to turn: a key or a button moves one window on. */
    override fun turn(forward: Boolean) { if (pdf.mode == PdfMode.CONT) view.scrollScreen(forward) else super.turn(forward) }

    override fun move(forward: Boolean, done: (Boolean) -> Unit) {
        val step = if (pdf.mode == PdfMode.TWO) 2 else 1
        val next = if (forward) page + step else page - step
        if (next !in 0 until pageCount) return done(false)
        show(next, atBottom = !forward) { done(true) }
    }

    override fun apply(config: ReadingConfig) {
        this.config = config
        restyle()
    }

    fun setPdf(settings: PdfSettings) {
        val other = settings.mode != pdf.mode
        pdf = settings
        restyle()
        if (other) show(page)
    }

    private fun restyle() {
        val palette = config.reader.palette
        val fitChanged = view.fitWidth != (pdf.fit == PdfFit.WIDTH)
        view.fitWidth = pdf.fit == PdfFit.WIDTH
        view.colors = if (pdf.applyTheme) PdfColors.matrix(palette.background, palette.text) else null
        // the surround follows the theme, slightly apart from the page
        val bg = Color.parseColor(palette.background)
        view.background0 = Color.rgb((Color.red(bg) * .9f).toInt(), (Color.green(bg) * .9f).toInt(), (Color.blue(bg) * .9f).toInt())
        view.dim = pdf.dim
        root.setBackgroundColor(view.background0)
        if (fitChanged && pdf.mode != PdfMode.CONT) show(page)
        view.invalidate()
    }

    fun zoomBy(factor: Float) { view.zoomBy(factor); view.render() }
    fun zoomTo(level: Float) { view.zoomTo(level); view.render() }

    override fun goTo(location: String) = show(location.substringBefore(':').toIntOrNull() ?: 0)

    override fun seek(fraction: Float) {
        val target = Math.round(fraction * (pageCount - 1))
        if (target != page) show(target)
    }

    // ---------- marks ----------

    override fun setHighlights(list: List<Highlight>) {
        highlights = list
        refreshOverlays()
    }

    private fun parse(location: String): Triple<Int, Int, Int>? {
        val p = location.substringBefore('@').split(':').mapNotNull { it.toIntOrNull() }
        return if (p.size == 3) Triple(p[0], p[1], p[2]) else null
    }

    /** Rectangles stored with the location ("…@x0,y0,x1,y1;…", relative to the page), in page points. */
    private fun storedRects(location: String, size: Pair<Int, Int>): List<RectF> {
        if (!location.contains('@')) return emptyList()
        val w = size.first; val h = size.second
        return location.substringAfter('@').split(';').mapNotNull { r ->
            val v = r.split(',').mapNotNull { it.toFloatOrNull() }
            if (v.size == 4) RectF(v[0] * w, v[1] * h, v[2] * w, v[3] * h) else null
        }
    }

    private fun alpha(color: String, a: Int) = Color.parseColor(color).let { Color.argb(a, Color.red(it), Color.green(it), Color.blue(it)) }

    private var marking = 0
    /** Marks of the pages in view. */
    private fun refreshOverlays() {
        val here = view.shown.ifEmpty { listOf(page) }.toSet()
        val palette = config.reader.palette
        val marks = ArrayList<Pair<Triple<Int, Int, Int>, Int>>()
        val direct = ArrayList<Triple<Int, String, Int>>()
        highlights.forEach { h ->
            val m = parse(h.location) ?: return@forEach
            if (m.first !in here) return@forEach
            if (m.second < 0) direct += Triple(m.first, h.location, alpha(h.color, 90)) else marks += m to alpha(h.color, 90)
        }
        found?.let { marks += it to alpha(palette.search, 130) }
        spoken?.let { marks += it to Color.argb(80, 103, 80, 164) }
        picked?.let { marks += it to alpha(palette.selection, 120) }
        marks.removeAll { it.first.first !in here }
        val mine = ++marking
        if (marks.isEmpty() && direct.isEmpty()) { view.overlays = emptyList(); return }
        worker.execute {
            if (closed || mine != marking) return@execute
            val list = direct.flatMap { (p, location, color) -> storedRects(location, size(p)).map { PdfMark(p, it, color) } } +
                marks.flatMap { (m, color) -> text.page(m.first).rects(m.second, m.third).map { PdfMark(m.first, it, color) } }
            main.post { if (mine == marking) view.overlays = list }
        }
    }

    override fun select(page: Int, anchorX: Float, anchorY: Float, x: Float, y: Float, finished: Boolean) {
        val index = page
        worker.execute {
            if (closed) return@execute
            val t = text.page(index)
            val a = t.nearest(anchorX, anchorY)
            val b = t.nearest(x, y)
            if (a < 0 || b < 0) return@execute
            var from = minOf(a, b)
            var to = maxOf(a, b) + 1
            while (from > 0 && !t.text[from - 1].isWhitespace()) from--
            while (to < t.text.length && !t.text[to].isWhitespace()) to++
            val chosen = t.text.substring(from, to)
            val box = t.rects(from, to)
            val (pw, ph) = size(index)
            main.post {
                if (index !in view.shown) return@post
                picked = Triple(index, from, to)
                refreshOverlays()
                if (finished && chosen.isNotBlank()) {
                    val seen = box.mapNotNull { view.inView(index, it) }; val h = view.height.coerceAtLeast(1).toFloat()
                    val top = (seen.minOfOrNull { it.top } ?: 0f) / h
                    val bottom = (seen.maxOfOrNull { it.bottom } ?: 0f) / h
                    val stored = box.joinToString(";") { r -> listOf(r.left / pw, r.top / ph, r.right / pw, r.bottom / ph).joinToString(",") { v -> "%.4f".format(java.util.Locale.US, v.coerceIn(0f, 1f)) } }
                    selection = Selection(chosen, "$index:$from:$to@$stored", top.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f))
                }
            }
        }
    }

    override fun clearSelection() {
        selection = null
        picked = null
        refreshOverlays()
    }

    // ---------- search, speech ----------

    override suspend fun search(query: String): List<SearchItem> = withContext(Dispatchers.Default) {
        val q = TextIndex.fold(query.trim())
        val out = ArrayList<SearchItem>()
        if (q.isEmpty()) return@withContext out
        for (p in 0 until pageCount) {
            coroutineContext.ensureActive()
            if (closed || out.size >= 500) break
            val t = text.page(p).text
            val f = TextIndex.fold(t)
            var i = f.indexOf(q)
            while (i >= 0 && out.size < 500) {
                val e = i + q.length
                out += SearchItem("$p:$i:$e", t.substring(maxOf(0, i - 40), i).replace('\n', ' '), t.substring(i, e),
                    t.substring(e, minOf(t.length, e + 60)).replace('\n', ' '), "s. ${p + 1}")
                i = f.indexOf(q, e)
            }
        }
        out
    }

    override fun showSearchResult(item: SearchItem) {
        val m = parse(item.location) ?: return
        found = m
        if (m.first !in view.shown || pdf.mode == PdfMode.CONT && m.first != page) show(m.first) else refreshOverlays()
    }

    override fun clearSearchResult() {
        if (found == null) return
        found = null
        refreshOverlays()
    }

    override fun sentences(result: (List<Sentence>) -> Unit) {
        val index = reading
        worker.execute {
            if (closed) return@execute
            val t = text.page(index).text
            val list = Regex("[^.!?…]+[.!?…]*").findAll(t).mapNotNull { m ->
                val s = m.value.replace(Regex("\\s+"), " ").trim()
                if (s.isEmpty()) null else Sentence("$index:${m.range.first}:${m.range.last + 1}", s)
            }.toList()
            main.post { result(list) }
        }
    }

    override fun showSpoken(sentence: Sentence?) {
        spoken = sentence?.let { parse(it.location) }
        refreshOverlays()
    }

    override fun nextSection(done: () -> Unit): Boolean {
        val next = reading + 1
        if (next >= pageCount) return false
        // the other page of a pair is in view already
        if (pdf.mode == PdfMode.TWO && next in view.shown) { reading = next; main.post(done) } else show(next, read = next) { done() }
        return true
    }

    override fun excerpt(result: (String) -> Unit) {
        val index = page
        worker.execute {
            if (closed) return@execute
            val t = text.page(index).text.replace(Regex("\\s+"), " ").trim().take(90)
            main.post { result(t.ifEmpty { tr("Sayfa ${index + 1}", "Page ${index + 1}", "Página ${index + 1}") }) }
        }
    }

    override fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        worker.execute {
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
            text.close()
        }
        worker.shutdown()
    }
}
