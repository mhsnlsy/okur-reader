package app.okur.engine

import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

/**
 * DRM free Mobipocket reader written for this app: PalmDB container, PalmDOC and HUFF/CDIC
 * decompression, EXTH metadata, NCX index, MOBI 6 markup and KF8 (skeleton/fragment) markup.
 */
class MobiBook private constructor(private val data: ByteArray) : ReflowBook {
    override lateinit var meta: BookMeta
        private set
    override var chapters: List<String> = emptyList()
        private set
    override var toc: List<TocEntry> = emptyList()
        private set
    override var coverPath: String? = null
        private set
    override var xhtml = false
        private set

    private val files = LinkedHashMap<String, ByteArray>()
    private val mimes = HashMap<String, String>()
    private var records = IntArray(0)
    private lateinit var charset: Charset
    private var firstImage = -1

    override fun read(path: String) = files[path]
    override fun mime(path: String) = mimes[path] ?: Mime.of(path)
    override fun close() = files.clear()

    private fun record(i: Int): ByteArray {
        require(i >= 0 && i < records.size - 1) { tr("kayıt yok: $i", "no record: $i", "falta el registro $i") }
        return data.copyOfRange(records[i], records[i + 1])
    }

    private fun load() {
        require(data.size > 80) { tr("dosya çok kısa", "the file is too short", "el archivo es demasiado corto") }
        val type = String(data, 60, 8, Charsets.ISO_8859_1)
        require(type == "BOOKMOBI" || type == "TEXtREAd") { tr("MOBI imzası yok", "no MOBI signature", "falta la firma MOBI") }
        val n = u16(data, 76)
        require(n > 0 && 78 + n * 8 <= data.size) { tr("kayıt tablosu bozuk", "damaged record table", "tabla de registros dañada") }
        records = IntArray(n + 1) { if (it < n) u32(data, 78 + it * 8).toInt() else data.size }
        for (i in 0 until n) require(records[i] in 0..records[i + 1]) { tr("kayıt tablosu bozuk", "damaged record table", "tabla de registros dañada") }

        val r0 = record(0)
        val compression = u16(r0, 0)
        val textLength = u32(r0, 4).toInt()
        val textRecords = u16(r0, 8)
        if (u16(r0, 12) != 0) throw DrmException()
        val isMobi = r0.size > 24 && String(r0, 16, 4) == "MOBI"
        val headerLen = if (isMobi) u32(r0, 20).toInt() else 0
        fun field(off: Int): Long = if (off + 4 <= r0.size && off < 16 + headerLen) u32(r0, off) else NONE
        val encoding = if (isMobi) u32(r0, 28).toInt() else 1252
        charset = if (encoding == 65001) Charsets.UTF_8 else Charset.forName("windows-1252")
        val version = if (isMobi) field(36).toInt() else 1

        val exth = HashMap<Int, MutableList<ByteArray>>()
        if (isMobi && field(128) != NONE && field(128) and 0x40 != 0L) {
            var p = 16 + headerLen
            if (p + 12 <= r0.size && String(r0, p, 4) == "EXTH") {
                val count = u32(r0, p + 8).toInt()
                p += 12
                for (k in 0 until count) {
                    if (p + 8 > r0.size) break
                    val t = u32(r0, p).toInt()
                    val len = u32(r0, p + 4).toInt()
                    if (len < 8 || p + len > r0.size) break
                    exth.getOrPut(t) { ArrayList() }.add(r0.copyOfRange(p + 8, p + len))
                    p += len
                }
            }
        }
        fun str(t: Int) = exth[t]?.firstOrNull()?.toString(charset)?.trim().orEmpty()

        var title = str(503)
        if (title.isEmpty() && isMobi) {
            val off = field(84).toInt(); val len = field(88).toInt()
            if (off > 0 && len > 0 && off + len <= r0.size) title = String(r0, off, len, charset)
        }
        if (title.isEmpty()) title = String(data, 0, 32, Charsets.ISO_8859_1).trimEnd('\u0000').replace('_', ' ')
        meta = BookMeta(
            title = title,
            author = exth[100]?.joinToString(", ") { it.toString(charset).trim() }.orEmpty(),
            language = str(524),
            publisher = str(101),
            description = Jsoup.parse(str(103)).text(),
            date = str(106),
            identifier = str(104),
            subjects = exth[105]?.map { it.toString(charset) }.orEmpty(),
            rights = str(109),
            format = if (version >= 8) "MOBI (KF8)" else "MOBI",
        )

        // ---- text ----
        val trailing = if (headerLen >= 0xE4 && r0.size >= 244 && version >= 5) u16(r0, 242) else 0
        val huff = if (compression == 17480) Huff(field(112).toInt(), field(116).toInt()) else null
        require(compression == 1 || compression == 2 || huff != null) { tr("desteklenmeyen sıkıştırma $compression", "unsupported compression $compression", "compresión no compatible $compression") }
        val out = ByteArrayOutputStream(textLength.coerceIn(1024, 1 shl 26))
        for (i in 1..textRecords) {
            var rec = record(i)
            rec = rec.copyOf(rec.size - trailingSize(rec, trailing))
            out.write(
                when (compression) {
                    1 -> rec
                    2 -> palmDoc(rec)
                    else -> huff!!.unpack(rec)
                }
            )
            require(out.size() <= MAX_TEXT) { tr("metin çok büyük", "the text is too large", "el texto es demasiado grande") }
        }
        var raw = out.toByteArray()
        if (textLength in 1 until raw.size) raw = raw.copyOf(textLength)

        firstImage = if (isMobi) field(108).toInt() else -1
        val ncxIndex = if (headerLen >= 0xE8 && field(244) != NONE) field(244).toInt() else -1
        val cover = exth[201]?.firstOrNull()?.let { u32(it, 0).toInt() } ?: -1
        if (cover >= 0 && firstImage > 0) image(firstImage + cover)?.let { coverPath = it }

        if (version >= 8) loadKf8(raw, r0, ncxIndex) else loadMobi6(raw, ncxIndex)
        require(chapters.isNotEmpty()) { tr("metin bulunamadı", "no text found", "no se encontró texto") }
    }

