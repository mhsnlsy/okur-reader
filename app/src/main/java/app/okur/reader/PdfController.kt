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
        val p = Position("$page:0", (page + 1f) / pageCount, page + 1, pageCount, false, chapter?.title.orEmpty(),
            chapter?.let { toc.indexOf(it) } ?: 0, toc.size.coerceAtLeast(1))
        position = p
        onPosition(p)
    }

    private fun show(target: Int, atBottom: Boolean = false, done: (() -> Unit)? = null) {
        page = target.coerceIn(0, pageCount - 1)
        picked = null
        selection = null
        worker.execute {
            if (closed) return@execute
            val size = renderer.openPage(page).use { it.width to it.height }
            main.post {
                if (closed) return@post
                afterRender = done
                view.setPage(size.first.toFloat(), size.second.toFloat(), atBottom, keepZoom = true)
                if (view.width == 0) { afterRender = null; done?.invoke() }
                refreshOverlays()
            }
        }
        publish()
    }

    private var afterRender: (() -> Unit)? = null

    override fun render(bitmap: Bitmap, transform: Matrix, done: () -> Unit) {
        val index = page
        worker.execute {
            if (closed) return@execute
            runCatching {
                renderer.openPage(index).use { p ->
                    // paper behind the page: PDF pages are transparent where nothing is drawn
                    val area = RectF(0f, 0f, p.width.toFloat(), p.height.toFloat()).also { transform.mapRect(it) }
                    android.graphics.Canvas(bitmap).apply { drawRect(area, android.graphics.Paint().apply { color = Color.WHITE }) }
                    p.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
            main.post {
                done()
                afterRender?.let { a -> afterRender = null; view.postOnAnimation { a() } }
            }
        }
    }


    override fun move(forward: Boolean, done: (Boolean) -> Unit) {
        val next = if (forward) page + 1 else page - 1
        if (next !in 0 until pageCount) return done(false)
        show(next, atBottom = !forward) { done(true) }
    }

    override fun apply(config: ReadingConfig) {
        this.config = config
        restyle()
    }

    fun setPdf(settings: PdfSettings) {
        pdf = settings
        restyle()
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
        if (fitChanged && view.pageWidth > 0) view.setPage(view.pageWidth, view.pageHeight)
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
    private fun storedRects(location: String): List<RectF> {
        if (!location.contains('@')) return emptyList()
        val w = view.pageWidth; val h = view.pageHeight
        return location.substringAfter('@').split(';').mapNotNull { r ->
            val v = r.split(',').mapNotNull { it.toFloatOrNull() }
            if (v.size == 4) RectF(v[0] * w, v[1] * h, v[2] * w, v[3] * h) else null
        }
    }

    private fun alpha(color: String, a: Int) = Color.parseColor(color).let { Color.argb(a, Color.red(it), Color.green(it), Color.blue(it)) }

    private fun refreshOverlays() {
        val index = page
        val palette = config.reader.palette
        val marks = ArrayList<Pair<Triple<Int, Int, Int>, Int>>()
        val direct = ArrayList<Pair<RectF, Int>>()
        highlights.forEach { h ->
            val m = parse(h.location) ?: return@forEach
            if (m.second < 0) { if (m.first == index) storedRects(h.location).forEach { direct += it to alpha(h.color, 90) } }
            else marks += m to alpha(h.color, 90)
        }
        found?.let { marks += it to alpha(palette.search, 130) }
        spoken?.let { marks += it to Color.argb(80, 103, 80, 164) }
        picked?.let { marks += it to alpha(palette.selection, 120) }
        val here = marks.filter { it.first.first == index }
        if (here.isEmpty()) { view.overlays = direct; return }
        worker.execute {
            if (closed) return@execute
            val pageText = text.page(index)
            val rects = here.flatMap { (m, color) -> pageText.rects(m.second, m.third).map { it to color } }
            main.post { if (index == page) view.overlays = direct + rects }
        }
    }

    override fun select(anchorX: Float, anchorY: Float, x: Float, y: Float, finished: Boolean) {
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
            main.post {
                if (index != page) return@post
                picked = Triple(index, from, to)
                refreshOverlays()
                if (finished && chosen.isNotBlank()) {
                    val top = box.minOfOrNull { it.top } ?: 0f
                    val bottom = box.maxOfOrNull { it.bottom } ?: 0f
                    val pw = view.pageWidth; val ph = view.pageHeight
                    val stored = box.joinToString(";") { r -> listOf(r.left / pw, r.top / ph, r.right / pw, r.bottom / ph).joinToString(",") { v -> "%.4f".format(java.util.Locale.US, v.coerceIn(0f, 1f)) } }
                    selection = Selection(chosen, "$index:$from:$to@$stored", top / view.pageHeight, bottom / view.pageHeight)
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
        if (m.first != page) show(m.first) else refreshOverlays()
    }

    override fun clearSearchResult() {
        if (found == null) return
        found = null
        refreshOverlays()
    }

    override fun sentences(result: (List<Sentence>) -> Unit) {
        val index = page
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
        if (page >= pageCount - 1) return false
        show(page + 1) { done() }
        return true
    }

    override fun excerpt(result: (String) -> Unit) {
        val index = page
        worker.execute {
            if (closed) return@execute
            val t = text.page(index).text.replace(Regex("\\s+"), " ").trim().take(90)
            main.post { result(t.ifEmpty { tr("Sayfa ${index + 1}", "Page ${index + 1}") }) }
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
