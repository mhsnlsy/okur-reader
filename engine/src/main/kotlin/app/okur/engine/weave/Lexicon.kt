package app.okur.engine.weave

/** One word of the built-in word list, in the three languages. N noun, V verb, A adjective, W anything that never changes its form. */
class Entry(val kind: Char, val tr: List<String>, val trStem: String, val hard: Boolean, val bareOnly: Boolean,
            val en: String, val enPlural: String, val es: String, val esPlural: String, val gender: Char, val flags: String, /** Place in the list, the most useful word first. */ val rank: Int) {
    /** Stays the same between versions; progress is stored under it. */
    val id = "$kind:${tr[0]}"
    val feminine get() = gender == 'f' || gender == 'F'
}

/** The forms of a Turkish noun that the weaver understands. Forms that are easily misread (possessives) are left alone. */
enum class Case { NOM, ACC, DAT, LOC, ABL }
/** A finite form or the infinitive of a Turkish verb with what stands for it in the other languages. */
class VerbForm(val entry: Entry, val tense: String, val es: String, val en: String)
/** An English past form; it is only woven after a pronoun, which settles the person. */
class EnPast(val entry: Entry, val he: String, val i: String, val we: String, val they: String)
class TrForm(val entry: Entry, val case: Case, val plural: Boolean, /** "kitabı" is both "the book" and "his book". */ val doubtful: Boolean)

object Lexicon {
    val entries: List<Entry> by lazy { parse(Lexicon::class.java.getResourceAsStream("/lexicon.txt")!!.bufferedReader().readLines()) }
    val byId by lazy { entries.associateBy { it.id } }

    fun parse(lines: List<String>): List<Entry> = lines.filter { it.isNotBlank() && !it.startsWith("#") }.mapIndexed { rank, line ->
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
            if (kind == 'N') extra.first() else ' ', if (kind == 'N') "" else extra, rank)
    }

    private fun verbLines(kind: String) = Lexicon::class.java.getResourceAsStream("/verbs.tsv")!!.bufferedReader().lineSequence().map { it.split('\t') }.filter { it[0] == kind }
    /** Turkish verb forms, "yardım etti" included. */
    val verbs: Map<String, VerbForm> by lazy {
        val out = HashMap<String, VerbForm>(20000)
        for (p in verbLines("T")) byId["V:" + p[2]]?.let { out.putIfAbsent(p[1], VerbForm(it, p[3], p[4], p[5])) }
        out
    }
    /** English past forms that belong to one verb of the list only. */
    val pasts: Map<String, EnPast> by lazy { verbLines("E").groupBy { it[1] }.filter { (_, l) -> l.size == 1 }.mapNotNull { (w, l) -> val p = l[0]; byId["V:" + p[3]]?.let { w to EnPast(it, p[4], p[5], p[6], p[7]) } }.toMap() }
    val infinitives: Map<String, Pair<Entry, String>> by lazy { verbLines("E").groupBy { it[2] }.filter { (_, l) -> l.size == 1 }.mapNotNull { (w, l) -> byId["V:" + l[0][3]]?.let { w to (it to l[0][8]) } }.toMap() }

    /** The groups the reader sees. */
    val LEVELS = listOf(250, 600, 1050)
    fun level(e: Entry) = LEVELS.indexOfFirst { e.rank < it }.let { if (it < 0) LEVELS.size else it }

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
        val m = a.es
        val one = if (!feminine) m else when {
            m.endsWith("o") -> m.dropLast(1) + "a"
            m.endsWith("dor") || m == "español" -> m + "a"
            m.endsWith("és") -> m.dropLast(2) + "esa"
            m == "alemán" -> "alemana"
            else -> m
        }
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