    /** Registers the image stored in record [rec] and returns its virtual path. */
    private fun image(rec: Int): String? {
        if (rec < 0 || rec >= records.size - 1) return null
        val b = record(rec)
        if (b.size < 8) return null
        val (ext, mime) = when {
            b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg" to "image/jpeg"
            b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png" to "image/png"
            b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() -> "gif" to "image/gif"
            b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte() -> "bmp" to "image/bmp"
            else -> return null
        }
        val path = "img/$rec.$ext"
        files[path] = b
        mimes[path] = mime
        return path
    }

    // ---------------- MOBI 6 ----------------

    private fun loadMobi6(raw: ByteArray, ncxIndex: Int) {
        val ascii = String(raw, Charsets.ISO_8859_1) // 1 char == 1 byte, so indices are file positions
        val ncx = if (ncxIndex >= 0) runCatching { index(ncxIndex) }.getOrNull() else null
        val targets = sortedSetOf<Int>()
        Regex("filepos=[\"']?0*(\\d+)", RegexOption.IGNORE_CASE).findAll(ascii).forEach { m ->
            m.groupValues[1].toIntOrNull()?.let { if (it < raw.size) targets.add(it) }
        }
        ncx?.entries?.forEach { e -> e.tags[1]?.firstOrNull()?.let { if (it < raw.size) targets.add(it.toInt()) } }

        // Insert anchors at the referenced byte positions, never inside a tag or a UTF-8 sequence.
        val out = ByteArrayOutputStream(raw.size + targets.size * 24)
        var last = 0
        for (t in targets) {
            var p = t
            val lt = ascii.lastIndexOf('<', (p - 1).coerceAtLeast(0))
            val gt = ascii.lastIndexOf('>', (p - 1).coerceAtLeast(0))
            if (p > 0 && lt > gt) p = lt
            while (charset == Charsets.UTF_8 && p in 1 until raw.size && raw[p].toInt() and 0xC0 == 0x80) p--
            p = p.coerceAtLeast(last)
            out.write(raw, last, p - last)
            out.write("<a id=\"fp$t\"></a>".toByteArray())
            last = p
        }
        out.write(raw, last, raw.size - last)
        var html = String(out.toByteArray(), charset).replace("\u0000", "")
        html = html.replace(Regex("filepos=[\"']?0*(\\d+)[\"']?", RegexOption.IGNORE_CASE)) { "href=\"#fp${it.groupValues[1]}\"" }

        val body = html.substringAfter("<body", html).let { if (it === html) it else it.substringAfter('>') }
            .substringBeforeLast("</body>")
        var parts = body.split(Regex("<\\s*mbp:pagebreak[^>]*>", RegexOption.IGNORE_CASE))
            .filter { it.contains("<img", true) || it.replace(Regex("<[^>]*>"), "").isNotBlank() }
        if (parts.isEmpty()) parts = listOf(body)
        parts = parts.flatMap(::splitLarge)

        val names = parts.indices.map { "c%04d.html".format(it) }
        val anchorFile = HashMap<String, String>()
        parts.forEachIndexed { i, part ->
            Regex("<a id=\"(fp\\d+)\"></a>").findAll(part).forEach { anchorFile[it.groupValues[1]] = names[i] }
        }
        val headings = ArrayList<TocEntry>()
        parts.forEachIndexed { i, part ->
            val doc = Jsoup.parseBodyFragment(part)
            doc.select("a[href^=#fp]").forEach { a ->
                val id = a.attr("href").drop(1)
                anchorFile[id]?.let { a.attr("href", "$it#$id") }
            }
            doc.select("img[recindex]").forEach { img ->
                val idx = img.attr("recindex").toIntOrNull()
                val path = if (idx != null && firstImage > 0) image(firstImage + idx - 1) else null
                if (path != null) img.attr("src", path) else img.remove()
                img.removeAttr("recindex")
            }
            // Mobipocket uses width = first line indent and height = space before.
            doc.select("p[width], p[height], div[width], div[height]").forEach { p ->
                val style = StringBuilder(p.attr("style"))
                if (p.hasAttr("width")) style.append(";text-indent:${css(p.attr("width"))}")
                if (p.hasAttr("height")) style.append(";margin-top:${css(p.attr("height"))}")
                p.attr("style", style.toString().trim(';'))
                p.removeAttr("width").removeAttr("height")
            }
            doc.select("h1, h2, h3").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headings += TocEntry(it, names[i]) }
            doc.outputSettings().prettyPrint(false)
            files[names[i]] = "<html><head><meta charset=\"utf-8\"></head><body>${doc.body().html()}</body></html>".toByteArray()
        }
        chapters = names

