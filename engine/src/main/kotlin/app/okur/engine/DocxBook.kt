package app.okur.engine

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.util.zip.ZipFile

/** Word documents (.docx, Office Open XML): headings, character formatting, lists, tables, hyperlinks and pictures. */
object DocxBook {
    private const val MAX_ENTRY = 60L * 1024 * 1024
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "bmp")

    private fun loc(e: Element) = e.tagName().substringAfter(':').lowercase()
    private fun kids(e: Element): List<Element> = e.children()
    private fun child(e: Element?, name: String): Element? = e?.children()?.firstOrNull { loc(it) == name }
    private fun attr(e: Element?, name: String): String {
        if (e == null) return ""
        for (a in e.attributes()) if (a.key == name || a.key.endsWith(":$name")) return a.value
        return ""
    }
    /** Toggle property such as <w:b/> or <w:b w:val="0"/>: null when absent. */
    private fun toggle(rpr: Element?, name: String): Boolean? {
        val e = child(rpr, name) ?: return null
        val v = attr(e, "val").lowercase()
        return !(v == "0" || v == "false" || v == "off" || v == "none")
    }
    private fun all(root: Element, name: String) = root.getAllElements().filter { loc(it) == name }
    private fun rawText(e: Element) = e.wholeText()

    private fun normalize(base: String, target: String): String {
        val parts = if (target.startsWith("/")) ArrayList() else ArrayList(base.split('/').dropLast(1))
        for (p in target.trimStart('/').split('/')) when (p) { "..", -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); "", "." -> {}; else -> parts.add(p) }
        return parts.joinToString("/")
    }

    private fun xml(zip: ZipFile, path: String): Element? {
        val e = zip.getEntry(path) ?: return null
        if (e.isDirectory || e.size > MAX_ENTRY) return null
        return try { Jsoup.parse(zip.getInputStream(e).use { it.readBytes() }.inputStream(), "UTF-8", "", Parser.xmlParser()) } catch (x: Exception) { null }
    }

    private class Rel(val target: String, val mode: String)
    private class Style(val name: String, val basedOn: String, val outline: Int?, val numId: String?, val numLvl: String?, val b: Boolean?, val i: Boolean?, val u: Boolean?, val s: Boolean?)
    private class RF(var b: Boolean = false, var i: Boolean = false, var u: Boolean = false, var s: Boolean = false, var sup: Boolean = false, var sub: Boolean = false, var hidden: Boolean = false) {
        fun copy() = RF(b, i, u, s, sup, sub, hidden)
    }
    private class Cell(val html: String, val span: Int) { var rowspan = 1 }
    private class Fld(var instr: StringBuilder = StringBuilder(), var phase: Int = 0, var href: String = "")

    fun fromZip(zip: ZipFile): ReflowBook {
        val doc = xml(zip, "word/document.xml") ?: throw BadBookException(tr("Geçerli bir DOCX dosyası değil (word/document.xml yok)", "Not a valid DOCX file (no word/document.xml)", "No es un archivo DOCX válido (falta word/document.xml)"))
        val body = all(doc, "body").firstOrNull() ?: throw BadBookException(tr("DOCX gövdesi bulunamadı", "The DOCX has no body", "El DOCX no tiene contenido"))

        val rels = HashMap<String, Rel>()
        xml(zip, "word/_rels/document.xml.rels")?.let { r -> for (x in all(r, "relationship")) rels[attr(x, "Id")] = Rel(attr(x, "Target"), attr(x, "TargetMode")) }

        val styles = HashMap<String, Style>()
        var defaultLang = ""
        xml(zip, "word/styles.xml")?.let { st ->
            for (s in all(st, "style")) {
                val ppr = child(s, "ppr")
                val rpr = child(s, "rpr")
                val np = child(ppr, "numpr")
                val ol = child(ppr, "outlinelvl")
                styles[attr(s, "styleId")] = Style(
                    attr(child(s, "name"), "val").lowercase(), attr(child(s, "basedon"), "val"), ol?.let { attr(it, "val").toIntOrNull() },
                    np?.let { attr(child(it, "numid"), "val") }, np?.let { attr(child(it, "ilvl"), "val") },
                    toggle(rpr, "b"), toggle(rpr, "i"), toggle(rpr, "u"), toggle(rpr, "strike"),
                )
            }
            all(st, "lang").firstOrNull()?.let { defaultLang = attr(it, "val") }
        }
        fun chain(id: String): List<Style> {
            val out = ArrayList<Style>(); var cur = id
            for (k in 0 until 12) { val s = styles[cur] ?: break; out.add(s); cur = s.basedOn }
            return out
        }
        val headingRe = Regex("^(?:heading|ba[sş]l[ıi]k|überschrift|titre|t[ií]tulo|rubrik)\\s*(\\d)$")
        val titleRe = Regex("^(title|konu ba[sş]l[ıi][ğg][ıi]|titel|titre)$")
        fun headingOfStyle(id: String): Int {
            for (s in chain(id)) {
                headingRe.find(s.name)?.let { return it.groupValues[1].toInt() }
                if (titleRe.matches(s.name)) return 1
                val o = s.outline
                if (o != null && o in 0..8) return o + 1
            }
            return 0
        }
        fun numOfStyle(id: String): Pair<String, String>? { for (s in chain(id)) if (!s.numId.isNullOrEmpty()) return Pair(s.numId, s.numLvl ?: "0"); return null }
        fun fmtOfStyle(id: String): RF {
            val f = RF()
            for (s in chain(id).reversed()) { s.b?.let { f.b = it }; s.i?.let { f.i = it }; s.u?.let { f.u = it }; s.s?.let { f.s = it } }
            return f
        }

        val abstract = HashMap<String, Map<String, String>>()
        val nums = HashMap<String, String>()
        xml(zip, "word/numbering.xml")?.let { nr ->
            for (a in all(nr, "abstractnum")) abstract[attr(a, "abstractNumId")] = kids(a).filter { loc(it) == "lvl" }.associate { attr(it, "ilvl") to attr(child(it, "numfmt"), "val") }
            for (nn in all(nr, "num")) nums[attr(nn, "numId")] = attr(child(nn, "abstractnumid"), "val")
        }
        fun listKind(numId: String, lvl: Int): Pair<String, String> {
            val fmt = abstract[nums[numId]]?.get(lvl.toString()) ?: ""
            if (fmt.isEmpty() || fmt == "bullet" || fmt == "none") return Pair("ul", "")
            val type = when (fmt) { "lowerLetter" -> "a"; "upperLetter" -> "A"; "lowerRoman" -> "i"; "upperRoman" -> "I"; else -> "" }
            return Pair("ol", type)
        }

        var title = ""; var author = ""; var description = ""; var language = ""; var date = ""; var subjects = emptyList<String>()
        xml(zip, "docProps/core.xml")?.let { core ->
            fun t(n: String) = core.getAllElements().firstOrNull { loc(it) == n }?.text() ?: ""
            title = t("title"); author = t("creator"); description = t("description").ifEmpty { t("subject") }
            language = t("language"); date = t("created").take(10)
            subjects = t("keywords").split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        if (language.isEmpty()) language = defaultLang

        val resources = LinkedHashMap<String, ByteArray>()
        val imageNames = HashMap<String, String>()
        var imgSeq = 0
        fun image(rid: String): String? {
            val r = rels[rid] ?: return null
            if (r.mode == "External") return null
            val path = normalize("word/document.xml", r.target)
            imageNames[path]?.let { return it }
            val ext = path.substringAfterLast('.').lowercase()
            if (ext !in IMAGE_EXT) return null
            val e = zip.getEntry(path) ?: return null
            if (e.size > MAX_ENTRY) return null
            val name = "img%04d.%s".format(++imgSeq, if (ext == "jpeg") "jpg" else ext)
            resources[name] = zip.getInputStream(e).use { it.readBytes() }
            imageNames[path] = name
            return name
        }

        fun runFormat(rpr: Element?, base: RF): RF {
            val f = base.copy()
            if (rpr != null) {
                child(rpr, "rstyle")?.let { rs -> for (st in chain(attr(rs, "val")).reversed()) { st.b?.let { f.b = it }; st.i?.let { f.i = it }; st.u?.let { f.u = it }; st.s?.let { f.s = it } } }
                toggle(rpr, "b")?.let { f.b = it }
                toggle(rpr, "i")?.let { f.i = it }
                toggle(rpr, "u")?.let { f.u = it }
                toggle(rpr, "strike")?.let { f.s = it }
                if (toggle(rpr, "dstrike") == true) f.s = true
                val va = child(rpr, "vertalign")
                f.sup = va != null && attr(va, "val") == "superscript"
                f.sub = va != null && attr(va, "val") == "subscript"
                f.hidden = toggle(rpr, "vanish") == true
            }
            return f
        }

        fun blipImage(drawing: Element): String? {
            val blip = drawing.getAllElements().firstOrNull { loc(it) == "blip" } ?: return null
            return image(attr(blip, "embed"))
        }

        fun inlineRuns(p: Element, base: RF): List<Synth.Run> {
            val runs = ArrayList<Synth.Run>()
            val fields = ArrayList<Fld>()
            var href = ""
            fun top() = fields.lastOrNull()
            fun push(text: String, f: RF) {
                runs.add(Synth.Run(text, Synth.fmtKey(f.b, f.i, f.u, f.s, f.sup, f.sub), top()?.href?.ifEmpty { null } ?: href))
            }
            fun run(r: Element) {
                val f = runFormat(child(r, "rpr"), base)
                for (c in kids(r)) when (loc(c)) {
                    "fldchar" -> when (attr(c, "fldCharType")) {
                        "begin" -> fields.add(Fld())
                        "separate" -> top()?.let { fl ->
                            fl.phase = 1
                            fl.href = Regex("HYPERLINK\\s+(?:\\\\[a-z]\\s+)*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(fl.instr)?.groupValues?.get(1) ?: ""
                        }
                        "end" -> if (fields.isNotEmpty()) fields.removeAt(fields.size - 1)
                    }
                    "instrtext" -> top()?.instr?.append(rawText(c))
                    "t" -> { val t = top(); if (!(t != null && t.phase == 0) && !f.hidden) push(rawText(c), f) }
                    "tab" -> if (!f.hidden) push(" ", f)
                    "br", "cr" -> if (!(loc(c) == "br" && attr(c, "type") == "page")) runs.add(Synth.Run("", br = true))
                    "nobreakhyphen" -> push("‑", f)
                    "drawing" -> blipImage(c)?.let { runs.add(Synth.Run("", raw = "<img src=\"$it\" alt=\"\"/>")) }
                    "pict" -> {
                        val im = c.getAllElements().firstOrNull { loc(it) == "imagedata" }
                        val name = im?.let { image(attr(it, "id")) }
                        if (name != null) runs.add(Synth.Run("", raw = "<img src=\"$name\" alt=\"\"/>"))
                    }
                    "alternatecontent" -> {
                        val ch = child(c, "choice") ?: child(c, "fallback")
                        if (ch != null) for (d in kids(ch)) if (loc(d) == "drawing") blipImage(d)?.let { runs.add(Synth.Run("", raw = "<img src=\"$it\" alt=\"\"/>")) }
                    }
                }
            }
            fun walk(node: Element) {
                for (k in kids(node)) when (loc(k)) {
                    "r" -> run(k)
                    "hyperlink" -> {
                        val prev = href
                        val rel = attr(k, "id").takeIf { it.isNotEmpty() }?.let { rels[it] }
                        href = if (rel != null && rel.mode == "External") rel.target else ""
                        walk(k)
                        href = prev
                    }
                    "fldsimple" -> {
                        val prev = href
                        Regex("HYPERLINK\\s+\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(attr(k, "instr"))?.let { href = it.groupValues[1] }
                        walk(k)
                        href = prev
                    }
                    "ins", "smarttag", "sdt", "sdtcontent", "customxml" -> walk(k)
                    "alternatecontent" -> (child(k, "choice") ?: child(k, "fallback"))?.let { walk(it) }
                }
            }
            walk(p)
            return runs
        }

        val counters = HashMap<String, MutableList<Int>>()
        class Para(val html: String, val heading: Synth.Heading?)

        fun paragraph(p: Element, inCell: Boolean): Para? {
            val ppr = child(p, "ppr")
            val styleId = attr(child(ppr, "pstyle"), "val")
            var level = headingOfStyle(styleId)
            child(ppr, "outlinelvl")?.let { val v = attr(it, "val").toIntOrNull() ?: -1; level = if (v in 0..8) v + 1 else 0 }
            if (inCell) level = 0
            val runs = inlineRuns(p, if (level > 0) RF() else fmtOfStyle(styleId))
            val text = runs.filter { !it.br && it.raw == null }.joinToString("") { it.text }
            val hasImg = runs.any { it.raw != null }
            val inner = Synth.runsHtml(runs)
            val align = when (attr(child(ppr, "jc"), "val")) { "center" -> "center"; "right", "end" -> "right"; "both", "distribute" -> "justify"; else -> "" }
            val style = if (align.isNotEmpty()) " style=\"text-align:$align\"" else ""
            var numId: String? = null; var numLvl = "0"
            child(ppr, "numpr")?.let { np -> val id = attr(child(np, "numid"), "val"); if (id.isNotEmpty()) { numId = id; numLvl = attr(child(np, "ilvl"), "val").ifEmpty { "0" } } }
            if (numId == null && level == 0) numOfStyle(styleId)?.let { numId = it.first; numLvl = it.second.ifEmpty { "0" } }
            val nid = numId
            if (nid != null && nid != "0" && level == 0) {
                val lvl = numLvl.toIntOrNull() ?: 0
                val (tag, type) = listKind(nid, lvl)
                val cnt = (counters[nid] ?: ArrayList()).let { if (it.size > lvl + 1) it.subList(0, lvl + 1).toMutableList() else it }
                while (cnt.size <= lvl) cnt.add(0)
                cnt[lvl] = cnt[lvl] + 1
                counters[nid] = cnt
                if (text.isBlank() && !hasImg) return null
                val margin = if (lvl > 0) " style=\"margin-left:${lvl * 1.5}em\"" else ""
                val start = if (tag == "ol" && cnt[lvl] > 1) " start=\"${cnt[lvl]}\"" else ""
                val typ = if (type.isNotEmpty()) " type=\"$type\"" else ""
                return Para("<$tag$start$typ$margin><li>$inner</li></$tag>", null)
            }
            if (text.isBlank() && !hasImg) return null
            if (level > 0) {
                val lv = minOf(level, 6)
                return Para("<h$lv$style>$inner</h$lv>", Synth.Heading(lv, text.trim().replace(Regex("\\s+"), " ").take(160)))
            }
            return Para("<p$style>$inner</p>", null)
        }

        lateinit var containerRef: (Element, Boolean) -> List<Synth.Block>

        fun table(tbl: Element): Synth.Block {
            val rows = ArrayList<List<Cell>>()
            val open = HashMap<Int, Cell>()
            for (tr in kids(tbl).filter { loc(it) == "tr" }) {
                val cells = ArrayList<Cell>()
                var col = 0
                for (tc in kids(tr).filter { loc(it) == "tc" }) {
                    val pr = child(tc, "tcpr")
                    val span = child(pr, "gridspan")?.let { attr(it, "val").toIntOrNull() } ?: 1
                    val vm = child(pr, "vmerge")
                    if (vm != null && attr(vm, "val") != "restart") { open[col]?.let { it.rowspan++ }; col += span; continue }
                    val cell = Cell(containerRef(tc, true).joinToString("") { it.html }, span)
                    if (vm != null) open[col] = cell else open.remove(col)
                    cells.add(cell)
                    col += span
                }
                rows.add(cells)
            }
            val html = "<table>" + rows.joinToString("") { r -> "<tr>" + r.joinToString("") { c ->
                "<td${if (c.span > 1) " colspan=\"${c.span}\"" else ""}${if (c.rowspan > 1) " rowspan=\"${c.rowspan}\"" else ""}>${c.html}</td>" } + "</tr>" } + "</table>"
            return Synth.Block(html, null, rows.sumOf { r -> r.sumOf { Synth.plain(it.html).length } })
        }

        containerRef = { node, inCell ->
            val out = ArrayList<Synth.Block>()
            fun walk(n: Element) {
                for (k in kids(n)) when (loc(k)) {
                    "p" -> paragraph(k, inCell)?.let { out.add(Synth.Block(it.html, it.heading)) }
                    "tbl" -> out.add(table(k))
                    "sdt" -> child(k, "sdtcontent")?.let { walk(it) }
                    "customxml", "ins", "smarttag" -> walk(k)
                }
            }
            walk(node)
            out
        }

        val blocks = containerRef(body, false)
        if (blocks.isEmpty() && resources.isEmpty()) throw BadBookException(tr("Belgede okunabilir metin bulunamadı", "No readable text in the document", "El documento no contiene texto legible"))
        val meta = BookMeta(title = title, author = author, language = language, description = description, date = date, subjects = subjects, format = "DOCX")
        return Synth.assemble("DOCX", meta, blocks, resources, 1)
    }

    fun open(file: File): ReflowBook {
        val zip = try { ZipFile(file) } catch (e: Exception) { throw BadBookException(tr("Dosya bozuk: DOCX arşivi açılamadı", "Damaged file: the DOCX archive couldn't be opened", "Archivo dañado: no se pudo abrir el DOCX"), e) }
        return zip.use {
            if (it.getEntry("EncryptedPackage") != null) throw BadBookException(tr("Parola korumalı belge açılamıyor", "Password-protected documents can't be opened", "No se pueden abrir documentos protegidos con contraseña"))
            try { fromZip(it) } catch (e: BadBookException) { throw e } catch (e: Exception) { throw BadBookException(tr("DOCX okunamadı: ${e.message}", "The DOCX couldn't be read: ${e.message}", "No se pudo leer el DOCX: ${e.message}"), e) }
        }
    }
}
