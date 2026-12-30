package app.okur.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colors for showing a page in a theme: a linear recoloring that never touches the layout. */
object PdfColors {
    private fun channels(hex: String) = Color.parseColor(hex).let { floatArrayOf(Color.red(it).toFloat(), Color.green(it).toFloat(), Color.blue(it).toFloat()) }

    /** null: draw as is. */
    fun matrix(background: String, text: String): ColorMatrix? {
        val bg = channels(background)
        val fg = channels(text)
        if (bg.all { it == 255f }) return null
        val dark = bg[0] * .299f + bg[1] * .587f + bg[2] * .114f < 128f
        val m = FloatArray(20)
        if (!dark) {
            // black ink becomes the text color, white paper the background
            for (c in 0..2) { m[c * 5 + c] = (bg[c] - fg[c]) / 255f; m[c * 5 + 4] = fg[c] }
        } else {
            // invert lightness but keep hues (invert, then rotate hue by 180 degrees), then map to the theme
            val hue = arrayOf(floatArrayOf(-0.574f, 1.430f, 0.144f), floatArrayOf(0.426f, 0.430f, 0.144f), floatArrayOf(0.426f, 1.430f, -0.856f))
            for (c in 0..2) {
                val k = (fg[c] - bg[c]) / 255f
                for (s in 0..2) m[c * 5 + s] = -hue[c][s] * k
                m[c * 5 + 4] = bg[c] + 255f * k
            }
        }
        m[18] = 1f
        return ColorMatrix(m)
    }
}

/** A page of the document where it lies on the sheet the view shows; [scale] is sheet units per page point. */
class PdfSlot(val page: Int, val rect: RectF, val scale: Float)
/** A coloured rectangle, in points of its page. */
class PdfMark(val page: Int, val rect: RectF, val color: Int)

/**
 * One page, two pages side by side, or all pages below each other, with zoom and pan. One and two pages are rendered as they
 * are seen, at screen resolution. Scrolling needs pages that are ready before they come into view, so there every page near
 * the window has a picture of its own, and a sharp one of the window is laid over it when zoomed in. Memory stays flat either way.
 */
class PdfPageView(context: Context) : View(context) {
    interface Host {
        /** Render pages into [bitmap], each with its transform (page points to bitmap pixels). [wanted] is asked again just before the work. */
        fun render(bitmap: Bitmap, pages: List<Pair<Int, Matrix>>, wanted: () -> Boolean, done: (Boolean) -> Unit)
        fun tap(x: Float, y: Float)
        fun swipe(direction: Int)
        fun select(page: Int, anchorX: Float, anchorY: Float, x: Float, y: Float, finished: Boolean)
        /** The reader scrolled and is now on another page. */
        fun scrolledTo(page: Int)
        /** Other pages came into view. */
        fun shownChanged()
    }

    var host: Host? = null
    private var slots: List<PdfSlot> = emptyList()
    private var sheetWidth = 0f
    private var sheetHeight = 0f
    var continuous = false; private set
    var fitWidth = false
    var background0 = Color.WHITE
    var colors: ColorMatrix? = null
        set(value) { field = value; paint.colorFilter = value?.let { ColorMatrixColorFilter(it) }; paper.colorFilter = paint.colorFilter; invalidate() }
    var dim = 0f
    var overlays: List<PdfMark> = emptyList()
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paper = Paint().apply { color = Color.WHITE }
    private val mark = Paint()
    /** sheet units -> view pixels */
    private val transform = Matrix()
    private var rendered: Bitmap? = null
    private val renderedTransform = Matrix()
    private var zoom = 1f
    private var generation = 0
    /** Pages in view, first to last. */
    var shown: List<Int> = emptyList(); private set
    /** The page the reader is on while scrolling. */
    private var current = 0

    private fun fitScale(): Float =
        if (sheetWidth <= 0 || width == 0) 1f else if (fitWidth || continuous) width / sheetWidth else min(width / sheetWidth, height / sheetHeight)

    /** Called whenever the zoom level changes (1 = page fitted). */
    var onZoom: ((Float) -> Unit)? = null

    /** Shows other pages, from the top (or the bottom) of [start]. [keepZoom]: turning pages keeps the zoom the reader chose. */
    fun setPages(list: List<PdfSlot>, sheetWidth: Float, sheetHeight: Float, continuous: Boolean, start: Int, atBottom: Boolean = false, keepZoom: Boolean = false) {
        scroller.forceFinished(true)
        if (list !== slots) { pictures.clear(); pending.clear(); rendered = null }
        slots = list; this.sheetWidth = sheetWidth; this.sheetHeight = sheetHeight; this.continuous = continuous
        if (!keepZoom) zoom = 1f
        val side = if (keepZoom && zoom > 1f) origin().first else 0f
        onZoom?.invoke(zoom)
        if (continuous) goTo(start) else { rendered = null; place(side, if (atBottom) -1e9f else 0f); render() }
    }

