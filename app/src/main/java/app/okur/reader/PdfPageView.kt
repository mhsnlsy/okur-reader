package app.okur.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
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

/**
 * One PDF page with zoom and pan. Only what is visible is rendered, at screen resolution,
 * so memory stays flat at any zoom level.
 */
class PdfPageView(context: Context) : View(context) {
    interface Host {
        /** Render the page into [bitmap] using [transform] (page points to bitmap pixels). */
        fun render(bitmap: Bitmap, transform: Matrix, done: () -> Unit)
        fun tap(x: Float, y: Float)
        fun swipe(direction: Int)
        fun select(anchorX: Float, anchorY: Float, x: Float, y: Float, finished: Boolean)
    }

    var host: Host? = null
    var pageWidth = 0f; private set
    var pageHeight = 0f; private set
    var fitWidth = false
    var background0 = Color.WHITE
    var colors: ColorMatrix? = null
        set(value) { field = value; paint.colorFilter = value?.let { ColorMatrixColorFilter(it) }; invalidate() }
    var dim = 0f
    /** Rectangles in page points with their color. */
    var overlays: List<Pair<RectF, Int>> = emptyList()
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mark = Paint()
    /** page points -> view pixels */
    private val transform = Matrix()
    private var rendered: Bitmap? = null
    private val renderedTransform = Matrix()
    private var zoom = 1f
    private var generation = 0

    private fun fitScale(): Float =
        if (pageWidth <= 0 || width == 0) 1f else if (fitWidth) width / pageWidth else min(width / pageWidth, height / pageHeight)

    /** Called whenever the zoom level changes (1 = page fitted). */
    var onZoom: ((Float) -> Unit)? = null

    /** [keepZoom]: turning pages keeps the zoom the reader chose. */
    fun setPage(width: Float, height: Float, atBottom: Boolean = false, keepZoom: Boolean = false) {
        pageWidth = width; pageHeight = height
        if (!keepZoom) zoom = 1f
        onZoom?.invoke(zoom)
        rendered = null
        place(0f, if (atBottom) -1e9f else 0f)
        render()
    }

    /** Current zoom relative to the fitted page. */
    val zoomLevel get() = zoom

    private fun place(x: Float, y: Float) {
        val s = fitScale() * zoom
        val w = pageWidth * s
        val h = pageHeight * s
        val tx = if (w <= width) (width - w) / 2 else x.coerceIn(width - w, 0f)
        val ty = if (h <= height) (height - h) / 2 else y.coerceIn(height - h, 0f)
        transform.setScale(s, s)
        transform.postTranslate(tx, ty)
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

    fun render() {
        if (width == 0 || height == 0 || pageWidth <= 0) return
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val used = Matrix(transform)
        val mine = ++generation
        host?.render(bitmap, used) {
            if (mine == generation) { rendered = bitmap; renderedTransform.set(used); invalidate() }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        zoom = 1f
        onZoom?.invoke(zoom)
        place(0f, 0f)
        render()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(background0)
        val bitmap = rendered
        if (bitmap != null) {
            // while a gesture runs, the last rendering is moved and scaled along
            val m = Matrix()
            renderedTransform.invert(m)
            m.postConcat(transform)
            canvas.drawBitmap(bitmap, m, paint)
        }
        for ((rect, color) in overlays) {
            val r = RectF(rect)
            transform.mapRect(r)
            mark.color = color
            canvas.drawRect(r, mark)
        }
        if (dim > 0f) canvas.drawColor(Color.argb((dim.coerceIn(0f, .8f) * 255).toInt(), 0, 0, 0))
    }

    private fun toPage(x: Float, y: Float): FloatArray {
        val inverse = Matrix()
        transform.invert(inverse)
        return floatArrayOf(x, y).also { inverse.mapPoints(it) }
    }

    private var selecting = false
    private var anchor = floatArrayOf(0f, 0f)
    private var moved = false
    private var turned = false

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomBy(d.scaleFactor, d.focusX, d.focusY); moved = true; return true }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { host?.tap(e.x / width, e.y / height); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomBy(if (zoom > 1.05f) 1f / zoom else 2.5f, e.x, e.y); render(); return true
        }
        override fun onLongPress(e: MotionEvent) {
            selecting = true
            anchor = toPage(e.x, e.y)
            host?.select(anchor[0], anchor[1], anchor[0], anchor[1], false)
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val (x, y) = origin()
            place(x - dx, y - dy)
            val (nx, ny) = origin()
            if (abs(nx - x) > 0.5f || abs(ny - y) > 0.5f) moved = true
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            e1 ?: return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            if (zoom <= 1.05f && abs(dx) > width * 0.12f && abs(dx) > abs(dy) * 1.3f) { turned = true; host?.swipe(if (dx < 0) 1 else -1); return true }
            // in fit width mode a vertical flick at the end of the page goes on
            if (fitWidth && zoom <= 1.05f && abs(dy) > height * 0.12f && !moved) { turned = true; host?.swipe(if (dy < 0) 1 else -1); return true }
            return false
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { moved = false; turned = false; selecting = false }
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        if (selecting) {
            val p = toPage(e.x, e.y)
            val up = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
            host?.select(anchor[0], anchor[1], p[0], p[1], up)
            if (up) selecting = false
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_UP && moved && !turned) render()
        return true
    }
}
