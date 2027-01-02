package app.okur.engine.speech

/** Where the sentences of a page end when it is read aloud; the rules of speechCuts in reader.js (see desktop/src/engine/spoken.js). */
object SpokenText {
    private val TITLES = "Dr Prof Doç Yrd Öğr Av Hz Sn St Mr Mrs Ms Sr Sra Srta Dra Gen Alb Yzb Bnb Tğm Müh Mim Uzm Mah Cad Sok Apt Ltd Alm İng Fr Osm Bkz bkz Bk bk Krş krş Çev çev Haz haz Ed ed Örn örn Dn dn cf".split(' ').toSet()
    private val NUMBERED = "No no Nr nr Vol vol Fig fig pp ss sf".split(' ').toSet()
    private val INITIALS = Regex("""\p{L}(\.\p{L})*""")
    private val ORDINAL = Regex("""[IVX]+|\d{1,2}""")
    private val DIVIDED = Regex("""(\p{L})[-\u00AD][ \t]*\R\s*(\p{Ll})""")
    private val SPACE = Regex("""\s+""")
    private const val END = ".!?…"
    private const val CLOSE = "$END”\"’')]»›"
    private const val OPEN = "“\"‘'([«‹—–-"
    private const val MAX = 600

    private fun shortened(word: String, next: Char): Boolean = when {
        INITIALS.matches(word) -> true
        ORDINAL.matches(word) -> !next.isDigit()
        else -> word in TITLES || (next.isDigit() && word in NUMBERED)
    }

    fun cuts(text: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        fun add(end: Int) {
            while (start < end && text[start].isWhitespace()) start++
            while (end - start > MAX) {
                var c = text.lastIndexOf(' ', start + MAX); if (c <= start) c = start + MAX
                out += start until c; start = c
                while (start < end && text[start].isWhitespace()) start++
            }
            var e = end; while (e > start && text[e - 1].isWhitespace()) e--
            if (e > start) out += start until e
            start = end
        }
        var i = 0
        while (i < text.length) {
            if (text[i] !in END) { i++; continue }
            var k = i + 1
            while (k < text.length && text[k] in CLOSE) k++
            if (k < text.length && !text[k].isWhitespace()) { i = k; continue }
            var m = k
            while (m < text.length && (text[m].isWhitespace() || text[m] in OPEN)) m++
            val next = text.getOrNull(m)
            var goesOn = next != null && next.isLowerCase()
            if (!goesOn && next != null && k == i + 1 && text[i] == '.') {
                var w = i; while (w > start && !text[w - 1].isWhitespace()) w--
                while (text[w] in OPEN) w++
                goesOn = shortened(text.substring(w, i), next)
            }
            if (!goesOn) add(k)
            i = k
        }
        add(text.length)
        return out
    }

    /** The words as they are said: a word divided at the end of a line is one word again. */
    fun said(s: String): String = s.replace(DIVIDED, "$1$2").replace(SPACE, " ").trim()
}
