package app.okur.engine

import java.io.File
import java.nio.charset.Charset

/**
 * Rich Text Format (.rtf): own tokenizer that produces headings, paragraphs, character formatting, tables,
 * hyperlinks and embedded PNG/JPEG pictures. Lists are kept as the numbers/bullets written in the text.
 */
object RtfBook {
    private val SKIP = hashSetOf(
        "colortbl", "listtable", "listoverridetable", "rsidtbl", "generator", "themedata", "colorschememapping", "datastore",
        "latentstyles", "xmlnstbl", "pgptbl", "revtbl", "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf",
        "footnote", "ftnsep", "ftnsepc", "aftnsep", "aftnsepc", "annotation", "bkmkstart", "bkmkend", "nonshppict", "objdata", "mmath", "formfield",
        "private", "userprops", "xmlopen", "wgrffmtfilter", "fchars", "lchars", "pnseclvl", "pn", "falt", "panose", "fname", "ftncn", "aftncn",
        "txfieldtext", "staticval", "template", "filetbl", "shpinst", "blipuid",
    )
    private val DEST = hashSetOf("fldinst", "fldrslt", "pict", "stylesheet", "fonttbl", "info", "title", "author", "subject", "doccomm", "company", "shppict", "field")
    private val CP_OF_CHARSET = mapOf(0 to 1252, 77 to 10000, 128 to 932, 129 to 949, 134 to 936, 136 to 950, 161 to 1253, 162 to 1254, 163 to 1258, 177 to 1255, 178 to 1256, 186 to 1257, 204 to 1251, 222 to 874, 238 to 1250)
    private val DBCS = mapOf(932 to "Shift_JIS", 936 to "GBK", 949 to "EUC-KR", 950 to "Big5")
    private val SPECIAL = mapOf(
        "emdash" to "—", "endash" to "–", "lquote" to "‘", "rquote" to "’", "ldblquote" to "“", "rdblquote" to "”",
        "bullet" to "•", "emspace" to " ", "enspace" to " ", "qmspace" to " ", "zwbo" to "​", "zwnbo" to "‌", "zwj" to "‍", "zwnj" to "‌",
    )

    private val charsets = HashMap<Int, Charset>()
    private fun charsetFor(cp: Int): Charset = charsets.getOrPut(cp) {
        val names = DBCS[cp]?.let { listOf(it) } ?: when (cp) {
            10000 -> listOf("x-MacRoman", "MacRoman")
            65001 -> listOf("UTF-8")
            874 -> listOf("windows-874", "x-windows-874", "TIS-620")
            else -> listOf("windows-$cp")
        }
        names.firstNotNullOfOrNull { try { Charset.forName(it) } catch (e: Exception) { null } } ?: Charset.forName("windows-1252")
    }

    private class Frame(
        var b: Boolean = false, var i: Boolean = false, var u: Boolean = false, var s: Boolean = false, var sup: Boolean = false, var sub: Boolean = false,
        var uc: Int = 1, var skip: Boolean = false, var dest: String = "", var star: Boolean = false, var font: Int = -1, var href: String = "",
        var skipUc: Int = 0, var buf: StringBuilder = StringBuilder(), var styleNum: Int = -1,
    ) {
        fun child() = Frame(b, i, u, s, sup, sub, uc, skip, dest, false, font, href, skipUc, StringBuilder(), -1)
        fun key() = Synth.fmtKey(b, i, u, s, sup, sub)
    }

    private class Tbl { val rows = ArrayList<List<String>>(); var cells = ArrayList<String>(); val cellParas = ArrayList<String>() }

    private class Parser(val str: String) {
        var pos = 0
        val n = str.length
        val blocks = ArrayList<Synth.Block>()
        val resources = LinkedHashMap<String, ByteArray>()
        var title = ""; var author = ""; var subject = ""; var description = ""; var company = ""
        val styleNames = HashMap<Int, String>()
        val fontCp = HashMap<Int, Int>()
        var ansiCp = 1252
        var imgSeq = 0
        var runs = ArrayList<Synth.Run>()
        var paraAlign = ""; var paraStyle = -1; var paraOutline = -1
        var tbl: Tbl? = null
        var pendingHref = ""
        val hex = StringBuilder()
        var picKind = ""
        val bytes = ArrayList<Byte>()
        var bytesCp = 1252
        var inTbl = false
        var fontDef = -1
        val stack = ArrayList<Frame>()
        var st = Frame()

