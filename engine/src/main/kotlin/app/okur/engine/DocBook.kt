package app.okur.engine

import java.io.File
import java.nio.charset.Charset

/**
 * Binary Word documents (.doc, Word 97-2003 and Word 6/95): OLE2 container, piece table text, headings from the paragraph styles,
 * hyperlink fields and simple tables. No fonts, character formatting or pictures.
 */
object DocBook {
    private const val NONE = 0xFFFFFFFAL

    private fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
    private fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = (u8(b, o).toLong()) or (u8(b, o + 1).toLong() shl 8) or (u8(b, o + 2).toLong() shl 16) or (u8(b, o + 3).toLong() shl 24)

    /** OLE2 compound file. */
    class Cfb(private val buf: ByteArray) {
        private class Entry(val name: String, val type: Int, val start: Long, val size: Long)
        private val ss: Int
        private val mss: Int
        private val cutoff: Long
        private val fat = ArrayList<Long>()
        private val entries = ArrayList<Entry>()
        private var mini = ByteArray(0)
        private val miniFat = ArrayList<Long>()

        init {
            if (buf.size < 512 || u32(buf, 0) != 0xE011CFD0L || u32(buf, 4) != 0xE11AB1A1L) throw BadBookException(tr("Geçerli bir Word belgesi değil", "Not a valid Word document", "No es un documento de Word válido"))
            ss = 1 shl u16(buf, 0x1E)
            mss = 1 shl u16(buf, 0x20)
            if (ss != 512 && ss != 4096) throw BadBookException(tr("Word belgesi bozuk", "The Word document is damaged", "El documento de Word está dañado"))
            cutoff = u32(buf, 0x38)
            val dirStart = u32(buf, 0x30)
            val miniStart = u32(buf, 0x3C)
            var difat = u32(buf, 0x44)
            val nDifat = u32(buf, 0x48)
            val fatSectors = ArrayList<Long>()
            for (i in 0 until 109) { val s = u32(buf, 0x4C + i * 4); if (s < NONE) fatSectors.add(s) }
            var k = 0L
            while (k < nDifat && difat < NONE) {
                val off = off(difat)
                val per = ss / 4 - 1
                for (i in 0 until per) { if (off + i * 4 + 4 > buf.size) break; val s = u32(buf, off + i * 4); if (s < NONE) fatSectors.add(s) }
                difat = if (off + per * 4 + 4 <= buf.size) u32(buf, off + per * 4) else 0xFFFFFFFEL
                k++
            }
            for (s in fatSectors) {
                val o = off(s)
                if (o + ss > buf.size) continue
                for (i in 0 until ss / 4) fat.add(u32(buf, o + i * 4))
            }
            val dir = chain(dirStart)
            var o = 0
            while (o + 128 <= dir.size) {
                val nameLen = u16(dir, o + 64)
                val type = u8(dir, o + 66)
                if (type != 0) {
                    val name = String(dir, o, maxOf(0, minOf(nameLen - 2, 62)), Charsets.UTF_16LE)
                    entries.add(Entry(name, type, u32(dir, o + 116), u32(dir, o + 120)))
                }
                o += 128
            }
            entries.firstOrNull { it.type == 5 }?.let { root ->
                mini = chain(root.start).let { it.copyOf(minOf(it.size.toLong(), root.size).toInt()) }
                val mf = chain(miniStart)
                var i = 0
                while (i + 4 <= mf.size) { miniFat.add(u32(mf, i)); i += 4 }
            }
        }

        private fun off(sector: Long): Int = ((sector + 1) * ss).toInt()

        private fun chain(start: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var n = 0
            while (s < NONE && n < fat.size + 2) {
                val o = off(s)
                if (o >= buf.size || o < 0) break
                out.write(buf, o, minOf(ss, buf.size - o))
                s = fat.getOrNull(s.toInt()) ?: 0xFFFFFFFEL
                n++
            }
            return out.toByteArray()
        }

        private fun miniChain(start: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var n = 0
            while (s < NONE && n < miniFat.size + 2) {
                val o = (s * mss).toInt()
                if (o >= mini.size || o < 0) break
                out.write(mini, o, minOf(mss, mini.size - o))
                s = miniFat.getOrNull(s.toInt()) ?: 0xFFFFFFFEL
                n++
            }
            return out.toByteArray()
        }

        fun stream(name: String): ByteArray? {
            val e = entries.firstOrNull { it.type == 2 && it.name == name } ?: return null
            val data = if (e.size < cutoff) miniChain(e.start) else chain(e.start)
            return data.copyOf(minOf(data.size.toLong(), e.size).toInt())
        }
    }

