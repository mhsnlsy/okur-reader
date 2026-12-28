package app.okur.engine

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.text.Normalizer

/**
 * The rule of the reader: a tapped note reference shows the note on the same page; only when the link is not a note does the book
 * move. Books mark notes in many ways (EPUB 3 semantics, Word exports, Calibre, MOBI), so the reference ([Hint], measured by
 * reader.js) and the text it points to are both looked at. The Mac and the iPhone use the same rules in notes.js.
 */
object Footnotes {
    data class Hint(val ref: Boolean = false, val sup: Boolean = false, val label: String = "", val leading: Boolean = false, val inNote: Boolean = false)

    private val BLOCK = setOf("p", "div", "li", "dd", "dt", "td", "th", "tr", "aside", "section", "article", "blockquote", "pre", "figure", "table", "ul", "ol", "dl", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "body")
    private val MARK = Regex("""^(?:(?:dipnot|not|note|dn|fn|n)\.?\s*)?[\[({]?\s*(\d{1,4}|[ivxlcdm]{1,7}|[a-z]|[*∗†‡§¶#]{1,4})\s*[\])}]?[.,:)]?$""", RegexOption.IGNORE_CASE)
    private val START = Regex("""^[\[({]?\s*(\d{1,4}|[*∗†‡§¶]{1,4})\s*(?:[\])}.:,)]|\s|$)""")
    private const val ARROWS = """[\s\u21A9\u21B5\u21D1\u2191\u2190\u2934\u23CE\uFE0E\uFE0F]+"""
    private val EDGES = Regex("^$ARROWS|$ARROWS$")
    private val FIRST = Regex("""^[\[({]?\s*([\p{L}\p{N}*∗†‡§¶#]{1,7})\s*[\])}]?[.:)]?\s*""")
    private val INVISIBLE = Regex("[\u00AD\u200B\u2060\uFEFF\r]")
    private val SPACE = Regex("""[\s\u00A0]+""")
    private val SINGLE = setOf("footnote", "endnote", "rearnote", "fn", "note", "dipnot")
    private const val LIMIT = 4000

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).replace(INVISIBLE, "").replace(SPACE, " ").trim()
    private fun markOf(s: String) = MARK.find(norm(s))?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT).orEmpty()
    private fun isBlock(n: Node) = n is Element && n.local() in BLOCK
    private fun heading(e: Element) = e.local().length == 2 && e.local()[0] == 'h' && e.local()[1] in '1'..'6'
    private fun tidy(s: String) = s.replace(INVISIBLE, "").split('\n').map { it.replace(SPACE, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    private fun raw(n: Node): String = buildString { fun walk(x: Node) { if (x is TextNode) append(x.wholeText) else x.childNodes().forEach(::walk) }; walk(n) }

    /** Text with one line per block. */
    private fun lines(n: Node): String {
        val out = StringBuilder()
        fun walk(x: Node) {
            if (x is TextNode) { out.append(x.wholeText.replace(SPACE, " ")); return }
            val name = (x as? Element)?.local().orEmpty()
            if (name == "script" || name == "style") return
            if (name == "br") { out.append('\n'); return }
            val cell = name == "td" || name == "th"
            val b = name in BLOCK && !cell
            if (b) out.append('\n') else if (cell) out.append(' ')
            x.childNodes().forEach(::walk)
            if (b) out.append('\n')
        }
        walk(n)
        return tidy(out.toString())
    }

    /** Text of [root] in front of [el]. */
    private fun before(root: Element, el: Element): String {
        val s = StringBuilder()
        var hit = false
        fun walk(x: Node) { if (hit) return; if (x === el) { hit = true; return }; if (x is TextNode) s.append(x.wholeText) else x.childNodes().forEach(::walk) }
        walk(root)
        return norm(s.toString())
    }

    /** The first line of text from [el] on, for anchors that stand between the paragraphs. */
    private fun gather(body: Element, el: Element): String {
        val s = StringBuilder()
        var on = false
        var done = false
        fun full() = norm(s.toString()).isNotEmpty() && markOf(s.toString()).isEmpty()
        fun walk(x: Node) {
            if (done) return
            if (x === el) on = true
            if (x is TextNode) { if (on) s.append(x.wholeText); return }
            val edge = isBlock(x) || (x is Element && x.local() == "br")
            if (edge && on && full()) { done = true; return }
            x.childNodes().forEach(::walk)
            if (edge && on && full()) done = true
        }
        walk(body)
        return tidy(s.toString().replace(SPACE, " "))
    }

    private fun single(e: Element) = "${e.attr("class")} ${e.attr("epub:type")} ${e.attr("role")}".lowercase(java.util.Locale.ROOT).split(SPACE)
        .any { it.substringAfter(':').removePrefix("doc-") in SINGLE }
    private fun tokened(e: Element) = " ${e.attr("data-mr")} ".contains(" footnote ")
    private fun noteStart(e: Element): Boolean {
        if (START.containsMatchIn(norm(raw(e)))) return true
        val a = e.getAllElements().firstOrNull { it.local() == "a" && it.attr("href").isNotEmpty() }
        return a != null && before(e, a).isEmpty()
    }

    /** The text of the note behind a link, or null if the link should be followed. */
    fun find(book: ReflowBook, from: String, href: String, hint: Hint): String? {
        val target = Paths.resolve(from, href)
        val h = target.indexOf('#')
        if (h < 0) return null
        val file = target.substring(0, h)
        val id = target.substring(h + 1).ifEmpty { return null }
        val label = markOf(hint.label)
        val ref = hint.ref
        val body = HtmlProcessor.body(book.read(file) ?: return null, book.xhtml, file)
        val all = body.getAllElements()
        val el = all.firstOrNull { it.attr("id") == id } ?: all.firstOrNull { it.attr("name") == id } ?: return null
        if (el === body) return null
        val parents = generateSequence(el.parent()) { it.parent() }.takeWhile { it !== body }.toList()

        var block = if (isBlock(el)) el else parents.firstOrNull { isBlock(it) }
        if (block != null && block !== el && block.getAllElements().any { it !== block && isBlock(it) }) block = null   // a wrapper around many paragraphs
        if (block != null && (block.local() == "td" || block.local() == "th")) block = block.parents().firstOrNull { it.local() == "tr" } ?: block
        // a note's anchor stands at its beginning; text in front of it means that this is the way back into the text
        if (!ref && block != null && block !== el && before(block, el).isNotEmpty()) return null

        val semantic = single(el) || (block != null && single(block))
        val token = tokened(el) || parents.any(::tokened) || tokened(body)
        var text = if (block != null) lines(block) else gather(body, el)
        if (block != null && block.local() == "dt") {
            var n = block.nextElementSibling()
            while (n != null && n.local() == "dd") { text += "\n" + lines(n); n = n.nextElementSibling() }
        }
        if (block != null && (text.isEmpty() || markOf(text).isNotEmpty())) {
            val n = block.nextElementSibling()
            if (n != null && !heading(n)) text = (text + " " + lines(n)).trim() else if (!ref) return null
        } else if (block != null && !ref && heading(block)) return null
        else if (block != null && (block.local() == "p" || block.local() == "div")) {
            // further paragraphs of the same note, if it is certain where the next note begins
            val more = ArrayList<String>()
            var n = block.nextElementSibling()
            while (n != null && more.size < 6 && n.local() in setOf("p", "div", "blockquote") && !noteStart(n)) { more += lines(n); n = n.nextElementSibling() }
            if (n != null && more.size in 1..5 && noteStart(n) && noteStart(block)) text += "\n" + more.filter { it.isNotEmpty() }.joinToString("\n")
        }
        if (text.isEmpty()) return null

        if (!ref) {
            if (text.length > LIMIT) return null
            if (hint.leading && (!token || hint.inNote)) return null   // contents, indexes and the numbers in front of the notes
            if (label.isNotEmpty()) {
                val back = block != null && block.getAllElements().any { a ->
                    a.local() == "a" && a.attr("href").isNotEmpty() && Paths.resolve(file, a.attr("href")).substringBefore('#') == from && before(block, a).isEmpty()
                }
                val same = START.find(norm(text))?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT) == label
                if (!(hint.sup || semantic || token || back || same)) return null
            } else if (!semantic || hint.inNote) return null
        }
        // the number and the arrow back are for the page, not for the pop-up
        text = text.replace(EDGES, "")
        val first = FIRST.find(text)
        if (first != null && label.isNotEmpty() && markOf(first.groupValues[1]) == label && first.value.length < text.length && !first.value.last().isLetterOrDigit())
            text = text.substring(first.value.length)
        text = text.replace(Regex("^$ARROWS"), "")
        return text.take(12000).ifEmpty { null }
    }
}
