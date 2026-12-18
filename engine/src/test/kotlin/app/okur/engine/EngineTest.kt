package app.okur.engine

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class EngineTest {
    private val samples = File(System.getProperty("samples"))
    private fun sample(n: String) = File(samples, n).also { assertTrue("$n yok: tools/make_samples.py çalıştırın", it.exists()) }

    @Test fun epub3MetadataTocCover() = EpubBook.open(sample("test-epub3.epub")).use { b ->
        assertEquals("Test Kitabı: Şehir ve Işık", b.meta.title)
        assertEquals("Ayşe Yılmaz", b.meta.author)
        assertEquals("tr", b.meta.language)
        assertEquals("Deneme Yayınları", b.meta.publisher)
        assertEquals(5, b.chapters.size)
        assertEquals(listOf("Kapak", "Metin Türleri", "Birinci Bölüm", "Süleymaniye", "İkinci Bölüm", "Üçüncü Bölüm"), b.toc.map { it.title })
        assertEquals(1, b.toc[3].depth)
        assertNotNull(b.read(b.coverPath!!))
    }

    @Test fun epub2UsesNcx() = EpubBook.open(sample("test-epub2.epub")).use { b ->
        assertEquals("Eski Biçim Kitabı", b.meta.title)
        assertEquals(listOf("Kapak", "Metin Türleri", "Birinci Bölüm", "İkinci Bölüm", "Üçüncü Bölüm"), b.toc.map { it.title })
    }

    @Test fun drmAndBrokenFilesFailCleanly() {
        assertThrows(DrmException::class.java) { EpubBook.open(sample("drm.epub")) }
        assertThrows(DrmException::class.java) { MobiBook.open(sample("drm.mobi")) }
        assertThrows(BadBookException::class.java) { EpubBook.open(sample("broken.epub")) }
        assertThrows(BadBookException::class.java) { MobiBook.open(sample("broken.mobi")) }
    }

    private fun checkMobi(name: String) = MobiBook.open(sample(name)).use { b ->
        assertEquals("Test Kitabı: Şehir ve Işık", b.meta.title)
        assertEquals("Ayşe Yılmaz", b.meta.author)
        val index = TextIndex.build(b)
        val all = index.texts.joinToString("\n")
        listOf("çğıöşü ÇĞİÖŞÜ", "Birinci dipnotun metni", "Süleymaniye", "Ayasofya", "Epigraf metni").forEach { assertTrue("$name: $it", all.contains(it)) }
        val titles = b.toc.map { it.title }
        assertTrue("$name toc $titles", titles.containsAll(listOf("Metin Türleri", "Birinci Bölüm", "İkinci Bölüm", "Üçüncü Bölüm")))
        // every TOC entry and every internal link lands inside the book
        b.toc.forEach { assertNotNull("$name: ${it.href}", index.resolve(it.href)) }
        val third = index.resolve(b.toc.first { it.title == "Üçüncü Bölüm" }.href)!!
        assertTrue("$name: bölüm konumu", index.texts[third.first].substring(third.second).trimStart().startsWith("Üçüncü Bölüm"))
        var images = 0
        b.chapters.forEach { c ->
            val doc = Jsoup.parse(String(b.read(c)!!))
            doc.select("img[src]").forEach { img -> assertNotNull("$name görsel ${img.attr("src")}", b.read(Paths.resolve(c, img.attr("src")))); images++ }
            doc.select("a[href]").filter { !it.attr("href").startsWith("http") }.forEach { a ->
                assertNotNull("$name bağlantı ${a.attr("href")}", index.resolve(Paths.resolve(c, a.attr("href"))))
            }
        }
        assertTrue("$name görsel sayısı $images", images >= 2)
        assertNotNull("$name kapak", b.coverPath)
    }

    @Test fun mobi6() = checkMobi("test-mobi6.mobi")
    @Test fun mobiKf8() = checkMobi("test-kf8.mobi")
    @Test fun mobiJoint() = checkMobi("test-both.mobi")
    @Test fun mobiUncompressed() = checkMobi("test-nocompress.mobi")

    /** calibre cannot write HUFF/CDIC, so build a file with fixed 8 bit codes by hand. */
    @Test fun mobiHuffCdic() {
        fun bytes(f: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).f() }.toByteArray()
        val text = "<html><body><h1>Huff</h1><p>Sıkıştırılmış Türkçe metin ığüşöç.</p></body></html>".toByteArray()
        val huff = bytes {
            writeBytes("HUFF"); writeInt(24); writeInt(24); writeInt(24 + 1024); writeInt(0); writeInt(0)
            repeat(256) { writeInt((255 shl 8) or 0x80 or 8) }
            repeat(64) { writeInt(0) }
        }
        val cdic = bytes {
            writeBytes("CDIC"); writeInt(16); writeInt(256); writeInt(8)
            repeat(256) { writeShort(512 + it * 3) }
            repeat(256) { writeShort(0x8001); writeByte(255 - it) }
        }
        val r0 = bytes {
            writeShort(17480); writeShort(0); writeInt(text.size); writeShort(1); writeShort(4096); writeShort(0); writeShort(0)
            writeBytes("MOBI"); writeInt(232); writeInt(2); writeInt(65001); writeInt(1); writeInt(6)
            while (size() < 16 + 232) writeByte(0xFF)
        }
        val b = r0.clone()
        fun set(off: Int, v: Int) { for (i in 0..3) b[off + i] = (v ushr (24 - 8 * i)).toByte() }
        set(84, 0); set(88, 0); set(108, -1); set(112, 2); set(116, 2); set(128, 0); set(244, -1)
        b[242] = 0; b[243] = 0
        val records = listOf(b, text, huff, cdic)
        val file = File.createTempFile("huff", ".mobi").apply { deleteOnExit() }
        file.writeBytes(bytes {
            write("Huff_Test".toByteArray().copyOf(32)); write(ByteArray(28)); writeBytes("BOOKMOBI"); write(ByteArray(8)); writeShort(records.size)
            var off = 78 + records.size * 8
            records.forEachIndexed { i, r -> writeInt(off); writeInt(i); off += r.size }
            records.forEach { write(it) }
        })
        MobiBook.open(file).use { m ->
            assertTrue(TextIndex.build(m).texts.joinToString("").contains("Sıkıştırılmış Türkçe metin ığüşöç."))
        }
    }

    @Test fun everyStyleTypeIsFoundInSample() = EpubBook.open(sample("test-epub3.epub")).use { b ->
        val found = b.chapters.flatMap { c ->
            HtmlProcessor.body(b.read(c)!!, true, c).getAllElements().flatMap { it.attr("data-mr").split(' ') }
        }.toSet()
        assertEquals("eksik türler", emptyList<String>(), StyleType.entries.map { it.token }.filter { it !in found })
    }

    @Test fun classificationKeepsSemantics() = EpubBook.open(sample("test-epub3.epub")).use { b ->
        val body = HtmlProcessor.body(b.read(b.chapters[1])!!, true, b.chapters[1])
        fun tokens(css: String) = body.selectFirst(css)!!.attr("data-mr").split(' ').toSet()
        assertTrue("regular" in tokens("#duz"))
        assertFalse("regular" in tokens(".verse"))
        assertFalse("regular" in tokens(".epigraph p"))
        assertFalse("cover title must not be a section title", "title" !in tokens("h1.title"))
        assertTrue("poem-title" in tokens(".poem h3"))
        assertFalse("title" in tokens(".poem h3"))
        assertTrue("link-internal" in tokens("#ic"))
        assertTrue("link-external" in tokens("#dis"))
    }

    @Test fun processedPageIsSafeAndOrdered() {
        val src = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" lang="tr"><head><link rel="stylesheet" href="../css/a.css"/></head>
            <body onload="x()"><script>alert(1)</script><a id="bos"/><p style="color:red" onclick="x()">Merhaba kütüphanecilik &amp; dünya</p></body></html>""".toByteArray()
        val on = HtmlProcessor.process(src, true, "t/c.xhtml", HtmlProcessor.Options(userCss = "U{}", hyphenate = true))
        assertFalse(on.contains("alert(1)")); assertFalse(on.contains("onclick")); assertFalse(on.contains("onload"))
        assertTrue(on.contains("<a id=\"bos\"></a>"))
        assertTrue(on.indexOf("a.css") < on.indexOf("mr-user"))
        assertTrue(on.contains("­")); assertTrue(on.contains("&amp; dün\u00ADya"))
        val bookFirst = HtmlProcessor.process(src, true, "t/c.xhtml", HtmlProcessor.Options(overrideBook = false))
        assertTrue(bookFirst.indexOf("a.css") > bookFirst.indexOf("mr-user"))
        val off = HtmlProcessor.process(src, true, "t/c.xhtml", HtmlProcessor.Options(useBookCss = false))
        assertFalse(off.contains("a.css")); assertFalse(off.contains("color:red"))
    }

    @Test fun searchPositionsAndTurkishFolding() = EpubBook.open(sample("test-epub3.epub")).use { b ->
        val index = TextIndex.build(b)
        val hits = index.search("SÜLEYMANİYE")
        assertEquals(1, hits.size)
        assertEquals("Süleymaniye", index.texts[hits[0].chapter].substring(hits[0].start, hits[0].end))
        val (c, o) = index.locate(index.progress(hits[0].chapter, hits[0].start))
        assertEquals(hits[0].chapter, c); assertTrue(kotlin.math.abs(o - hits[0].start) <= 1)
    }

    @Test fun settingsRoundTripAndCss() {
        val cfg = ReadingConfig(
            ReaderSettings(marginLeft = 40, theme = Theme.SEPIA, align = Align.CENTER, lineSpacing = 2f),
            TextStyles().with(StyleType.VERSE, TextStyle(color = "#ff0000", size = 140)),
        )
        assertEquals(cfg, readingConfig(cfg.toJson()))
        assertNull(readingConfig("{bozuk"))
        val css = Css.user(cfg.reader, cfg.styles)
        assertTrue(css.contains("--mr-ml:40px")); assertTrue(css.contains("line-height:2.0")); assertTrue(css.contains(Palette.SEPIA.background))
        assertEquals(1, Regex("data-mr~=\"verse\"").findAll(css).count())
        assertFalse(css.contains("data-mr~=\"stanza\""))
    }

    @Test fun turkishHyphenation() {
        fun h(w: String) = Hyphenator.word(w).replace('­', '-')
        assertEquals("İs-tan-bul", h("İstanbul"))
        assertEquals("kü-tüp-ha-ne", h("kütüphane"))
        assertEquals("Türk-çe", h("Türkçe"))
        assertEquals("ara-ba", h("araba"))
        assertEquals("su", h("su"))
    }
}