        fun cpNow(): Int = if (st.font >= 0 && fontCp.containsKey(st.font)) fontCp[st.font]!! else ansiCp

        fun flushBytes() {
            if (bytes.isEmpty()) return
            val text = String(bytes.toByteArray(), charsetFor(bytesCp))
            bytes.clear()
            addText(text, true)
        }

        fun addText(t: String, fromBytes: Boolean = false) {
            if (t.isEmpty()) return
            if (!fromBytes) flushBytes()
            if (st.skip) return
            when (st.dest) {
                "fldinst", "stylesheet", "stylegroup", "title", "author", "subject", "doccomm", "company" -> { st.buf.append(t); return }
                "pict" -> return
            }
            runs.add(Synth.Run(t, st.key(), st.href))
        }

        fun headingLevel(): Int {
            var lv = 0
            if (paraStyle >= 0) {
                val name = (styleNames[paraStyle] ?: "").lowercase()
                val m = Regex("^(?:heading|ba[sş]l[ıi]k|[üu]berschrift|titre|t[ií]tulo|rubrik)\\s*(\\d)").find(name)
                if (m != null) lv = m.groupValues[1].toInt()
                else if (Regex("^(title|ba[sş]l[ıi]k|titel|titre|t[ií]tulo)$").matches(name)) lv = 1
            }
            if (lv == 0 && paraOutline in 0..8) lv = paraOutline + 1
            return if (lv in 1..6) lv else 0
        }

        fun cellSize(html: String) = Synth.plain(html).length

        fun flushTable() {
            val t = tbl ?: return
            if (t.cells.isNotEmpty() || t.cellParas.isNotEmpty()) {
                t.cells.add(t.cellParas.joinToString("<br/>")); t.cellParas.clear(); t.rows.add(t.cells); t.cells = ArrayList()
            }
            if (t.rows.isNotEmpty()) {
                val html = "<table>" + t.rows.joinToString("") { r -> "<tr>" + r.joinToString("") { "<td>$it</td>" } + "</tr>" } + "</table>"
                blocks.add(Synth.Block(html, null, t.rows.sumOf { r -> r.sumOf { cellSize(it) } }))
            }
            tbl = null
        }

        fun runText(): String = runs.filter { !it.br }.joinToString("") { it.text }

        fun endParagraph(inTable: Boolean) {
            flushBytes()
            val html = Synth.runsHtml(runs)
            val text = runText()
            runs = ArrayList()
            if (inTable) {
                val t = tbl ?: Tbl().also { tbl = it }
                if (text.isNotBlank() || "<img" in html) t.cellParas.add(html)
                return
            }
            flushTable()
            if (text.isBlank() && "<img" !in html) return
            val lv = headingLevel()
            val style = if (paraAlign.isNotEmpty() && paraAlign != "left") " style=\"text-align:$paraAlign\"" else ""
            if (lv > 0) blocks.add(Synth.Block("<h$lv$style>$html</h$lv>", Synth.Heading(lv, text.trim().replace(Regex("\\s+"), " ").take(160))))
            else blocks.add(Synth.Block("<p$style>$html</p>"))
        }

        fun endCell() {
            flushBytes()
            val t = tbl ?: Tbl().also { tbl = it }
            val html = Synth.runsHtml(runs)
            val text = runText()
            runs = ArrayList()
            if (text.isNotBlank() || "<img" in html) t.cellParas.add(html)
            t.cells.add(t.cellParas.joinToString("<br/>"))
            t.cellParas.clear()
        }

        fun addPicture() {
            if (hex.isEmpty() || picKind.isEmpty()) return
            val clean = hex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            hex.setLength(0)
            if (clean.length < 16) return
            val len = clean.length - clean.length % 2
            val data = ByteArray(len / 2) { ((Character.digit(clean[it * 2], 16) shl 4) or Character.digit(clean[it * 2 + 1], 16)).toByte() }
            val name = "img%04d.%s".format(++imgSeq, picKind)
            resources[name] = data
            runs.add(Synth.Run("", "", "", raw = "<img src=\"$name\" alt=\"\"/>"))
        }

