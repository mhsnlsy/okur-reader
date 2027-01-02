package app.okur.engine.weave

/** One word of the built-in word list, in the three languages. */
class Entry(val kind: Char, val tr: List<String>, val trStem: String, val hard: Boolean, val bareOnly: Boolean,
            val en: String, val enPlural: String, val es: String, val esPlural: String, val gender: Char, val flags: String) {
    /** Stays the same between versions; progress is stored under it. */
    val id = "$kind:${tr[0]}"
    val feminine get() = gender == 'f' || gender == 'F'
}

/** The forms of a Turkish noun that the weaver understands. Forms that are easily misread (possessives) are left alone. */
enum class Case { NOM, ACC, DAT, LOC, ABL }
class TrForm(val entry: Entry, val case: Case, val plural: Boolean, /** "kitabı" is both "the book" and "his book". */ val doubtful: Boolean)

object Lexicon {
    val entries: List<Entry> by lazy { parse(Lexicon::class.java.getResourceAsStream("/lexicon.txt")!!.bufferedReader().readLines()) }
    val byId by lazy { entries.associateBy { it.id } }

    fun parse(lines: List<String>): List<Entry> = lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val p = line.split(';')
        require(p.size >= 4) { line }
        val kind = p[0][0]
        val raw = p[1]
        val bare = raw.endsWith("~"); val hard = raw.endsWith("!")
        val body = raw.trimEnd('~', '!')
        val names = body.split('/').map { it.substringBefore(':') }
        val extra = p.getOrElse(4) { "" }
        val en = if (kind == 'W') p[2] else p[2].substringBefore('/')
        val es = p[3].substringBefore('/')
        Entry(kind, names, body.substringAfter(':', names[0]), hard, bare, en, p[2].substringAfter('/', "").ifEmpty { enPlural(en) }, es, p[3].substringAfter('/', "").ifEmpty { esPlural(es) },
            if (kind == 'N') extra.first() else ' ', if (kind == 'N') "" else extra)
    }

    fun enPlural(s: String) = when {
        Regex("(s|x|z|ch|sh)$").containsMatchIn(s) -> s + "es"
        Regex("[^aeiou]y$").containsMatchIn(s) -> s.dropLast(1) + "ies"
        else -> s + "s"
    }

    fun esPlural(s: String) = when {
        s.last() in "aeiouáéó" -> s + "s"
        s.last() == 'z' -> s.dropLast(1) + "ces"
        // the accent goes when the word grows by a syllable: jardín, jardines
        Regex("[áéíóú][ns]$").containsMatchIn(s) -> s.dropLast(2) + "aeiou"["áéíóú".indexOf(s[s.length - 2])] + s.last() + "es"
        else -> s + "es"
    }

    /** The adjective in the form its noun asks for. */
    fun esAdjective(a: Entry, feminine: Boolean, plural: Boolean): String {
        val one = if (feminine && a.es.endsWith("o")) a.es.dropLast(1) + "a" else a.es
        return if (!plural) one else if (one == a.es) a.esPlural else one + "s"
    }

    // ---------- Turkish ----------

    private const val VOWELS = "aıoueiöü"
    private const val BACK = "aıou"
    private val SOFT_L = setOf("kalp")

    fun lower(s: String): String {
        val b = StringBuilder(s.length)
        for (c in s) when (c) { 'I' -> b.append('ı'); 'İ' -> b.append('i'); '\u00AD' -> {}; '’' -> b.append('\''); else -> b.append(c.lowercaseChar()) }
        return b.toString()
    }

    private fun plain(c: Char) = when (c) { 'â' -> 'a'; 'î' -> 'i'; 'û' -> 'u'; else -> c }

    fun trForms(e: Entry): Map<String, TrForm> {
        val out = LinkedHashMap<String, TrForm>()
        for (s in e.tr) {
            val lastVowel = s.map(::plain).last { it in VOWELS }
            val back = lastVowel in BACK && s !in SOFT_L
            val round = lastVowel in "ouöü"
            val i = if (round) (if (back) 'u' else 'ü') else if (back) 'ı' else 'i'
            val a = if (back) 'a' else 'e'
            val open = plain(s.last()) in VOWELS
            val stem = if (e.trStem != s && e.trStem != e.tr[0]) e.trStem else soften(s, e.hard)
            val d = if (s.last() in "fstkçşhp") 't' else 'd'
            fun put(f: String, c: Case, p: Boolean, doubt: Boolean = false) { out.putIfAbsent(f, TrForm(e, c, p, doubt)) }
            put(s, Case.NOM, false)
            if (!e.bareOnly) {
                put(if (open) "${s}y$i" else "$stem$i", Case.ACC, false, !open)
                put(if (open) "${s}y$a" else "$stem$a", Case.DAT, false)
                put("$s$d$a", Case.LOC, false); put("$s$d${a}n", Case.ABL, false)
                val l = "${s}l${a}r"; val pi = if (back) 'ı' else 'i'
                put(l, Case.NOM, true); put("$l$pi", Case.ACC, true, true); put("$l$a", Case.DAT, true); put("${l}d$a", Case.LOC, true); put("${l}d${a}n", Case.ABL, true)
            }
        }
        return out
    }

    private fun soften(s: String, hard: Boolean): String {
        if (hard) return s
        val many = s.map(::plain).count { it in VOWELS } > 1
        return when {
            s.endsWith("nk") -> s.dropLast(1) + "g"
            !many -> s
            s.endsWith("k") -> s.dropLast(1) + "ğ"
            s.endsWith("p") -> s.dropLast(1) + "b"
            s.endsWith("ç") -> s.dropLast(1) + "c"
            else -> s
        }
    }
}
