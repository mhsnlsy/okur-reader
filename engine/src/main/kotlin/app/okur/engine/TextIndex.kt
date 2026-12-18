package app.okur.engine

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Plain text of every chapter. Offsets count the characters of the body's text nodes without soft
 * hyphens, exactly like reader.js, so a position means the same thing on both sides and survives
 * changes of font, size or orientation.
 */
class TextIndex private constructor(
    val texts: List<String>,
    private val anchors: List<Map<String, Int>>,
    private val chapters: List<String>,
) {
    val starts: IntArray = IntArray(texts.size + 1).also { s ->
        texts.forEachIndexed { i, t -> s[i + 1] = s[i] + t.length.coerceAtLeast(1) }
    }
    val total: Int get() = starts.last().coerceAtLeast(1)

    fun progress(chapter: Int, offset: Int): Float =
        ((starts[chapter.coerceIn(0, texts.size - 1)] + offset).toFloat() / total).coerceIn(0f, 1f)

    /** Chapter and offset at a fraction of the whole book. */
    fun locate(fraction: Float): Pair<Int, Int> {
        val at = (fraction.coerceIn(0f, 1f) * total).toInt().coerceAtMost(total - 1)
        var c = 0
        while (c < texts.size - 1 && starts[c + 1] <= at) c++
        return c to (at - starts[c])
    }

    /** Chapter index and offset of a "path#anchor" link, or null if it is not part of the book. */
    fun resolve(href: String): Pair<Int, Int>? {
        val c = chapters.indexOf(href.substringBefore('#'))
        if (c < 0) return null
        return c to (anchors[c][href.substringAfter('#', "")] ?: 0)
    }

    data class Hit(val chapter: Int, val start: Int, val end: Int, val before: String, val match: String, val after: String)

    fun search(query: String, limit: Int = 500): List<Hit> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        texts.forEachIndexed { c, t ->
            val f = fold(t)
            var i = f.indexOf(q)
            while (i >= 0 && hits.size < limit) {
                val e = i + q.length
                hits += Hit(c, i, e, t.substring((i - 40).coerceAtLeast(0), i).replace('\n', ' '), t.substring(i, e), t.substring(e, (e + 60).coerceAtMost(t.length)).replace('\n', ' '))
                i = f.indexOf(q, e)
            }
        }
        return hits
    }

    companion object {
        /** Length preserving lower case that treats I, İ, ı and i alike. */
        fun fold(s: String): String = String(CharArray(s.length) {
            when (val c = s[it]) { 'I', 'İ', 'ı' -> 'i'; '\n', '\t', ' ' -> ' '; else -> c.lowercaseChar() }
        })

        fun build(book: ReflowBook): TextIndex {
            val texts = ArrayList<String>()
            val anchors = ArrayList<Map<String, Int>>()
            for (path in book.chapters) {
                val sb = StringBuilder()
                val ids = HashMap<String, Int>()
                val bytes = book.read(path)
                if (bytes != null) {
                    fun walk(n: Node) {
                        if (n is TextNode) {
                            for (c in n.wholeText) if (c != Hyphenator.SOFT && c != '\r') sb.append(c)
                        } else if (n is Element) {
                            val name = n.local()
                            if (name == "script" || name == "style") return
                            n.attr("id").ifEmpty { if (name == "a") n.attr("name") else "" }.takeIf { it.isNotEmpty() }?.let { ids.putIfAbsent(it, sb.length) }
                            n.childNodes().forEach(::walk)
                        }
                    }
                    HtmlProcessor.body(bytes, book.xhtml, path).childNodes().forEach(::walk)
                }
                texts += sb.toString()
                anchors += ids
            }
            return TextIndex(texts, anchors, book.chapters)
        }
    }
}
