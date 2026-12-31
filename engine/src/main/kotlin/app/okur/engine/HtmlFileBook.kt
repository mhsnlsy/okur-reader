package app.okur.engine

import org.jsoup.Jsoup
import java.io.File

/**
 * Stand-alone HTML / HTM files. The page is kept as written (the reader sanitizes it); the encoding is fixed,
 * title/author are read from <head> and headings get ids so that a table of contents can point at them.
 */
class HtmlFileBook private constructor(
    override val meta: BookMeta,
    private val html: ByteArray,
    override val toc: List<TocEntry>,
) : ReflowBook {
    override val chapters = listOf(PATH)
    override val coverPath: String? = null
    override val xhtml = false
    override fun read(path: String): ByteArray? = if (path == PATH) html else null
    override fun close() {}

    companion object {
        const val PATH = "ch0001.html"
        private val CHARSET = Regex("<meta[^>]+charset\\s*=\\s*[\"']?\\s*([\\w-]+)", RegexOption.IGNORE_CASE)
        private val XMLENC = Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([\\w-]+)", RegexOption.IGNORE_CASE)
        private val MARKUP = Regex("<\\s*(html|body|p|div|h[1-6]|br|table|ul|ol|span|a|pre|center|font)\\b", RegexOption.IGNORE_CASE)

        fun decode(buf: ByteArray): String {
            val b0 = if (buf.isNotEmpty()) buf[0].toInt() and 0xFF else 0
            if (buf.size >= 2 && (b0 == 0xFF || b0 == 0xFE || b0 == 0xEF)) return TxtBook.decode(buf)
            val head = String(buf, 0, minOf(buf.size, 4096), Charsets.ISO_8859_1)
            val cs = (CHARSET.find(head) ?: XMLENC.find(head))?.groupValues?.get(1)?.lowercase()
            if (cs != null && cs != "utf-8" && cs != "utf8") {
                try { return String(buf, java.nio.charset.Charset.forName(cs)) } catch (e: Exception) { /* unknown label */ }
            }
            return TxtBook.decode(buf)
        }

        fun fromBytes(buf: ByteArray): ReflowBook {
            val str = decode(buf)
            if (!MARKUP.containsMatchIn(str)) throw BadBookException(tr("HTML içeriği bulunamadı", "No HTML content found", "No se encontró contenido HTML"))
            val doc = Jsoup.parse(str)
            doc.outputSettings().prettyPrint(false)
            doc.charset(Charsets.UTF_8)
            val meta = BookMeta(title = doc.title().trim(), format = "HTML")
            fun metaOf(vararg names: String): String {
                for (n in names) for (e in doc.select("meta")) {
                    if ((e.attr("name").equals(n, true) || e.attr("property").equals(n, true)) && e.attr("content").isNotBlank()) return e.attr("content").trim()
                }
                return ""
            }
            val lang = doc.selectFirst("html")?.let { it.attr("lang").ifEmpty { it.attr("xml:lang") } } ?: ""
            val body = doc.body()
            if (body.text().isBlank() && body.select("img").isEmpty()) throw BadBookException(tr("HTML belgesinde okunabilir metin yok", "No readable text in the HTML document", "El documento HTML no contiene texto legible"))
            val used = HashSet<String>()
            for (e in doc.getAllElements()) if (e.id().isNotEmpty()) used.add(e.id())
            var seq = 0
            class H(val title: String, val id: String, val level: Int)
            val heads = ArrayList<H>()
            for (e in body.getAllElements()) {
                val m = Regex("^h([1-6])$").find(e.tagName()) ?: continue
                val text = e.text()
                if (text.isEmpty()) continue
                var id = e.id()
                if (id.isEmpty()) {
                    do { id = "okur-h${++seq}" } while (id in used)
                    used.add(id); e.attr("id", id)
                }
                heads.add(H(text.take(160), id, m.groupValues[1].toInt()))
            }
            var title = meta.title
            if (title.isEmpty() && heads.isNotEmpty()) title = heads[0].title
            val full = BookMeta(
                title = title, author = metaOf("author", "dc.creator", "article:author"), language = lang.ifEmpty { metaOf("language", "dc.language") },
                publisher = metaOf("publisher", "dc.publisher"), description = metaOf("description", "og:description", "dc.description"),
                date = metaOf("date", "dc.date", "article:published_time"), format = "HTML",
            )
            val base = heads.minOfOrNull { it.level } ?: 1
            var prev = -1
            val toc = if (heads.isEmpty()) listOf(TocEntry(title.ifEmpty { "Belge" }, PATH, 0))
            else heads.map { h -> val d = maxOf(0, minOf(h.level - base, prev + 1)); prev = d; TocEntry(h.title, "$PATH#${h.id}", d) }
            return HtmlFileBook(full, doc.outerHtml().toByteArray(Charsets.UTF_8), toc)
        }

        fun open(file: File): ReflowBook {
            if (file.length() > Synth.MAX_FILE) throw BadBookException(tr("Dosya çok büyük", "The file is too large", "El archivo es demasiado grande"))
            val bytes = try { file.readBytes() } catch (e: Exception) { throw BadBookException(tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo"), e) }
            return try { fromBytes(bytes) } catch (e: BadBookException) { throw e } catch (e: Exception) { throw BadBookException(tr("HTML okunamadı: ${e.message}", "The HTML couldn't be read: ${e.message}", "No se pudo leer el HTML: ${e.message}"), e) }
        }
    }
}
