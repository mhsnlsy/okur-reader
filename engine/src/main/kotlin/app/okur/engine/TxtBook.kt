package app.okur.engine

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Plain text files: encoding detection, paragraph reflow and chapter detection. */
object TxtBook {
    private val TR = Locale.forLanguageTag("tr")

    fun charset(label: String): Charset = try { Charset.forName(label) } catch (e: Exception) { Charsets.ISO_8859_1 }

    /** BOMs first, then strict UTF-8, otherwise Windows-1254 (Turkish). */
    fun decode(buf: ByteArray): String {
        fun u(i: Int) = buf[i].toInt() and 0xFF
        if (buf.size >= 3 && u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF) return String(buf, 3, buf.size - 3, Charsets.UTF_8)
        if (buf.size >= 2 && u(0) == 0xFF && u(1) == 0xFE) return String(buf, 2, buf.size - 2, Charsets.UTF_16LE)
        if (buf.size >= 2 && u(0) == 0xFE && u(1) == 0xFF) return String(buf, 2, buf.size - 2, Charsets.UTF_16BE)
        if (buf.size >= 4) {
            var even = 0; var odd = 0
            val n = minOf(buf.size, 2000)
            var i = 0
            while (i + 1 < n) { if (buf[i].toInt() == 0) even++; if (buf[i + 1].toInt() == 0) odd++; i += 2 }
            if (odd > n / 8 && even == 0) return String(buf, Charsets.UTF_16LE)
            if (even > n / 8 && odd == 0) return String(buf, Charsets.UTF_16BE)
        }
        try {
            return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(buf)).toString()
        } catch (e: CharacterCodingException) { /* not UTF-8 */ }
        return String(buf, charset("windows-1254"))
    }

    private val CHAPTER = Regex("^(b[öo]l[üu]m|k[ıi]s[ıi]m|chapter|part|book|c[iİı]lt|prolog|epilog|prologue|epilogue)\\b", RegexOption.IGNORE_CASE)
    private val ROMAN = Regex("^(?=[IVXLCDM]+[.)]?$)[IVXLCDM]{1,8}[.)]?$")
    private val LIST = Regex("^\\s*([-*•–]|\\d+[.)])\\s+")
    private val INDENT = Regex("^\\s{2,}")

    private fun isAllCaps(s: String): Boolean {
        val letters = s.filter { it.isLetter() }
        return letters.length >= 3 && letters == letters.uppercase(TR) && letters != letters.lowercase(TR)
    }

    private fun headingLevel(line: String): Int {
        val t = line.trim()
        if (t.isEmpty() || t.length > 80) return 0
        if (CHAPTER.containsMatchIn(t) && t.length <= 60 && !(t.last() in ".,;")) return 1
        if (ROMAN.matches(t)) return 1
        if (t.length <= 60 && isAllCaps(t) && !(t.last() in ".,;:!?")) return 2
        return 0
    }

    private fun convert(text: String): List<Synth.Block> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").replace('\u000C', '\n').split('\n')
        val blocks = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        for (l in lines) {
            if (l.isBlank()) { if (cur.isNotEmpty()) { blocks.add(cur); cur = ArrayList() } } else cur.add(l)
        }
        if (cur.isNotEmpty()) blocks.add(cur)
        if (blocks.isEmpty()) throw BadBookException(tr("Dosyada metin yok", "The file has no text", "El archivo no contiene texto"))

        val lens = lines.filter { it.isNotBlank() }.map { it.trim().length }.sorted()
        val p90 = if (lens.isEmpty()) 0 else lens[(lens.size * 0.9).toInt().coerceAtMost(lens.size - 1)]
        val wrap = if (p90 in 45..120) p90 else 0

        val out = ArrayList<Synth.Block>()
        for (b in blocks) {
            if (b.size == 1) {
                val lv = headingLevel(b[0])
                if (lv > 0) {
                    val t = b[0].trim()
                    out.add(Synth.Block("<h$lv>${Synth.esc(t)}</h$lv>", Synth.Heading(lv, t)))
                    continue
                }
            }
            val paras = ArrayList<String>()
            var acc = ""
            b.forEachIndexed { i, l ->
                val t = l.trim()
                val joinable = wrap > 0 && i > 0 && !LIST.containsMatchIn(l) && !INDENT.containsMatchIn(l) &&
                    b[i - 1].trim().length >= wrap * 0.72 && !INDENT.containsMatchIn(b[i - 1])
                if (acc.isNotEmpty() && joinable) acc += " $t"
                else { if (acc.isNotEmpty()) paras.add(acc); acc = t }
            }
            if (acc.isNotEmpty()) paras.add(acc)
            for (p in paras) out.add(Synth.Block("<p>${Synth.esc(p.replace(Regex("\\s+"), " "))}</p>"))
        }
        return out
    }

    fun fromBytes(buf: ByteArray): ReflowBook {
        val text = decode(buf)
        val sample = text.take(4000)
        val nul = sample.count { it == '\u0000' }
        if (nul > sample.length / 100 + 2) throw BadBookException(tr("Bu dosya metin dosyası değil", "This isn't a text file", "No es un archivo de texto"))
        return Synth.assemble("TXT", Synth.emptyMeta("TXT"), convert(text), null, 1)
    }

    fun open(file: File): ReflowBook {
        if (file.length() > Synth.MAX_FILE) throw BadBookException(tr("Dosya çok büyük", "The file is too large", "El archivo es demasiado grande"))
        val bytes = try { file.readBytes() } catch (e: Exception) { throw BadBookException(tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo"), e) }
        return try { fromBytes(bytes) } catch (e: BadBookException) { throw e } catch (e: Exception) { throw BadBookException(tr("Metin okunamadı: ${e.message}", "The text couldn't be read: ${e.message}", "No se pudo leer el texto: ${e.message}"), e) }
    }
}