        var entries = ncx?.let { idx ->
            idx.entries.mapNotNull { e ->
                val pos = e.tags[1]?.firstOrNull() ?: return@mapNotNull null
                val file = anchorFile["fp$pos"] ?: return@mapNotNull null
                val label = e.tags[3]?.firstOrNull()?.let { idx.string(it) }.orEmpty()
                TocEntry(label.ifBlank { tr("Bölüm", "Chapter", "Capítulo") }, "$file#fp$pos", e.tags[4]?.firstOrNull()?.toInt() ?: 0)
            }
        }.orEmpty()
        if (entries.isEmpty()) entries = headings
        if (entries.isEmpty()) entries = names.mapIndexed { i, f -> TocEntry(tr("Bölüm ${i + 1}", "Chapter ${i + 1}", "Capítulo ${i + 1}"), f) }
        toc = entries
    }

    private fun css(v: String) = if (v.lastOrNull()?.isDigit() == true) "${v}px" else v

    /** Very long sections (books without page breaks) are cut at paragraph ends so they render quickly. */
    private fun splitLarge(part: String): List<String> {
        if (part.length <= CHUNK * 2) return listOf(part)
        val out = ArrayList<String>()
        var from = 0
        while (part.length - from > CHUNK * 2) {
            var cut = part.indexOf("</p>", from + CHUNK)
            if (cut < 0) break
            cut += 4
            out += part.substring(from, cut)
            from = cut
        }
        out += part.substring(from)
        return out
    }

    // ---------------- KF8 ----------------

    private fun loadKf8(raw: ByteArray, r0: ByteArray, ncxIndex: Int) {
        xhtml = true
        val fragIdx = u32(r0, 248).toInt()
        val skelIdx = u32(r0, 252).toInt()
        val flows = ArrayList<ByteArray>()
        val fdst = u32(r0, 192)
        if (fdst != NONE) {
            val f = record(fdst.toInt())
            if (f.size >= 12 && String(f, 0, 4) == "FDST") {
                val count = u32(f, 8).toInt()
                for (i in 0 until count) {
                    val s = u32(f, 12 + i * 8).toInt(); val e = u32(f, 16 + i * 8).toInt()
                    flows += raw.copyOfRange(s.coerceIn(0, raw.size), e.coerceIn(0, raw.size))
                }
            }
        }
        if (flows.isEmpty()) flows += raw
        val text = flows[0]
        val skels = index(skelIdx).entries
        val frags = index(fragIdx).entries

        class Frag(val insert: Int, val file: Int, val start: Int, val length: Int)
        val fragList = ArrayList<Frag>()
        val names = ArrayList<String>()
        val docs = ArrayList<String>()
        var next = 0
        skels.forEachIndexed { n, skel ->
            val count = skel.tags[1]!![0].toInt()
            val start = skel.tags[6]!![0].toInt()
            val length = skel.tags[6]!![1].toInt()
            var doc = text.copyOfRange(start, start + length)
            var base = start + length
            for (k in 0 until count) {
                val f = frags[next++]
                val insert = f.label.toInt()
                val len = f.tags[6]!![1].toInt()
                val at = (insert - start).coerceIn(0, doc.size)
                val piece = text.copyOfRange(base, base + len)
                doc = doc.copyOfRange(0, at) + piece + doc.copyOfRange(at, doc.size)
                base += len
                fragList += Frag(insert, n, at, len)
            }
            names += "c%04d.html".format(n)
            docs += String(doc, charset)
        }

        /** kindle:pos:fid:FFFF:off:OOOO -> "file#id" */
        fun target(fid: Int, off: Int): String {
            val f = fragList.getOrNull(fid) ?: return names.first()
            val bytes = docs[f.file].toByteArray(charset)
            val pos = (f.start + off).coerceIn(0, bytes.size)
            var from = pos
            // nearest id at or before the position (also accept the tag that starts there)
            val end = bytes.indexOfByte('>', pos).let { if (it < 0) pos else it + 1 }
            val head = String(bytes, 0, end, charset)
            val id = Regex("\\sid=\"([^\"]+)\"").findAll(head).lastOrNull()?.groupValues?.get(1)
            from = 0
            return if (id == null || pos <= from) names[f.file] else "${names[f.file]}#$id"
        }

        val posLink = Regex("kindle:pos:fid:([0-9A-V]+):off:([0-9A-V]+)")
        val embed = Regex("kindle:embed:([0-9A-V]+)(\\?mime=[^\"')]*)?")
        val flow = Regex("kindle:flow:([0-9A-V]+)(\\?mime=[^\"')]*)?")
        fun embedPath(m: MatchResult): String = image(firstImage + m.groupValues[1].toInt(32) - 1) ?: "missing"
        for (i in 1 until flows.size) {
            val s = String(flows[i], charset).replace(embed) { embedPath(it) }
            files["flow$i.css"] = s.toByteArray()
            mimes["flow$i.css"] = "text/css"
        }
        docs.forEachIndexed { i, d ->
            val s = d.replace(posLink) { target(it.groupValues[1].toInt(32), it.groupValues[2].toInt(32)) }
                .replace(embed) { embedPath(it) }
                .replace(flow) { "flow${it.groupValues[1].toInt(32)}.css" }
            files[names[i]] = s.toByteArray()
        }
        chapters = names

        val ncx = if (ncxIndex >= 0) runCatching { index(ncxIndex) }.getOrNull() else null
        var entries = ncx?.let { idx ->
            idx.entries.mapNotNull { e ->
                val pos = e.tags[6] ?: return@mapNotNull null
                val label = e.tags[3]?.firstOrNull()?.let { idx.string(it) }.orEmpty()
                TocEntry(label.ifBlank { tr("Bölüm", "Chapter", "Capítulo") }, target(pos[0].toInt(), pos.getOrElse(1) { 0L }.toInt()), e.tags[4]?.firstOrNull()?.toInt() ?: 0)
            }
        }.orEmpty()
        if (entries.isEmpty()) entries = names.mapIndexed { i, f -> TocEntry(tr("Bölüm ${i + 1}", "Chapter ${i + 1}", "Capítulo ${i + 1}"), f) }
        toc = entries
    }

    private fun ByteArray.indexOfByte(c: Char, from: Int): Int {
        for (i in from until size) if (this[i] == c.code.toByte()) return i
        return -1
    }

    // ---------------- INDX ----------------

    private class Entry(val label: String, val tags: Map<Int, List<Long>>)
    private inner class Index(val entries: List<Entry>, private val strings: List<ByteArray>) {
        fun string(offset: Long): String {
            val rec = strings.getOrNull((offset shr 16).toInt()) ?: return ""
            var p = (offset and 0xFFFF).toInt()
            val (len, used) = varint(rec, p)
            p += used
            return String(rec, p, len.toInt().coerceIn(0, rec.size - p), charset)
        }
    }

    private fun index(first: Int): Index {
        val main = record(first)
        require(String(main, 0, 4) == "INDX")
        val headerLen = u32(main, 4).toInt()
        val count = u32(main, 24).toInt()
        val cncxCount = u32(main, 52).toInt()
        require(String(main, headerLen, 4) == "TAGX")
        val tagxLen = u32(main, headerLen + 4).toInt()
        val controlBytes = u32(main, headerLen + 8).toInt()
        val table = (headerLen + 12 until headerLen + tagxLen step 4).map {
            IntArray(4) { k -> main[it + k].toInt() and 0xFF }
        }
        val entries = ArrayList<Entry>()
        for (r in 1..count) {
            val rec = record(first + r)
            val idxt = u32(rec, 20).toInt()
            val n = u32(rec, 24).toInt()
            val offsets = IntArray(n + 1) { if (it < n) u16(rec, idxt + 4 + it * 2) else idxt }
            for (i in 0 until n) {
                val start = offsets[i]
                val labelLen = rec[start].toInt() and 0xFF
                val label = String(rec, start + 1, labelLen, Charsets.ISO_8859_1)
                var control = start + 1 + labelLen
                var p = control + controlBytes
                // TAGX decoding
                class Pending(val tag: Int, val count: Long?, val bytes: Long?, val per: Int)
                val pending = ArrayList<Pending>()
                for (t in table) {
                    val (tag, per, mask, end) = t
                    if (end == 1) { control++; continue }
                    var value = (rec[control].toInt() and 0xFF) and mask
                    if (value == 0) continue
                    if (value == mask && Integer.bitCount(mask) > 1) {
                        val (v, used) = varint(rec, p); p += used
                        pending += Pending(tag, null, v, per)
                    } else {
                        var m = mask
                        while (m and 1 == 0) { m = m shr 1; value = value shr 1 }
                        pending += Pending(tag, value.toLong(), null, per)
                    }
                }
                val tags = HashMap<Int, List<Long>>()
                for (x in pending) {
                    val values = ArrayList<Long>()
                    if (x.count != null) {
                        for (k in 0 until x.count * x.per) { val (v, used) = varint(rec, p); p += used; values += v }
                    } else {
                        var consumed = 0L
                        while (consumed < x.bytes!!) { val (v, used) = varint(rec, p); p += used; consumed += used; values += v }
                    }
                    tags[x.tag] = values
                }
                entries += Entry(label, tags)
            }
        }
        val strings = (0 until cncxCount).map { record(first + count + 1 + it) }
        return Index(entries, strings)
    }

    // ---------------- decompression ----------------

    private inner class Huff(first: Int, count: Int) {
        private val codeLen = IntArray(256)
        private val term = BooleanArray(256)
        private val maxTop = LongArray(256)
        private val minCode = LongArray(33)
        private val maxCode = LongArray(33)
        private val dict = ArrayList<ByteArray>()
        private val expanded = ArrayList<Boolean>()

        init {
            val h = record(first)
            require(String(h, 0, 4) == "HUFF")
            val o1 = u32(h, 8).toInt(); val o2 = u32(h, 12).toInt()
            for (i in 0 until 256) {
                val v = u32(h, o1 + i * 4)
                val len = (v and 0x1F).toInt()
                codeLen[i] = len
                term[i] = v and 0x80 != 0L
                maxTop[i] = (((v ushr 8) + 1) shl (32 - len)) - 1
            }
            for (len in 1..32) {
                minCode[len] = u32(h, o2 + (len - 1) * 8) shl (32 - len)
                maxCode[len] = ((u32(h, o2 + (len - 1) * 8 + 4) + 1) shl (32 - len)) - 1
            }
            for (r in 1 until count) {
                val c = record(first + r)
                require(String(c, 0, 4) == "CDIC")
                val phrases = u32(c, 8).toInt()
                val bits = u32(c, 12).toInt()
                val n = minOf(1 shl bits, phrases - dict.size)
                for (i in 0 until n) {
                    val off = u16(c, 16 + i * 2)
                    val blen = u16(c, 16 + off)
                    dict += c.copyOfRange(18 + off, 18 + off + (blen and 0x7FFF))
                    expanded += blen and 0x8000 != 0
                }
            }
        }

        fun unpack(src: ByteArray, depth: Int = 0): ByteArray {
            require(depth < 32) { tr("bozuk sözlük", "damaged dictionary", "diccionario dañado") }
            var bitsLeft = src.size * 8L
            val buf = src.copyOf(src.size + 8)
            var pos = 0
            fun window(): Long { var x = 0L; for (i in 0 until 8) x = (x shl 8) or (buf[pos + i].toLong() and 0xFF); return x }
            var x = window()
            var n = 32
            val out = ByteArrayOutputStream()
            while (true) {
                if (n <= 0) { pos += 4; x = window(); n += 32 }
                val code = (x ushr n) and 0xFFFFFFFFL
                val top = (code ushr 24).toInt()
                var len = codeLen[top]
                require(len != 0) { "bozuk Huffman tablosu" }
                var max = maxTop[top]
                if (!term[top]) {
                    while (code < minCode[len]) len++
                    max = maxCode[len]
                }
                n -= len
                bitsLeft -= len
                if (bitsLeft < 0) break
                val r = ((max - code) ushr (32 - len)).toInt()
                if (!expanded[r]) {
                    val e = unpack(dict[r], depth + 1)
                    dict[r] = e
                    expanded[r] = true
                }
                out.write(dict[r])
                require(out.size() < 1 shl 22) { tr("bozuk kayıt", "damaged record", "registro dañado") }
            }
            return out.toByteArray()
        }
    }

    companion object {
        private const val NONE = 0xFFFFFFFFL
        private const val MAX_TEXT = 48 * 1024 * 1024
        private const val CHUNK = 60_000
        private const val MAX_FILE = 150L * 1024 * 1024

        private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

        /** Big endian base-128 integer terminated by a set high bit: value to bytes used. */
        private fun varint(b: ByteArray, off: Int): Pair<Long, Int> {
            var v = 0L
            var i = off
            while (i < b.size) {
                val c = b[i++].toInt()
                v = (v shl 7) or (c and 0x7F).toLong()
                if (c and 0x80 != 0) break
            }
            return v to (i - off)
        }

        private fun trailingSize(data: ByteArray, flags: Int): Int {
            var size = data.size
            var f = flags shr 1
            while (f != 0) {
                if (f and 1 != 0 && size > 0) {
                    var bit = 0; var result = 0; var p = size
                    while (p > 0) {
                        val v = data[--p].toInt()
                        result = result or ((v and 0x7F) shl bit)
                        bit += 7
                        if (v and 0x80 != 0 || bit >= 28) break
                    }
                    size -= result.coerceIn(0, size)
                }
                f = f shr 1
            }
            if (flags and 1 != 0 && size > 0) size -= ((data[size - 1].toInt() and 3) + 1).coerceAtMost(size)
            return data.size - size
        }

        internal fun palmDoc(src: ByteArray): ByteArray {
            var out = ByteArray(8192)
            var n = 0
            var i = 0
            fun put(b: Byte) { if (n == out.size) out = out.copyOf(n * 2); out[n++] = b }
            while (i < src.size) {
                val c = src[i++].toInt() and 0xFF
                when {
                    c in 1..8 -> repeat(c) { if (i < src.size) put(src[i++]) }
                    c < 0x80 -> put(c.toByte())
                    c >= 0xC0 -> { put(' '.code.toByte()); put((c xor 0x80).toByte()) }
                    else -> if (i < src.size) {
                        val pair = (c shl 8) or (src[i++].toInt() and 0xFF)
                        val dist = (pair shr 3) and 0x7FF
                        val len = (pair and 7) + 3
                        if (dist in 1..n) repeat(len) { put(out[n - dist]) }
                    }
                }
            }
            return out.copyOf(n)
        }

        fun open(file: File): MobiBook {
            if (file.length() > MAX_FILE) throw BadBookException(tr("MOBI dosyası çok büyük", "The MOBI file is too large", "El archivo MOBI es demasiado grande"))
            return try {
                MobiBook(file.readBytes()).also { it.load() }
            } catch (e: DrmException) {
                throw e
            } catch (e: Exception) {
                throw BadBookException(tr("MOBI dosyası bozuk veya desteklenmiyor: ${e.message}", "The MOBI file is damaged or not supported: ${e.message}", "El archivo MOBI está dañado o no es compatible: ${e.message}"), e)
            }
        }
    }
}