        fun closeGroup() {
            flushBytes()
            val g = st
            when {
                g.dest == "fldinst" && !g.skip -> {
                    val m = Regex("HYPERLINK\\s+(?:\\\\[a-z]\\s+)*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(g.buf) ?: Regex("HYPERLINK\\s+(\\S+)", RegexOption.IGNORE_CASE).find(g.buf)
                    if (m != null) pendingHref = m.groupValues[1]
                }
                g.dest == "fldrslt" -> pendingHref = ""
                g.dest == "pict" && !g.skip -> { addPicture(); picKind = "" }
                g.dest == "title" -> title = g.buf.toString().trim()
                g.dest == "author" -> author = g.buf.toString().trim()
                g.dest == "subject" -> subject = g.buf.toString().trim()
                g.dest == "doccomm" -> description = g.buf.toString().trim()
                g.dest == "company" -> company = g.buf.toString().trim()
                g.dest == "stylegroup" -> {
                    val name = g.buf.toString().replace(";", "").trim()
                    if (g.styleNum >= 0 && name.isNotEmpty()) styleNames[g.styleNum] = name
                }
            }
            st = if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) else st
        }

        fun control(word: String, hasNum: Boolean, num: Int) {
            if (st.star) {
                st.star = false
                if (word !in DEST) { st.skip = true; return }
            }
            if (st.skip) return
            if (word in SKIP) { st.skip = true; return }
            when (word) {
                "ansicpg" -> ansiCp = num
                "pc" -> ansiCp = 437
                "pca" -> ansiCp = 850
                "mac" -> ansiCp = 10000
                "fonttbl" -> st.dest = "fonttbl"
                "stylesheet" -> st.dest = "stylesheet"
                "info" -> st.dest = "info"
                "title", "author", "subject", "doccomm", "company" ->
                    if (st.dest == "info" || (stack.isNotEmpty() && stack.last().dest == "info")) st.dest = word
                "fldinst" -> { st.dest = "fldinst"; st.buf = StringBuilder() }
                "fldrslt" -> { st.dest = "fldrslt"; st.href = pendingHref }
                "pict" -> { st.dest = "pict"; picKind = ""; hex.setLength(0) }
                "pngblip" -> picKind = "png"
                "jpegblip" -> picKind = "jpg"
                "bin" -> pos += num
                "uc" -> st.uc = num
                "u" -> {
                    var v = num
                    if (v < 0) v += 65536
                    flushBytes()
                    addText(v.toChar().toString())
                    st.skipUc = st.uc
                }
                "f" -> if (st.dest == "fonttbl") fontDef = num else st.font = num
                "fcharset" -> if (st.dest == "fonttbl" && fontDef >= 0 && CP_OF_CHARSET.containsKey(num)) fontCp[fontDef] = CP_OF_CHARSET[num]!!
                "s" -> if (st.dest == "stylegroup") st.styleNum = num else paraStyle = num
                "outlinelevel" -> paraOutline = num
                "pard" -> { paraAlign = ""; paraStyle = -1; paraOutline = -1; inTbl = false }
                "plain" -> { st.b = false; st.i = false; st.u = false; st.s = false; st.sup = false; st.sub = false }
                "b" -> st.b = !hasNum || num != 0
                "i" -> st.i = !hasNum || num != 0
                "ul", "uldb", "ulw" -> st.u = !hasNum || num != 0
                "ulnone" -> st.u = false
                "strike", "striked" -> st.s = !hasNum || num != 0
                "super" -> { st.sup = true; st.sub = false }
                "sub" -> { st.sub = true; st.sup = false }
                "nosupersub" -> { st.sup = false; st.sub = false }
                "ql" -> paraAlign = "left"
                "qc" -> paraAlign = "center"
                "qr" -> paraAlign = "right"
                "qj" -> paraAlign = "justify"
                "intbl" -> inTbl = true
                "trowd" -> { inTbl = true; if (tbl == null) tbl = Tbl() }
                "cell", "nestcell" -> endCell()
                "row", "nestrow" -> {
                    flushBytes()
                    val t = tbl
                    if (t != null) {
                        if (runs.isNotEmpty()) endCell()
                        if (t.cells.isNotEmpty()) { t.rows.add(t.cells); t.cells = ArrayList() }
                    }
                    inTbl = false
                }
                "par" -> endParagraph(inTbl)
                "line" -> { flushBytes(); runs.add(Synth.Run("", br = true)) }
                "tab" -> addText(" ")
                else -> SPECIAL[word]?.let { addText(it) }
            }
        }