    /** Brings the top of a page to the top of the view (all pages below each other). */
    fun goTo(page: Int) {
        scroller.forceFinished(true)
        current = page
        val slot = slots.firstOrNull { it.page == page } ?: return
        place(origin().first, -slot.rect.top * fitScale() * zoom)
        render()
    }

    /** Current zoom relative to the fitted page. */
    val zoomLevel get() = zoom

    private fun place(x: Float, y: Float) {
        val s = fitScale() * zoom
        val w = sheetWidth * s
        val h = sheetHeight * s
        val tx = if (w <= width) (width - w) / 2 else x.coerceIn(width - w, 0f)
        val ty = if (h <= height) (if (continuous) 0f else (height - h) / 2) else y.coerceIn(height - h, 0f)
        transform.setScale(s, s)
        transform.postTranslate(tx, ty)
        if (width > 0) {
            val top = -ty / s; val bottom = (height - ty) / s
            val now = slots.filter { it.rect.bottom > top && it.rect.top < bottom }.map { it.page }
            if (now != shown) { shown = now; host?.shownChanged() }
            if (continuous) wantPictures()
        }
        invalidate()
    }

    private fun origin() = FloatArray(9).also { transform.getValues(it) }.let { it[Matrix.MTRANS_X] to it[Matrix.MTRANS_Y] }

    fun zoomBy(factor: Float, fx: Float = width / 2f, fy: Float = height / 2f) {
        val (x, y) = origin()
        val old = zoom
        zoom = (zoom * factor).coerceIn(1f, 8f)
        val k = zoom / old
        place(fx - (fx - x) * k, fy - (fy - y) * k)
        onZoom?.invoke(zoom)
    }

    /** Sets an absolute zoom level around the center of the view. */
    fun zoomTo(level: Float) = zoomBy(level.coerceIn(1f, 8f) / zoom)

    private fun slot(page: Int) = slots.firstOrNull { it.page == page }
    /** page points -> view pixels */
    private fun matrix(s: PdfSlot) = Matrix().apply { setScale(s.scale, s.scale); postTranslate(s.rect.left, s.rect.top); postConcat(transform) }
    /** Where a rectangle of a page is in the view. */
    fun inView(page: Int, r: RectF): RectF? = slot(page)?.let { s -> RectF(r).also { matrix(s).mapRect(it) } }

    /** The window as it is seen now, at screen resolution. */
    fun render() {
        if (width == 0 || height == 0 || slots.isEmpty()) return
        val mine = ++generation
        if (continuous && shown.all { p -> pictures[p]?.let { zoom <= 1.01f && it.width >= width - 1 } ?: (zoom <= 1.01f) }) { rendered = null; invalidate(); return }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val used = Matrix(transform)
        host?.render(bitmap, shown.mapNotNull { slot(it) }.map { it.page to matrix(it) }, { mine == generation }) { ok ->
            if (ok && mine == generation) { rendered = bitmap; renderedTransform.set(used); invalidate() }
        }
    }

    // ---------- all pages below each other: a picture for each page near the window ----------

    private val pictures = HashMap<Int, Bitmap>()
    private val pending = HashSet<Int>()

    private fun wantPictures() {
        if (shown.isEmpty() || height == 0) return
        val near = (shown.first() - 1)..(shown.last() + 1)
        pictures.keys.retainAll { it in near }
        for (page in shown + listOf(shown.last() + 1, shown.first() - 1)) {
            val s = slot(page) ?: continue
            if (page in pictures || !pending.add(page)) continue
            val k = fitScale(); var w = s.rect.width() * k; var h = s.rect.height() * k
            // a page as long as a scroll gets a coarser picture; the sharp one of the window lies over it
            val less = min(1f, 4096f / max(w, h)); w *= less; h *= less
            val bitmap = Bitmap.createBitmap(max(1, w.toInt()), max(1, h.toInt()), Bitmap.Config.ARGB_8888)
            val of = slots
            host?.render(bitmap, listOf(page to Matrix().apply { setScale(s.scale * k * less, s.scale * k * less) }), { of === slots && page in ((shown.firstOrNull() ?: 0) - 1)..((shown.lastOrNull() ?: 0) + 1) }) { ok ->
                if (of !== slots) return@render
                pending.remove(page)
                if (ok) { pictures[page] = bitmap; if (less < 1f && scroller.isFinished) render(); invalidate() }
            }
        }
    }

    /** The page with the largest part in view; at the very end the last one, however short it is. */
    private fun reached(): Int {
        val s = fitScale() * zoom; val y = origin().second
        if (y < 0 && y <= height - sheetHeight * s + 1) return slots.last().page
        val top = -y / s; val bottom = (height - y) / s
        return shown.maxByOrNull { p -> slot(p)!!.rect.let { min(it.bottom, bottom) - max(it.top, top) } } ?: current
    }
    private fun scrolled() {
        val p = reached()
        if (p != current) { current = p; host?.scrolledTo(p) }
    }

