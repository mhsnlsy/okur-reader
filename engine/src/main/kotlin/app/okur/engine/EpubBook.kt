package app.okur.engine

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** EPUB 2 and EPUB 3 (reflowable) reader on top of the zip container. */
class EpubBook private constructor(private val zip: ZipFile) : ReflowBook {
    override lateinit var meta: BookMeta
        private set
    override var chapters: List<String> = emptyList()
        private set
    override var toc: List<TocEntry> = emptyList()
        private set
    override var coverPath: String? = null
        private set
    override val xhtml = true

    private val mimes = HashMap<String, String>()
    /** path -> obfuscation algorithm */
    private val obfuscated = HashMap<String, String>()
    private var uniqueId = ""

    override fun read(path: String): ByteArray? {
        val entry = zip.getEntry(path) ?: return null
        if (entry.size > MAX_ENTRY) return null
        val data = zip.getInputStream(entry).use { it.readBytes() }
        obfuscated[path]?.let { deobfuscate(data, it) }
        return data
    }

    override fun mime(path: String) = mimes[path] ?: Mime.of(path)
    override fun close() = zip.close()

    private fun xml(path: String): Document? =
        read(path)?.let { Jsoup.parse(it.inputStream(), null, "", Parser.xmlParser()) }

    private fun load() {
        val container = xml("META-INF/container.xml") ?: throw BadBookException(tr("Geçersiz EPUB: container.xml yok", "Invalid EPUB: container.xml is missing", "EPUB no válido: falta container.xml"))
        val opfPath = container.all("rootfile").firstOrNull()?.attr("full-path")
            ?: throw BadBookException(tr("Geçersiz EPUB: paket dosyası tanımlı değil", "Invalid EPUB: no package file declared", "EPUB no válido: no se indica el archivo de paquete"))
        val opf = xml(opfPath) ?: throw BadBookException(tr("Geçersiz EPUB: $opfPath bulunamadı", "Invalid EPUB: $opfPath not found", "EPUB no válido: no se encontró $opfPath"))
        readEncryption()

        data class Item(val id: String, val path: String, val type: String, val props: String)
        val items = opf.all("manifest").flatMap { it.all("item") }.map {
            Item(it.attr("id"), Paths.resolve(opfPath, it.attr("href")), it.attr("media-type"), it.attr("properties"))
        }
        val byId = items.associateBy { it.id }
        items.forEach { mimes[it.path] = if (it.type == "application/xhtml+xml") "text/html" else it.type }

        val md = opf.all("metadata").firstOrNull() ?: opf
        fun values(name: String) = md.all(name).map { it.text().trim() }.filter { it.isNotEmpty() }
        val uidRef = opf.all("package").firstOrNull()?.attr("unique-identifier").orEmpty()
        uniqueId = md.all("identifier").firstOrNull { it.attr("id") == uidRef }?.text()
            ?: values("identifier").firstOrNull().orEmpty()

        val spine = opf.all("spine").firstOrNull()
        chapters = spine?.all("itemref").orEmpty().mapNotNull { byId[it.attr("idref")]?.path }
            .filter { zip.getEntry(it) != null }
        if (chapters.isEmpty()) throw BadBookException(tr("Geçersiz EPUB: okunacak bölüm yok", "Invalid EPUB: nothing to read", "EPUB no válido: no hay nada que leer"))

        meta = BookMeta(
            title = values("title").firstOrNull() ?: "",
            author = values("creator").joinToString(", "),
            language = values("language").firstOrNull().orEmpty(),
            publisher = values("publisher").joinToString(", "),
            description = values("description").firstOrNull()?.let { Jsoup.parse(it).text() }.orEmpty(),
            date = values("date").firstOrNull().orEmpty(),
            identifier = uniqueId,
            subjects = values("subject"),
            rights = values("rights").firstOrNull().orEmpty(),
            format = "EPUB " + (opf.all("package").firstOrNull()?.attr("version")?.take(1) ?: ""),
        )

        val coverId = md.all("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
        coverPath = (items.firstOrNull { "cover-image" in it.props } ?: byId[coverId]?.takeIf { it.type.startsWith("image/") }
            ?: items.firstOrNull { it.type.startsWith("image/") && (it.id + it.path).contains("cover", true) })?.path

        val nav = items.firstOrNull { it.props.split(' ').contains("nav") }
        var entries = nav?.let { navToc(it.path) }.orEmpty()
        if (entries.isEmpty()) {
            val ncx = byId[spine?.attr("toc")] ?: items.firstOrNull { it.type == "application/x-dtbncx+xml" }
            entries = ncx?.let { ncxToc(it.path) }.orEmpty()
        }
        toc = entries.ifEmpty { chapters.mapIndexed { i, p -> TocEntry(headingOf(p) ?: tr("Bölüm ${i + 1}", "Chapter ${i + 1}", "Capítulo ${i + 1}"), p) } }
    }

    private fun headingOf(path: String): String? =
        xml(path)?.let { d -> listOf("h1", "h2", "h3").firstNotNullOfOrNull { d.all(it).firstOrNull()?.text()?.trim()?.ifEmpty { null } } }

    private fun navToc(path: String): List<TocEntry> {
        val doc = xml(path) ?: return emptyList()
        val navs = doc.all("nav")
        val nav = navs.firstOrNull { it.attr("epub:type").split(' ').contains("toc") } ?: navs.firstOrNull() ?: return emptyList()
        val out = ArrayList<TocEntry>()
        fun walk(ol: Element, depth: Int) {
            for (li in ol.children().filter { it.local() == "li" }) {
                val a = li.children().firstOrNull { it.local() == "a" || it.local() == "span" }
                val href = a?.attr("href").orEmpty()
                if (a != null && href.isNotEmpty()) out += TocEntry(a.text().trim(), Paths.resolve(path, href), depth)
                li.children().filter { it.local() == "ol" }.forEach { walk(it, depth + 1) }
            }
        }
        nav.children().filter { it.local() == "ol" }.forEach { walk(it, 0) }
        return out
    }

    private fun ncxToc(path: String): List<TocEntry> {
        val doc = xml(path) ?: return emptyList()
        val out = ArrayList<TocEntry>()
        fun walk(el: Element, depth: Int) {
            for (p in el.children().filter { it.local() == "navpoint" }) {
                val label = p.children().firstOrNull { it.local() == "navlabel" }?.text()?.trim().orEmpty()
                val src = p.children().firstOrNull { it.local() == "content" }?.attr("src").orEmpty()
                if (src.isNotEmpty()) out += TocEntry(label, Paths.resolve(path, src), depth)
                walk(p, depth + 1)
            }
        }
        doc.all("navMap").firstOrNull()?.let { walk(it, 0) }
        return out
    }

    private fun readEncryption() {
        if (zip.getEntry("META-INF/rights.xml") != null) throw DrmException()
        val enc = xml("META-INF/encryption.xml") ?: return
        for (data in enc.all("EncryptedData")) {
            val alg = data.all("EncryptionMethod").firstOrNull()?.attr("Algorithm").orEmpty()
            val uri = data.all("CipherReference").firstOrNull()?.attr("URI").orEmpty()
            if (alg != IDPF && alg != ADOBE) throw DrmException()
            obfuscated[Paths.decode(uri)] = alg
        }
    }

    /** Font obfuscation is not DRM; it is defined by the EPUB specification. */
    private fun deobfuscate(data: ByteArray, alg: String) {
        val key: ByteArray
        val span: Int
        if (alg == IDPF) {
            key = MessageDigest.getInstance("SHA-1").digest(uniqueId.filterNot { it in " \t\r\n" }.toByteArray())
            span = 1040
        } else {
            val hex = uniqueId.substringAfterLast(':').replace("-", "")
            if (hex.length < 32) return
            key = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            span = 1024
        }
        for (i in 0 until minOf(span, data.size)) data[i] = (data[i].toInt() xor key[i % key.size].toInt()).toByte()
    }

    companion object {
        private const val IDPF = "http://www.idpf.org/2008/embedding"
        private const val ADOBE = "http://ns.adobe.com/pdf/enc#RC"
        private const val MAX_ENTRY = 40L * 1024 * 1024

        fun open(file: File): EpubBook {
            val zip = try { ZipFile(file) } catch (e: Exception) { throw BadBookException(tr("Dosya bozuk: EPUB arşivi açılamadı", "Damaged file: the EPUB archive couldn't be opened", "Archivo dañado: no se pudo abrir el EPUB"), e) }
            return try {
                EpubBook(zip).also { it.load() }
            } catch (e: Exception) {
                zip.close()
                if (e is DrmException || e is BadBookException) throw e
                throw BadBookException(tr("EPUB okunamadı: ${e.message}", "The EPUB couldn't be read: ${e.message}", "No se pudo leer el EPUB: ${e.message}"), e)
            }
        }
    }
}

/** Tag name without XML namespace prefix, lower case. */
internal fun Element.local(): String = tagName().substringAfter(':').lowercase()
internal fun Element.all(name: String): List<Element> = getAllElements().filter { it.local() == name.lowercase() }
