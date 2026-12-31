package app.okur.engine

/** Shared pieces of the document converters (TXT, HTML, RTF, DOCX, DOC): a book built in memory from generated XHTML chapters. */
internal object Synth {
    const val CHAPTER_TARGET = 60000
    const val MAX_FILE = 150L * 1024 * 1024

    class Heading(val level: Int, val text: String)
    /** One piece of the document. [size] is the text length; -1 means "measure the html". */
    class Block(val html: String, val heading: Heading? = null, val size: Int = -1)
    /** A piece of inline text. [raw] is ready made markup (pictures), [br] a line break. */
    class Run(var text: String, val key: String = "", val href: String = "", val raw: String? = null, val br: Boolean = false)

    fun esc(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) when (c) { '&' -> sb.append("&amp;"); '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;"); '"' -> sb.append("&quot;"); else -> sb.append(c) }
        return sb.toString()
    }

    private val TAG = Regex("<[^>]*>")
    private val ENT = Regex("&[a-zA-Z#0-9]+;")
    fun plain(html: String): String = html.replace(TAG, "").replace(ENT, " ")

    fun page(title: String, body: String, lang: String): String =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n" +
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"" + (if (lang.isNotEmpty()) " lang=\"${esc(lang)}\" xml:lang=\"${esc(lang)}\"" else "") +
            "><head><meta charset=\"utf-8\"/><title>${esc(title)}</title></head><body>$body</body></html>"

    fun emptyMeta(format: String) = BookMeta(title = "", format = format)

    fun fmtKey(b: Boolean, i: Boolean, u: Boolean, s: Boolean, sup: Boolean, sub: Boolean): String =
        (if (b) "b" else "") + (if (i) "i" else "") + (if (u) "u" else "") + (if (s) "s" else "") + (if (sup) "^" else "") + (if (sub) "v" else "")

    private fun runHtml(text: String, key: String): String {
        var t = esc(text)
        if ('v' in key) t = "<sub>$t</sub>"
        if ('^' in key) t = "<sup>$t</sup>"
        if ('s' in key) t = "<s>$t</s>"
        if ('u' in key) t = "<u>$t</u>"
        if ('i' in key) t = "<i>$t</i>"
        if ('b' in key) t = "<b>$t</b>"
        return t
    }

    fun runsHtml(runs: List<Run>): String {
        val out = ArrayList<Run>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.key == r.key && last.href == r.href && !r.br && !last.br && r.raw == null && last.raw == null) last.text += r.text
            else out.add(Run(r.text, r.key, r.href, r.raw, r.br))
        }
        val html = StringBuilder()
        var i = 0
        while (i < out.size) {
            val r = out[i]
            when {
                r.br -> { html.append("<br/>"); i++ }
                r.raw != null -> { html.append(r.raw); i++ }
                r.href.isNotEmpty() -> {
                    val href = r.href
                    val inner = StringBuilder()
                    while (i < out.size && out[i].href == href && !out[i].br && out[i].raw == null) { inner.append(runHtml(out[i].text, out[i].key)); i++ }
                    html.append("<a href=\"${esc(href)}\">$inner</a>")
                }
                else -> { html.append(runHtml(r.text, r.key)); i++ }
            }
        }
        return html.toString()
    }

    private class Part(var title: String) { val html = StringBuilder(); var size = 0 }
    private class Hd(val title: String, val level: Int, val chapter: Int, val id: String?)

    /**
     * Splits a flat list of blocks into chapters: a new chapter starts at every heading of level <= [splitLevel];
     * long runs without headings are cut near [CHAPTER_TARGET] characters.
     */
    fun assemble(format: String, meta: BookMeta, blocks: List<Block>, resources: Map<String, ByteArray>?, splitLevel: Int = 1): SynthBook {
        val parts = ArrayList<Part>()
        val headings = ArrayList<Hd>()
        var cur: Part? = null
        fun start(title: String): Part { val p = Part(title); parts.add(p); cur = p; return p }
        var idSeq = 0
        val headTag = Regex("^<(h[1-6])")
        for (b in blocks) {
            val h = b.heading
            val c0 = cur
            if (h != null && h.level <= splitLevel && (c0 == null || c0.size > 0 || c0.html.isNotEmpty())) start(h.text)
            else if (c0 == null) start("")
            else if (h == null && c0.size >= CHAPTER_TARGET) start("")
            val c = cur!!
            if (h != null) {
                val first = c.html.isEmpty()
                val id = "h${++idSeq}"
                c.html.append(headTag.replaceFirst(b.html, "<$1 id=\"$id\""))
                headings.add(Hd(h.text, if (first) 0 else minOf(h.level, 3) - 1, parts.size - 1, if (first || h.level <= splitLevel) null else id))
                if (c.title.isEmpty()) c.title = h.text
            } else c.html.append(b.html)
            c.size += if (b.size < 0) plain(b.html).length else b.size
        }
        if (parts.isEmpty()) throw BadBookException(tr("Belgede okunabilir metin bulunamadı", "No readable text in the document", "El documento no contiene texto legible"))
        if (parts.sumOf { it.size } == 0 && resources.isNullOrEmpty()) throw BadBookException(tr("Belgede okunabilir metin bulunamadı", "No readable text in the document", "El documento no contiene texto legible"))
        parts.forEachIndexed { i, p -> if (p.title.isEmpty()) p.title = tr("Bölüm ${i + 1}", "Chapter ${i + 1}", "Capítulo ${i + 1}") }
        val toc = ArrayList<Hd>()
        parts.forEachIndexed { i, p ->
            val own = headings.filter { it.chapter == i }
            if (own.none { it.id == null }) toc.add(Hd(p.title, 0, i, null))
            toc.addAll(own)
        }
        val paths = parts.indices.map { "ch%04d.xhtml".format(it + 1) }
        val files = LinkedHashMap<String, ByteArray>()
        parts.forEachIndexed { i, p -> files[paths[i]] = page(p.title.ifEmpty { meta.title }, p.html.toString(), meta.language).toByteArray(Charsets.UTF_8) }
        resources?.let { files.putAll(it) }
        val entries = ArrayList<TocEntry>()
        var prev = -1
        for (h in toc) {
            val d = maxOf(0, minOf(h.level, prev + 1))
            prev = d
            entries.add(TocEntry(h.title, if (h.id != null) "${paths[h.chapter]}#${h.id}" else paths[h.chapter], d))
        }
        return SynthBook(meta, paths, entries, files)
    }
}

/** A book whose chapters were generated from another document format. */
class SynthBook internal constructor(
    override val meta: BookMeta,
    override val chapters: List<String>,
    override val toc: List<TocEntry>,
    private val files: Map<String, ByteArray>,
) : ReflowBook {
    override val coverPath: String? = null
    override val xhtml = true
    override fun read(path: String): ByteArray? = files[path]
    override fun close() {}
}
