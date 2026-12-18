package app.okur.reader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.animation.DecelerateInterpolator
import app.okur.engine.Effect
import kotlin.math.hypot

/**
 * Page turn effects shared by all engines: a picture of the old page is laid over the view,
 * the engine moves underneath, then the picture leaves with the chosen animation.
 */
class PageTurnView(context: Context) : View(context) {
    private var old: Bitmap? = null
    private var progress = 0f
    private var forward = true
    private var effect = Effect.SLIDE
    private var paper = Color.WHITE
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())

    fun turn(target: View, forward: Boolean, effect: Effect, millis: Int, paperColor: String,
             perform: (ready: (Boolean) -> Unit) -> Unit, finished: () -> Unit) {
        var done = false
        fun finish() { if (!done) { done = true; old = null; invalidate(); finished() } }
        // never stay covered if the engine does not answer
        handler.postDelayed(::finish, 5000)
        if (effect == Effect.NONE) { perform { finish() }; return }
        capture(target) { bitmap ->
            if (bitmap == null) { perform { finish() }; return@capture }
            this.forward = forward
            this.effect = effect
            paper = runCatching { Color.parseColor(paperColor) }.getOrDefault(Color.WHITE)
            old = bitmap
            progress = 0f
            invalidate()
            perform { moved ->
                if (!moved) finish()
                else ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = millis.toLong()
                    interpolator = DecelerateInterpolator(1.3f)
                    addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = finish()
                    })
                    start()
                }
            }
        }
    }

    private fun capture(target: View, result: (Bitmap?) -> Unit) {
        val window = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
        if (window == null || target.width <= 0 || target.height <= 0) return result(null)
        val at = IntArray(2)
        target.getLocationInWindow(at)
        val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, Rect(at[0], at[1], at[0] + target.width, at[1] + target.height), bitmap,
                { code -> result(bitmap.takeIf { code == PixelCopy.SUCCESS }) }, handler)
        } catch (e: IllegalArgumentException) {
            result(null)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val page = old ?: return
        // the picture was taken with the blue light filter on it, which is applied again when drawn
        paint.colorFilter = app.okur.ui.WarmFilter.inverse
        val w = width.toFloat()
        val h = height.toFloat()
        paint.alpha = 255
        paint.shader = null
        when (effect) {
            Effect.FADE -> { paint.alpha = ((1 - progress) * 255).toInt(); canvas.drawBitmap(page, 0f, 0f, paint) }
            Effect.SLIDE -> {
                val x = if (forward) -w * progress else w * progress
                canvas.drawBitmap(page, x, 0f, paint)
                val edge = if (forward) x + w else x
                val to = edge + if (forward) 36f else -36f
                paint.shader = LinearGradient(edge, 0f, to, 0f, 0x40000000, 0, Shader.TileMode.CLAMP)
                canvas.drawRect(minOf(edge, to), 0f, maxOf(edge, to), h, paint)
            }
            Effect.CURL -> drawCurl(canvas, page, w, h)
            Effect.NONE -> {}
        }
    }

    /** The corner is pulled across the page; the fold is the bisector of its start and current place. */
    private fun drawCurl(canvas: Canvas, page: Bitmap, w: Float, h: Float) {
        if (progress <= 0.001f) { canvas.drawBitmap(page, 0f, 0f, paint); return }
        val cx = if (forward) w else 0f
        val px = if (forward) w - 2.3f * w * progress else 2.3f * w * progress
        val py = h - h * 0.22f * kotlin.math.sin(progress * Math.PI).toFloat()
        var nx = cx - px
        var ny = h - py
        val len = hypot(nx, ny)
        nx /= len; ny /= len
        val mx = (cx + px) / 2
        val my = (h + py) / 2
        val big = (w + h) * 4
        val half = Path().apply {
            moveTo(mx - ny * big, my + nx * big)
            lineTo(mx + ny * big, my - nx * big)
            lineTo(mx + ny * big + nx * big, my - nx * big + ny * big)
            lineTo(mx - ny * big + nx * big, my + nx * big + ny * big)
            close()
        }
        val sheet = Path().apply { addRect(0f, 0f, w, h, Path.Direction.CW) }
        val lifted = Path().apply { op(sheet, half, Path.Op.INTERSECT) }
        val flat = Path().apply { op(sheet, half, Path.Op.DIFFERENCE) }

        canvas.save(); canvas.clipPath(flat); canvas.drawBitmap(page, 0f, 0f, paint); canvas.restore()

        val d = 2 * (mx * nx + my * ny)
        val mirror = Matrix().apply {
            setValues(floatArrayOf(1 - 2 * nx * nx, -2 * nx * ny, d * nx, -2 * nx * ny, 1 - 2 * ny * ny, d * ny, 0f, 0f, 1f))
        }
        val flap = Path().apply { lifted.transform(mirror, this) }
        canvas.save()
        canvas.clipPath(flap)
        canvas.drawColor(paper)
        canvas.concat(mirror)
        paint.alpha = 45 // text showing through the back of the sheet
        canvas.drawBitmap(page, 0f, 0f, paint)
        paint.alpha = 255
        canvas.restore()
        canvas.save()
        canvas.clipPath(flap)
        paint.shader = LinearGradient(mx, my, mx - nx * w * 0.18f, my - ny * w * 0.18f, intArrayOf(0x55000000, 0x18000000, 0), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        canvas.restore()
        paint.shader = null
    }
}
