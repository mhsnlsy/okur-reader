package app.okur.engine

import java.util.Locale

/** Result of a dictionary lookup. [headword] is the entry that matched (e.g. "succinct" for "succinctly"); [meaning] holds one line per homograph. */
class DictEntry(val headword: String, val meaning: String) {
    /** The first sense, short enough for the selection popup. */
    val short: String get() = DictionaryCore.shorten(meaning)
}

/** The lookup logic over sorted [keys] / [values] arrays (pure Kotlin, so it is tested on the JVM). */
class DictionaryCore(private val keys: Array<String>, private val values: Array<String>) {
    private fun find(word: String): String? {
        val i = java.util.Arrays.binarySearch(keys, word)
        return if (i >= 0) values[i] else null
    }

    private fun clean(raw: String) = raw.lowercase(Locale.ENGLISH).replace('’', '\'').replace('‘', '\'')
        .replace(Regex("^[^\\p{L}]+|[^\\p{L}.]+$"), "").replace(Regex("\\s+"), " ").trim().trimEnd('.')

    /** Spellings of [w] that may be the dictionary form: "ran"→(own entry), "tried"→"try", "stopped"→"stop", "boxes"→"box", "quickly"→"quick"... */
    private fun candidates(w0: String): List<String> {
        var w = w0
        if (w.endsWith("'s")) w = w.dropLast(2) else if (w.endsWith("s'")) w = w.dropLast(1)
        val out = LinkedHashSet<String>(); out += w
        fun undouble(x: String) = if (x.length > 2 && x.last() == x[x.length - 2] && x.last() !in "aeiou") out += x.dropLast(1) else Unit
        when {
            w.endsWith("ies") && w.length > 4 -> out += w.dropLast(3) + "y"
            w.endsWith("ied") && w.length > 4 -> out += w.dropLast(3) + "y"
            w.endsWith("ves") -> { out += w.dropLast(3) + "f"; out += w.dropLast(3) + "fe" }
            w.endsWith("ily") && w.length > 4 -> out += w.dropLast(3) + "y"
        }
        for ((suffix, add) in listOf("ing" to listOf("", "e"), "ed" to listOf("", "e"), "es" to listOf("", "e"), "s" to listOf(""), "ly" to listOf("", "le"),
            "er" to listOf("", "e"), "est" to listOf("", "e"), "ness" to listOf(""), "less" to listOf(""), "ful" to listOf(""), "d" to listOf(""))) {
            if (w.endsWith(suffix) && w.length > suffix.length + 2) {
                val stem = w.dropLast(suffix.length)
                for (a in add) out += stem + a
                undouble(stem)
            }
        }
        return out.toList()
    }

    private fun lookupWord(w: String, depth: Int = 0): DictEntry? {
        for (c in candidates(w)) {
            val m = find(c) ?: continue
            // "ran: (bak.) run." points to another entry
            val ref = Regex("^\\(bak\\.\\)\\s*([\\p{L}' -]+)\\.?$").find(m.trim())?.groupValues?.get(1)?.trim()?.lowercase(Locale.ENGLISH)
            if (ref != null && depth < 2) lookupWord(ref, depth + 1)?.let { return it }
            return DictEntry(c, m)
        }
        return null
    }

    fun lookup(raw: String): DictEntry? {
        val text = clean(raw)
        if (text.isEmpty() || text.length > 60) return null
        if (' ' !in text) lookupWord(text)?.let { return it }
        find(text)?.let { return DictEntry(text, it) }
        val words = text.split(' ', '-').filter { it.isNotEmpty() }
        if (words.size == 1) return lookupWord(words[0])
        if (words.size > 3) return null
        val found = words.mapNotNull { w -> lookupWord(w)?.let { w to it } }
        if (found.isEmpty()) return null
        return DictEntry(text, found.joinToString("\n") { (w, e) -> "$w: ${e.meaning.substringBefore(" ¶ ")}" })
    }

    companion object {
        fun shorten(meaning: String): String {
            var m = meaning.substringBefore(" ¶ ").trim()
            m = m.replace(Regex("^(\\([^)]*\\)\\s*)+(?=\\S)"), "").ifBlank { meaning.substringBefore(" ¶ ") }
            // a multi-word lookup keeps one line per word
            if (m.contains('\n')) return m.lines().joinToString(" · ") { it.substringBefore(';').trim() }.take(110)
            val first = m.substringBefore(';').trim().trimEnd('.', ',')
            return (if (first.length > 8) first else m).take(90)
        }

        fun lines(meaning: String): List<String> = meaning.split(" ¶ ", "\n").map { it.trim() }.filter { it.isNotEmpty() }
    }
}