    private fun charsetOf(cp: Int): Charset = try { Charset.forName(if (cp == 65001) "UTF-8" else "windows-$cp") } catch (e: Exception) { Charsets.ISO_8859_1 }

    private fun summary(cfb: Cfb): Map<String, String> {
        val out = HashMap<String, String>()
        val s = cfb.stream("\u0005SummaryInformation") ?: return out
        if (s.size < 48) return out
        try {
            val off = u32(s, 44).toInt()
            val count = u32(s, off + 4).toInt()
            val props = HashMap<Long, Int>()
            for (i in 0 until minOf(count, 64)) props[u32(s, off + 8 + i * 8)] = off + u32(s, off + 12 + i * 8).toInt()
            var cp = 1252
            props[1L]?.let { cp = u16(s, it + 4).let { v -> if (v == 0) 1252 else v } }
            fun str(pid: Long): String {
                val o = props[pid] ?: return ""
                val type = u16(s, o)
                val len = u32(s, o + 4).toInt()
                if (type == 0x1E) {
                    var end = o + 8 + len
                    if (end > s.size) end = s.size
                    var z = o + 8
                    while (z < end && s[z].toInt() != 0) z++
                    return String(s, o + 8, z - (o + 8), charsetOf(cp)).trim()
                }
                if (type == 0x1F) return String(s, o + 8, minOf(len * 2, s.size - o - 8), Charsets.UTF_16LE).substringBefore('\u0000').trim()
                return ""
            }
            out["title"] = str(2); out["author"] = str(4); out["description"] = str(6); out["keywords"] = str(5)
        } catch (e: Exception) { /* metadata is optional */ }
        return out
    }

    private class Piece(val cpStart: Int, val cpEnd: Int, val byte: Int, val compressed: Boolean)

    private fun readClx(table: ByteArray, fcClx: Int, lcbClx: Int): List<Piece> {
        var p = fcClx
        val end = minOf(fcClx + lcbClx, table.size)
        while (p < end && u8(table, p) == 1) p += 3 + u16(table, p + 1)
        if (p >= end || u8(table, p) != 2) throw BadBookException(tr("Word belgesinin metin tablosu okunamadı", "The Word document's text table couldn't be read", "No se pudo leer la tabla de texto del documento de Word"))
        val lcb = u32(table, p + 1).toInt()
        val n = (lcb - 4) / 12
        val base = p + 5
        val pieces = ArrayList<Piece>()
        for (i in 0 until n) {
            val cpStart = u32(table, base + i * 4).toInt()
            val cpEnd = u32(table, base + (i + 1) * 4).toInt()
            val pcd = base + (n + 1) * 4 + i * 8
            val fc = u32(table, pcd + 2)
            val compressed = (fc and 0x40000000L) != 0L
            pieces.add(Piece(cpStart, cpEnd, (if (compressed) (fc and 0x3FFFFFFFL) shr 1 else fc).toInt(), compressed))
        }
        return pieces
    }

    private fun pieceText(word: ByteArray, pieces: List<Piece>, ccp: Int): String {
        val sb = StringBuilder()
        val cp1252 = charsetOf(1252)
        for (p in pieces) {
            if (p.cpStart >= ccp) break
            val len = minOf(p.cpEnd, ccp) - p.cpStart
            if (len <= 0) continue
            if (p.compressed) { if (p.byte + len <= word.size) sb.append(String(word, p.byte, len, cp1252)) }
            else if (p.byte + len * 2 <= word.size) sb.append(String(word, p.byte, len * 2, Charsets.UTF_16LE))
        }
        return sb.toString()
    }

