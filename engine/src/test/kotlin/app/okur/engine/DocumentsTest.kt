package app.okur.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** DOCX, DOC, RTF, TXT and HTML readers; the expectations are the same as in desktop/test/formats.test.js. */
class DocumentsTest {
    private val dir = File(System.getProperty("samples"), "docs")
    private fun f(n: String) = File(dir, n).also { assertTrue("$n yok", it.exists()) }
    private fun html(b: ReflowBook, i: Int = 0) = String(b.read(b.chapters[i])!!, Charsets.UTF_8)
    private fun allHtml(b: ReflowBook) = b.chapters.indices.joinToString("") { html(b, it) }
    private fun text(b: ReflowBook) = b.chapters.indices.joinToString(" ") { html(b, it).substringAfter("<body").substringAfter(">").replace(Regex("<[^>]*>"), " ") }.replace(Regex("\\s+"), " ")
    private fun titles(b: ReflowBook) = b.toc.map { "${it.depth}:${it.title}" }

    private fun common(b: ReflowBook, type: String, withLinks: Boolean) {
        val t = text(b)
        for (s in listOf("Birinci Bölüm", "İkinci Bölüm", "kalın", "eğik", "Çok güzel bir paragraf: ğüşiöç ĞÜŞİÖÇ.")) assertTrue("$type: $s", s in t)
        assertTrue(b.meta.format.startsWith(type))
        val tt = titles(b).joinToString("|")
        assertTrue("$type toc $tt", "Birinci Bölüm" in tt && "İkinci Bölüm" in tt)
        for (e in b.toc) { assertTrue(e.depth in 0..3); assertTrue(e.href, e.href.substringBefore('#') in b.chapters) }
        val idx = TextIndex.build(b)
        assertTrue(idx.total > 100)
        for (e in b.toc) assertNotNull("toc ${e.href}", idx.resolve(e.href))
        assertTrue(idx.search("Üstel").isNotEmpty())
        if (withLinks) {
            val h = allHtml(b).replace("\n", "")
            assertTrue("$type link", "href=\"https://example.com/x\"" in h)
            assertTrue("$type table", Regex("<table>.*Veli").containsMatchIn(h))
        }
    }

    @Test fun docx() = DocxBook.open(f("ornek.docx")).use { b ->
        common(b, "DOCX", true)
        assertEquals("Deneme Belgesi", b.meta.title)
        assertEquals("Ali Veli", b.meta.author)
        val all = allHtml(b)
        assertTrue("<ul>" in all && "<ol" in all)
        val img = Regex("<img src=\"([^\"]+)\"").find(all)!!.groupValues[1]
        assertTrue(b.read(img)!!.size > 50)
        assertEquals("image/png", b.mime(img))
    }

    @Test fun docxWordStyles() = DocxBook.open(f("word-stilleri.docx")).use { b ->
        assertEquals(listOf("0:Giriş", "1:Madde işaretleri", "0:İkinci bölüm"), titles(b))
        val h = html(b, 0)
        assertTrue("<b>kalın</b>" in h && "<i>eğik</i>" in h)
        assertTrue("<ul>" in h && "<ol start=\"2\">" in h)
        assertTrue("<td><p>D</p></td>" in h)
    }

    @Test fun doc() = DocBook.open(f("ornek.doc")).use { b ->
        common(b, "DOC", true)
        assertEquals("Deneme Belgesi", b.meta.title)
        assertEquals("Ali Veli", b.meta.author)
    }

    @Test fun rtf() = RtfBook.open(f("ornek.rtf")).use { b -> common(b, "RTF", true) }

    @Test fun rtfCodePageUnicodeInfo() = RtfBook.open(f("ornek-word.rtf")).use { b ->
        assertEquals("Word RTF", b.meta.title)
        assertEquals("Ali", b.meta.author)
        assertEquals(listOf("0:Bölüm Bir"), titles(b))
        assertTrue(html(b), "Merhaba <b>dünya</b> şş €€" in html(b))
    }

    @Test fun html() = HtmlFileBook.open(f("ornek.html")).use { b -> common(b, "HTML", false) }

    @Test fun htmlCharsetScriptHeadings() = HtmlFileBook.open(f("ornek-cp1254.htm")).use { b ->
        assertEquals("Eski Sayfa", b.meta.title)
        assertTrue("Şğı içerik" in html(b))
        val out = HtmlProcessor.process(b.read(b.chapters[0])!!, b.xhtml, b.chapters[0], HtmlProcessor.Options())
        assertFalse("alert(1)" in out)
        assertEquals(listOf("0:Başlık"), titles(b))
    }

    @Test fun txtEncodingsAndChapters() {
        for (n in listOf("ornek-cp1254.txt", "ornek-utf16.txt")) TxtBook.open(f(n)).use { b ->
            assertTrue(n, "Çok güzel şiirler: ğüşıöç ĞÜŞİÖÇ." in text(b))
            assertEquals(n, listOf("0:ÖRNEK KİTAP", "0:BÖLÜM 1", "0:BÖLÜM 2"), titles(b))
        }
    }

    @Test fun txtHardWrappedLinesAreJoined() {
        val line = "Bu satır elle kırılmış bir metnin parçasıdır ve devam eder"
        val b = TxtBook.fromBytes(listOf(line, line, line, line, "son satır.", "", "Yeni paragraf burada başlıyor.").joinToString("\n").toByteArray())
        assertEquals(2, Regex("<p>").findAll(html(b)).count())
    }

    @Test fun badFilesFailCleanly() {
        val cases = listOf<Pair<String, () -> Unit>>(
            "docx" to { DocxBook.open(File.createTempFile("bad", ".docx").also { it.writeText("PK not a zip") }) },
            "doc" to { DocBook.fromBytes(ByteArray(2000) { 7 }) },
            "rtf" to { RtfBook.fromString("plain text") },
            "txt" to { TxtBook.fromBytes(ByteArray(3000)) },
            "html" to { HtmlFileBook.fromBytes("no markup here".toByteArray()) },
        )
        for ((n, c) in cases) assertThrows(n, BadBookException::class.java) { c() }
    }
}
