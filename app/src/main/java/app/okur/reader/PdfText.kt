package app.okur.reader

import android.graphics.RectF
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File

/** Text of one page; boxes[i] is where character i is drawn (page points, top left origin). */
class PageText(val text: String, val boxes: List<RectF?>) {
    /** One rectangle per line for the characters in [start, end). */
    fun rects(start: Int, end: Int): List<RectF> {
        val out = ArrayList<RectF>()
        for (i in start.coerceAtLeast(0) until end.coerceAtMost(boxes.size)) {
            val b = boxes[i] ?: continue
            val last = out.lastOrNull()
            if (last != null && kotlin.math.abs(last.centerY() - b.centerY()) < b.height() * 0.6f && b.left >= last.left - 1f) last.union(b)
            else out += RectF(b)
        }
        return out
    }

    /** Index of the character nearest to the point, or -1 on a page without text. */
    fun nearest(x: Float, y: Float): Int {
        var best = -1
        var bestDistance = Float.MAX_VALUE
        boxes.forEachIndexed { i, b ->
            if (b == null) return@forEachIndexed
            val dx = maxOf(b.left - x, 0f, x - b.right)
            val dy = maxOf(b.top - y, 0f, y - b.bottom)
            val d = dx * dx + dy * dy * 9
            if (d < bestDistance) { bestDistance = d; best = i }
        }
        return best
    }
}

/** Text, search and outline through PdfBox; drawing is done by Android's PdfRenderer. */
class PdfText(private val file: File) {
    private var document: PDDocument? = null
    private val cache = object : LinkedHashMap<Int, PageText>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PageText>) = size > 40
    }

    private fun doc() = document ?: PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).also { document = it }

    @Synchronized
    fun page(index: Int): PageText = cache[index] ?: run {
        val text = StringBuilder()
        val boxes = ArrayList<RectF?>()
        fun gap(c: Char) { text.append(c); boxes.add(null) }
        val stripper = object : PDFTextStripper() {
            override fun writeString(string: String, positions: MutableList<TextPosition>) {
                for (p in positions) {
                    val s = p.unicode ?: continue
                    val w = p.widthDirAdj / s.length.coerceAtLeast(1)
                    val h = maxOf(p.heightDir, p.fontSizeInPt * 0.7f)
                    s.forEachIndexed { i, c ->
                        text.append(c)
                        boxes.add(RectF(p.xDirAdj + w * i, p.yDirAdj - h, p.xDirAdj + w * (i + 1), p.yDirAdj + h * 0.3f))
                    }
                }
            }
            override fun writeWordSeparator() = gap(' ')
            override fun writeLineSeparator() = gap('\n')
        }
        stripper.sortByPosition = true
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        runCatching { stripper.getText(doc()) }
        PageText(text.toString(), boxes).also { cache[index] = it }
    }

    /** Width and height of a page in points, as it is shown. */
    @Synchronized
    fun size(index: Int): Pair<Float, Float>? = runCatching {
        val page = doc().getPage(index)
        val box = page.cropBox ?: page.mediaBox
        if (page.rotation % 180 == 0) box.width to box.height else box.height to box.width
    }.getOrNull()

    /** title, depth, page index */
    @Synchronized
    fun outline(): List<Triple<String, Int, Int>> = runCatching {
        val d = doc()
        val out = ArrayList<Triple<String, Int, Int>>()
        fun walk(item: PDOutlineItem?, depth: Int) {
            var current = item
            var guard = 0
            while (current != null && guard++ < 2000 && out.size < 2000) {
                var dest: Any? = current.destination ?: (current.action as? com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo)?.destination
                if (dest is PDNamedDestination) dest = d.documentCatalog.findNamedDestinationPage(dest)
                val page = (dest as? PDPageDestination)?.retrievePageNumber() ?: -1
                if (page >= 0) out += Triple(current.title.orEmpty(), depth, page)
                if (depth < 6) walk(current.firstChild, depth + 1)
                current = current.nextSibling
            }
        }
        walk(d.documentCatalog.documentOutline?.firstChild, 0)
        out
    }.getOrDefault(emptyList())

    @Synchronized
    fun close() { runCatching { document?.close() }; document = null; cache.clear() }
}