    private val scroller = OverScroller(context)
    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        place(scroller.currX.toFloat(), scroller.currY.toFloat())
        scrolled()
        if (scroller.isFinished) render() else postInvalidateOnAnimation()
    }

    /** One window further or back; false at the end. */
    fun scrollScreen(forward: Boolean): Boolean {
        scroller.forceFinished(true)
        val (x, y) = origin(); val end = min(0f, height - sheetHeight * fitScale() * zoom)
        val to = (y + (if (forward) -1 else 1) * height * .88f).coerceIn(end, 0f)
        if (abs(to - y) < 1f) return false
        scroller.startScroll(x.toInt(), y.toInt(), 0, (to - y).toInt(), 260)
        postInvalidateOnAnimation()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        zoom = 1f
        onZoom?.invoke(zoom)
        pictures.clear(); pending.clear(); rendered = null
        slots = slots.toList()   // pictures still being made for the old size are not taken
        if (continuous) goTo(current) else { place(0f, 0f); render() }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(background0)
        if (continuous) for (p in shown) {
            val s = slot(p) ?: continue
            val r = RectF(s.rect).also { transform.mapRect(it) }
            canvas.drawRect(r, paper)
            pictures[p]?.let { canvas.drawBitmap(it, null, r, paint) }
        }
        val bitmap = rendered
        if (bitmap != null) {
            // while a gesture runs, the last rendering is moved and scaled along
            val m = Matrix()
            renderedTransform.invert(m)
            m.postConcat(transform)
            canvas.drawBitmap(bitmap, m, paint)
        }
        for (o in overlays) {
            if (o.page !in shown) continue
            mark.color = o.color
            canvas.drawRect(inView(o.page, o.rect) ?: continue, mark)
        }
        if (dim > 0f) canvas.drawColor(Color.argb((dim.coerceIn(0f, .8f) * 255).toInt(), 0, 0, 0))
    }

    /** The page under (or nearest to) a point of the view. */
    private fun pageAt(x: Float, y: Float): PdfSlot? {
        val p = floatArrayOf(x, y).also { val i = Matrix(); transform.invert(i); i.mapPoints(it) }
        fun off(v: Float, a: Float, b: Float) = if (v < a) a - v else if (v > b) v - b else 0f
        return shown.mapNotNull { slot(it) }.minByOrNull { off(p[0], it.rect.left, it.rect.right) + off(p[1], it.rect.top, it.rect.bottom) }
    }
    private fun onPage(s: PdfSlot, x: Float, y: Float) = floatArrayOf(x, y).also { val i = Matrix(); matrix(s).invert(i); i.mapPoints(it) }

    private var selecting: PdfSlot? = null
    private var anchor = floatArrayOf(0f, 0f)
    private var moved = false
    private var turned = false
    private var movedAside = false

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomBy(d.scaleFactor, d.focusX, d.focusY); moved = true; return true }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { if (!scroller.isFinished) { scroller.forceFinished(true); moved = true }; return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { host?.tap(e.x / width, e.y / height); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomBy(if (zoom > 1.05f) 1f / zoom else 2.5f, e.x, e.y); render(); return true
        }
        override fun onLongPress(e: MotionEvent) {
            val s = pageAt(e.x, e.y) ?: return
            selecting = s
            anchor = onPage(s, e.x, e.y)
            host?.select(s.page, anchor[0], anchor[1], anchor[0], anchor[1], false)
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val (x, y) = origin()
            place(x - dx, y - dy)
            val (nx, ny) = origin()
            if (abs(nx - x) > 0.5f || abs(ny - y) > 0.5f) moved = true
            if (abs(nx - x) > 0.5f) movedAside = true
            if (continuous) scrolled()
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (continuous) {
                val (x, y) = origin(); val s = fitScale() * zoom
                scroller.fling(x.toInt(), y.toInt(), vx.toInt(), vy.toInt(), min(0f, width - sheetWidth * s).toInt(), 0, min(0f, height - sheetHeight * s).toInt(), 0)
                turned = true; postInvalidateOnAnimation()
                return true
            }
            e1 ?: return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            // zoomed in, a swipe turns the page once the page cannot be moved further to that side
            if ((zoom <= 1.05f || !movedAside) && abs(dx) > width * 0.12f && abs(dx) > abs(dy) * 1.3f) { turned = true; host?.swipe(if (dx < 0) 1 else -1); return true }
            // in fit width mode a vertical flick at the end of the page goes on
            if (fitWidth && zoom <= 1.05f && abs(dy) > height * 0.12f && !moved) { turned = true; host?.swipe(if (dy < 0) 1 else -1); return true }
            return false
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { moved = false; turned = false; movedAside = false; selecting = null }
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        selecting?.let { s ->
            val p = onPage(s, e.x, e.y)
            val up = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
            host?.select(s.page, anchor[0], anchor[1], p[0], p[1], up)
            if (up) selecting = null
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_UP && moved && !turned) render()
        return true
    }
}