        fun parse() {
            while (pos < n) {
                val c = str[pos]
                if (c == '{') {
                    flushBytes()
                    stack.add(st)
                    st = st.child()
                    if (st.dest == "stylesheet") { st.dest = "stylegroup"; st.styleNum = -1 }
                    pos++
                } else if (c == '}') {
                    pos++
                    if (stack.isNotEmpty()) closeGroup()
                } else if (c == '\\') {
                    pos++
                    if (pos >= n) break
                    val d = str[pos]
                    if (d in 'a'..'z' || d in 'A'..'Z') {
                        var j = pos
                        while (j < n && (str[j] in 'a'..'z' || str[j] in 'A'..'Z')) j++
                        val word = str.substring(pos, j)
                        var k = j
                        var neg = false
                        if (k < n && str[k] == '-') { neg = true; k++ }
                        val ds = k
                        while (k < n && str[k] in '0'..'9') k++
                        val hasNum = k > ds
                        var num = if (hasNum) str.substring(ds, minOf(k, ds + 9)).toIntOrNull() ?: 0 else 0
                        if (neg) num = -num
                        if (k < n && str[k] == ' ') k++
                        pos = k
                        control(word, hasNum, num)
                    } else {
                        pos++
                        when (d) {
                            '\'' -> {
                                val h = str.substring(minOf(pos, n), minOf(pos + 2, n))
                                pos += 2
                                if (st.skipUc > 0) { st.skipUc--; continue }
                                if (!st.skip) {
                                    val v = h.toIntOrNull(16)
                                    if (v != null) {
                                        val cp = cpNow()
                                        if (bytes.isNotEmpty() && bytesCp != cp) flushBytes()
                                        bytesCp = cp
                                        bytes.add(v.toByte())
                                        if (cp !in DBCS) flushBytes()
                                    }
                                }
                            }
                            '*' -> st.star = true
                            '\\', '{', '}' -> if (st.skipUc > 0) st.skipUc-- else addText(d.toString())
                            '~' -> addText(" ")
                            '_' -> addText("‑")
                            '\n', '\r' -> if (!st.skip) endParagraph(inTbl)
                        }
                    }
                } else {
                    var j = pos
                    while (j < n && str[j] != '{' && str[j] != '}' && str[j] != '\\') j++
                    var seg = str.substring(pos, j).replace("\r", "").replace("\n", "")
                    pos = j
                    if (st.dest == "pict") { hex.append(seg); continue }
                    if (st.skipUc > 0 && seg.isNotEmpty()) {
                        val cut = minOf(st.skipUc, seg.length)
                        st.skipUc -= cut
                        seg = seg.substring(cut)
                    }
                    if (seg.isNotEmpty()) {
                        if (st.dest == "fonttbl") continue
                        val cp = cpNow()
                        if (cp == 1252 || seg.all { it.code < 128 }) addText(seg)
                        else addText(String(seg.toByteArray(Charsets.ISO_8859_1), charsetFor(cp)))
                    }
                }
            }
            flushBytes()
            endParagraph(false)
            flushTable()
        }
    }

    fun fromString(str: String): ReflowBook {
        if (!Regex("^\\s*\\{\\\\rtf").containsMatchIn(str.take(64))) throw BadBookException(tr("Geçerli bir RTF dosyası değil", "Not a valid RTF file", "No es un archivo RTF válido"))
        val p = Parser(str)
        p.parse()
        val meta = BookMeta(title = p.title, author = p.author, description = p.description, publisher = p.company,
            subjects = if (p.subject.isEmpty()) emptyList() else listOf(p.subject), format = "RTF")
        return Synth.assemble("RTF", meta, p.blocks, p.resources, 1)
    }

    fun open(file: File): ReflowBook {
        if (file.length() > Synth.MAX_FILE) throw BadBookException(tr("Dosya çok büyük", "The file is too large", "El archivo es demasiado grande"))
        val bytes = try { file.readBytes() } catch (e: Exception) { throw BadBookException(tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo"), e) }
        return try { fromString(String(bytes, Charsets.ISO_8859_1)) } catch (e: BadBookException) { throw e } catch (e: Exception) { throw BadBookException(tr("RTF okunamadı: ${e.message}", "The RTF couldn't be read: ${e.message}", "No se pudo leer el RTF: ${e.message}"), e) }
    }
}