    private fun styleLevels(table: ByteArray, fc: Int, lcb: Int): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        try {
            if (lcb == 0) return map
            var p = fc
            val cbStshi = u16(table, p)
            val cstd = u16(table, p + 2)
            val cbBase = u16(table, p + 4)
            p += 2 + cbStshi
            val end = minOf(fc + lcb, table.size)
            val re = Regex("^(?:heading|ba[sş]l[ıi]k|überschrift|titre)\\s*(\\d)$")
            for (i in 0 until cstd) {
                if (p + 2 > end) break
                val cb = u16(table, p)
                p += 2
                if (cb >= 2) {
                    val sti = u16(table, p) and 0x0FFF
                    if (sti in 1..9) map[i] = sti
                    else if (sti == 62) map[i] = 1
                    else if (cb > cbBase + 2) {
                        val n = u16(table, p + cbBase)
                        if (n < 64 && p + cbBase + 2 + n * 2 <= end) {
                            val name = String(table, p + cbBase + 2, n * 2, Charsets.UTF_16LE).lowercase()
                            re.find(name)?.let { map[i] = it.groupValues[1].toInt() }
                        }
                    }
                }
                p += cb
            }
        } catch (e: Exception) { /* headings are optional */ }
        return map
    }

    private class PapRun(val fc: Long, val istd: Int)

    private fun paragraphStyles(word: ByteArray, table: ByteArray, fc: Int, lcb: Int): List<PapRun> {
        val runs = ArrayList<PapRun>()
        try {
            if (lcb == 0) return runs
            val n = (lcb - 4) / 8
            for (i in 0 until n) {
                val pn = (u32(table, fc + (n + 1) * 4 + i * 4) and 0x3FFFFF).toInt()
                val page = pn * 512
                if (page + 512 > word.size) continue
                val crun = u8(word, page + 511)
                for (r in 0 until crun) {
                    val start = u32(word, page + r * 4)
                    val bx = u8(word, page + (crun + 1) * 4 + r * 13)
                    if (bx == 0) { runs.add(PapRun(start, 0)); continue }
                    val o = page + bx * 2
                    var cb = u8(word, o)
                    val istdOff: Int
                    if (cb == 0) { cb = u8(word, o + 1); istdOff = o + 2 } else istdOff = o + 1
                    runs.add(PapRun(start, if (cb != 0) u16(word, istdOff) else 0))
                }
            }
            runs.sortBy { it.fc }
        } catch (e: Exception) { /* headings are optional */ }
        return runs
    }

    private class Fld(var phase: Int = 0, val instr: StringBuilder = StringBuilder(), var href: String = "")
    private class Tbl { val rows = ArrayList<List<String>>(); var cells = ArrayList<String>(); val paras = ArrayList<String>(); var open = true }

    private fun convertText(text: String, levelAt: (Int) -> Int): List<Synth.Block> {
        val blocks = ArrayList<Synth.Block>()
        var runs = ArrayList<Synth.Run>()
        var paraStart = 0
        var tbl: Tbl? = null
        var lastWasCellEnd = false
        val fields = ArrayList<Fld>()
        val linkRe = Regex("HYPERLINK\\s+(?:\\\\[a-z]\\s+)*\"([^\"]+)\"", RegexOption.IGNORE_CASE)

        fun flushTable() {
            val t = tbl ?: return
            if (t.cells.isNotEmpty()) { t.rows.add(t.cells); t.cells = ArrayList() }
            if (t.rows.isNotEmpty()) {
                blocks.add(Synth.Block("<table>" + t.rows.joinToString("") { r -> "<tr>" + r.joinToString("") { "<td>$it</td>" } + "</tr>" } + "</table>", null,
                    t.rows.sumOf { r -> r.sumOf { Synth.plain(it).length } }))
            }
            tbl = null
        }
        fun take(): Pair<String, String> {
            val r = runs
            runs = ArrayList()
            return Pair(Synth.runsHtml(r), r.filter { !it.br }.joinToString("") { it.text })
        }
        fun endPara(cp: Int) {
            val (html, text) = take()
            val start = paraStart
            paraStart = cp + 1
            val t = tbl
            if (t != null && t.open) { if (text.isNotBlank()) t.paras.add(html); return }
            flushTable()
            if (text.isBlank()) return
            val lv = levelAt(start)
            if (lv > 0) { val l = minOf(lv, 6); blocks.add(Synth.Block("<h$l>$html</h$l>", Synth.Heading(l, text.trim().replace(Regex("\\s+"), " ").take(160)))) }
            else blocks.add(Synth.Block("<p>$html</p>"))
        }
        fun add(t: String) {
            val f = fields.lastOrNull()
            if (f != null && f.phase == 0) return
            runs.add(Synth.Run(t, "", f?.href?.ifEmpty { null } ?: ""))
        }

        var i = 0
        while (i < text.length) {
            val c = text[i].code
            if (c == 0x0D) { endPara(i); lastWasCellEnd = false }
            else if (c == 0x07) {
                val (html, t) = take()
                val tb = tbl ?: Tbl().also { tbl = it }
                if (t.isBlank() && lastWasCellEnd) {
                    if (tb.cells.isNotEmpty()) { tb.rows.add(tb.cells); tb.cells = ArrayList() }
                    tb.open = false; lastWasCellEnd = false; paraStart = i + 1
                    i++; continue
                }
                tb.open = true
                if (t.isNotBlank()) tb.paras.add(html)
                tb.cells.add(tb.paras.joinToString("<br/>"))
                tb.paras.clear()
                lastWasCellEnd = true
                paraStart = i + 1
            } else {
                lastWasCellEnd = false
                val top = fields.lastOrNull()
                when {
                    c == 0x13 -> fields.add(Fld())
                    c == 0x14 -> top?.let { it.phase = 1; it.href = linkRe.find(it.instr)?.groupValues?.get(1) ?: "" }
                    c == 0x15 -> if (fields.isNotEmpty()) fields.removeAt(fields.size - 1)
                    top != null && top.phase == 0 -> top.instr.append(text[i])
                    c == 0x0B -> runs.add(Synth.Run("", br = true))
                    c == 0x09 -> add(" ")
                    c == 0x1E -> add("‑")
                    c < 0x20 || c == 0x7F -> {}
                    else -> add(text[i].toString())
                }
            }
            i++
        }
        endPara(text.length)
        flushTable()
        return blocks
    }

    fun fromBytes(buf: ByteArray): ReflowBook {
        val cfb = Cfb(buf)
        val word = cfb.stream("WordDocument")
        if (word == null || word.size < 0x200) throw BadBookException(tr("Bu bir Word belgesi değil (WordDocument akışı yok)", "This isn't a Word document (no WordDocument stream)", "No es un documento de Word (falta WordDocument)"))
        if (u16(word, 0) != 0xA5EC) throw BadBookException(tr("Desteklenmeyen Word sürümü", "Unsupported Word version", "Versión de Word no compatible"))
        val nFib = u16(word, 2)
        val flags = u16(word, 0x0A)
        if (flags and 0x0100 != 0) throw BadBookException(tr("Parola korumalı belge açılamıyor", "Password-protected documents can't be opened", "No se pueden abrir documentos protegidos con contraseña"))
        val sum = summary(cfb)
        val text: String
        var levelAt: (Int) -> Int = { 0 }
        if (nFib >= 0xC1) {
            val table = cfb.stream(if (flags and 0x0200 != 0) "1Table" else "0Table") ?: throw BadBookException(tr("Word belgesinin tablo akışı bulunamadı", "The Word document's table stream is missing", "Falta la tabla del documento de Word"))
            val ccpText = u32(word, 0x4C).toInt()
            val pieces = readClx(table, u32(word, 0x1A2).toInt(), u32(word, 0x1A6).toInt())
            text = pieceText(word, pieces, ccpText)
            val levels = styleLevels(table, u32(word, 0xA2).toInt(), u32(word, 0xA6).toInt())
            val runs = paragraphStyles(word, table, u32(word, 0x102).toInt(), u32(word, 0x106).toInt())
            if (levels.isNotEmpty() && runs.isNotEmpty()) {
                levelAt = { cp ->
                    var fc = -1L
                    for (p in pieces) if (cp >= p.cpStart && cp < p.cpEnd) { fc = (p.byte + (cp - p.cpStart) * (if (p.compressed) 1 else 2)).toLong(); break }
                    if (fc < 0) 0 else {
                        var lo = 0; var hi = runs.size - 1; var best = -1
                        while (lo <= hi) { val mid = (lo + hi) ushr 1; if (runs[mid].fc <= fc) { best = mid; lo = mid + 1 } else hi = mid - 1 }
                        if (best >= 0) levels[runs[best].istd] ?: 0 else 0
                    }
                }
            }
        } else {
            val fcMin = u32(word, 0x18).toInt()
            val fcMac = u32(word, 0x1C).toInt()
            if (fcMac <= fcMin || fcMac > word.size) throw BadBookException(tr("Word 6 belgesi okunamadı", "The Word 6 document couldn't be read", "No se pudo leer el documento de Word 6"))
            val lid = u16(word, 6)
            text = String(word, fcMin, fcMac - fcMin, charsetOf(if (lid == 0x041F) 1254 else 1252))
        }
        val blocks = convertText(text, levelAt)
        if (blocks.isEmpty()) throw BadBookException(tr("Belgede okunabilir metin bulunamadı", "No readable text in the document", "El documento no contiene texto legible"))
        val meta = BookMeta(
            title = sum["title"] ?: "", author = sum["author"] ?: "", description = sum["description"] ?: "",
            subjects = (sum["keywords"] ?: "").split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }, format = "DOC",
        )
        return Synth.assemble("DOC", meta, blocks, null, 1)
    }

    fun open(file: File): ReflowBook {
        if (file.length() > Synth.MAX_FILE) throw BadBookException(tr("Dosya çok büyük", "The file is too large", "El archivo es demasiado grande"))
        val bytes = try { file.readBytes() } catch (e: Exception) { throw BadBookException(tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo"), e) }
        return try { fromBytes(bytes) } catch (e: BadBookException) { throw e } catch (e: Exception) { throw BadBookException(tr("DOC okunamadı: ${e.message}", "The DOC couldn't be read: ${e.message}", "No se pudo leer el DOC: ${e.message}"), e) }
    }
}
