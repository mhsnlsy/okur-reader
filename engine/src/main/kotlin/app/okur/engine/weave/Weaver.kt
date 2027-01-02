package app.okur.engine.weave

import app.okur.engine.BookMeta
import app.okur.engine.HtmlProcessor
import app.okur.engine.Hyphenator
import app.okur.engine.ReflowBook
import app.okur.engine.local
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

enum class Pace(/** Words of text between two new words in a whole book. */ val gap: Int, /** New words in a very short text. */ val few: Int, val capStart: Float, val capEnd: Float) {
    SLOW(250, 8, .12f, .25f), MEDIUM(150, 12, .18f, .40f), FAST(80, 20, .28f, .65f)
}

/** From word [word] of the original on, the book goes at [pace]; [ease] also takes back the words met last. */
@Serializable data class Step(val word: Int, val pace: Pace, val ease: Boolean = false)

/** Everything that decides how a book is woven. The same plan always gives the same text. */
@Serializable data class WeavePlan(val source: String, val target: String, val steps: List<Step>, val known: List<String> = emptyList(), val hidden: List<String> = emptyList()) {
    fun toJson() = Json.encodeToString(this)
    companion object { fun parse(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<WeavePlan>(it) }.getOrNull() } }
}

/** A foreign word on the page: where it stands in the woven chapter. */
class Spot(val offset: Int, val ids: List<String>)
/** A changed stretch of a chapter: [from], [len] in the original text, [to], [size] in the woven one. */
internal class Seg(val from: Int, val len: Int, val to: Int, val size: Int)

class WovenChapter internal constructor(val html: ByteArray?, val spots: List<Spot>, private val segs: List<Seg>, val firstWord: Int, private val wordStarts: IntArray) {
    fun toOriginal(offset: Int): Int {
        val s = segs.lastOrNull { it.to <= offset } ?: return offset
        return if (offset < s.to + s.size) s.from else offset - (s.to + s.size) + s.from + s.len
    }
    fun toWoven(offset: Int): Int {
        val s = segs.lastOrNull { it.from <= offset } ?: return offset
        return if (offset < s.from + s.len) s.to else offset - (s.from + s.len) + s.to + s.size
    }
    /** Number of the word of the whole original text that stands at a woven offset. */
    fun wordAt(offset: Int): Int { val o = toOriginal(offset); val i = wordStarts.binarySearch(o); return firstWord + if (i >= 0) i else -i - 1 }
}

class WeaveResult(val chapters: List<WovenChapter>, /** In the order the reader meets them. */ val introduced: List<String>, val words: Int, val share: Float)

/**
 * Lets words of another language seep into a book. It works on the device with the built-in word list: nothing is sent anywhere.
 * A word is replaced only where the sentence around it stays readable; whatever is doubtful stays as the author wrote it.
 */
class Weaver(private val plan: WeavePlan) {
    private val turkish = plan.source == "tr"
    private val spanish = plan.target == "es"
    private val usable = Lexicon.entries.filter { !(it.kind == 'W' && !turkish && "-e" in it.flags) && !(it.kind == 'W' && it.id in plan.hidden) && it.id !in plan.hidden }

    private val nouns = HashMap<String, TrForm>()
    private val adjectives = HashMap<String, Entry>()
    /** Fixed words and phrases by their first word. */
    private val fixed = HashMap<String, MutableList<Pair<List<String>, Entry>>>()

    init {
        fun phrase(text: String, e: Entry) { val w = text.split(' '); fixed.getOrPut(w[0]) { ArrayList() }.add(w to e) }
        for (e in usable) when (e.kind) {
            'N' -> if (turkish) {
                if (' ' in e.tr[0]) phrase(e.tr[0], e) else Lexicon.trForms(e).forEach { (f, v) -> if (f !in DENY) nouns.putIfAbsent(f, v) }
            } else if (' ' !in e.en && e.en !in EN_SKIP) { nouns.putIfAbsent(e.en, TrForm(e, Case.NOM, false, false)); nouns.putIfAbsent(e.enPlural, TrForm(e, Case.NOM, true, false)) }
            'A' -> if (turkish) e.tr.forEach { adjectives.putIfAbsent(it, e) } else adjectives.putIfAbsent(e.en, e)
            else -> (if (turkish) e.tr else e.en.split('/').map { it.lowercase() }).forEach { phrase(it, e) }
        }
        // a base form wins over an inflected form of another word
        if (turkish) for (e in usable) if (e.kind == 'N') e.tr.forEach { if (' ' !in it) nouns[it] = TrForm(e, Case.NOM, false, false) }
        fixed.values.forEach { l -> l.sortByDescending { it.first.size } }
    }

    private class Token(val node: Int, val start: Int, val end: Int, val text: String, val low: String, val cap: Boolean, /** Nothing but a space before it. */ val joined: Boolean, val clause: Boolean, val sentence: Boolean, /** Part of a word written with a hyphen. */ val tied: Boolean)
    private class Hit(val from: Int, val to: Int, val text: String, val ids: List<String>)

    private fun tokens(nodes: List<TextNode>): List<Token> {
        val out = ArrayList<Token>()
        var gap = "\n"
        nodes.forEachIndexed { n, node ->
            val t = node.wholeText
            var at = 0
            for (m in WORD.findAll(t)) {
                val g = gap + t.substring(at, m.range.first); gap = ""
                val low = if (turkish) Lexicon.lower(m.value) else m.value.replace("\u00AD", "").replace('’', '\'').lowercase()
                out += Token(n, m.range.first, m.range.last + 1, m.value, low, m.value[0].isUpperCase(), g.isNotEmpty() && g.all { it == ' ' || it == '\n' || it == '\t' || it == '\r' } && out.isNotEmpty() && out.last().node == n,
                    out.isEmpty() || g.any { it in ".!?…:;,()—–“”\"«»[]" }, out.isEmpty() || g.any { it in ".!?…:—–“\"«" }, (g == "-" && out.isNotEmpty()) || t.getOrNull(m.range.last + 1) == '-')
                at = m.range.last + 1
            }
            gap += t.substring(at)
        }
        return out
    }

    private val names = HashSet<String>()
    /** Always written with a capital: the people and places of the book. */
    private val people = HashSet<String>()
    private val active = LinkedHashSet<String>()

    private fun isName(t: Token) = t.cap && (!t.sentence || t.low in names)
    private fun on(e: Entry, want: Set<String>?) = want == null || e.id in want

    // ---------- finding ----------

    /** The word list entry the token [i] belongs to, whatever stands around it: this is what is counted and introduced. */
    private fun base(ts: List<Token>, i: Int): Entry? {
        val h = hit(ts, i, null) ?: return null
        return Lexicon.byId[h.ids.last()]
    }

    /** What may be put in place of the words from [i] on. [want]: only these entries are switched on; null: all of them. */
    private fun hit(ts: List<Token>, i: Int, want: Set<String>?): Hit? {
        val t = ts[i]
        if (isName(t) || t.tied) return null
        phrase(ts, i, want)?.let { return it }
        return if (turkish) turkishNoun(ts, i, want) else englishNoun(ts, i, want)
    }

    private fun phrase(ts: List<Token>, i: Int, want: Set<String>?): Hit? {
        for ((w, e) in fixed[ts[i].low].orEmpty()) {
            if (i + w.size > ts.size || w.indices.any { k -> ts[i + k].low != w[k] || (k > 0 && !ts[i + k].joined) }) continue
            val next = ts.getOrNull(i + w.size)
            if ('^' in e.flags && (if (turkish) !ts[i].clause else false)) continue
            if (e.es == "después" && !ts[i].clause) continue
            if ('p' in e.flags && !turkish && next != null && !next.clause) continue
            if ('n' in e.flags && (next?.takeIf { it.joined }?.low in DIGITS || (!ts[i].clause && ts[i - 1].low in DIGITS))) return null
            // "iki" before a known noun belongs to the noun
            if ('n' in e.flags && next != null && next.joined) noun(ts, i, want)?.let { return it }
            if (!on(e, want)) continue
            val text = if (e.kind == 'N') (if (spanish) e.es else e.en) else if (spanish) e.es else e.en.substringBefore('/')
            return Hit(i, i + w.size, cased(ts[i], text), listOf(e.id))
        }
        return null
    }

    private fun noun(ts: List<Token>, i: Int, want: Set<String>?) = if (turkish) turkishNoun(ts, i, want) else englishNoun(ts, i, want)

    /** Keeps the capital at the start of a sentence; "I" has one everywhere. */
    private fun cased(t: Token, s: String) = if (t.cap) s.replaceFirstChar { it.uppercaseChar() } else s

    private fun safeBefore(ts: List<Token>, i: Int): Boolean {
        if (ts[i].clause) return true
        val p = ts[i - 1]
        return p.low in SAFE || CONVERB.containsMatchIn(p.low) || (p.cap && "'" !in p.low && (p.low in people || (!p.sentence && !p.low.endsWith("n"))))
    }
    private fun genitiveBefore(ts: List<Token>, i: Int) = !ts[i].clause && ts[i - 1].low.let { it !in SAFE && it != "için" && Regex("[ıiuü]n$").containsMatchIn(it) }

    private fun turkishNoun(ts: List<Token>, i: Int, want: Set<String>?): Hit? {
        var j = i
        fun step(): Boolean { j++; return j < ts.size && ts[j].joined && !isName(ts[j]) }
        var det = ""
        var number: Entry? = null
        val first = ts[i].low
        if (first in DEMONSTRATIVE || first == "her" || first == "bir") { det = first; if (!step()) return null }
        else fixed[first]?.firstOrNull { 'n' in it.second.flags && it.first.size == 1 }?.let { if (on(it.second, want)) { number = it.second; if (!step()) return null } }
        val adjs = ArrayList<Entry>()
        while (adjs.size < 2) { val a = adjectives[ts[j].low] ?: break; if (j + 1 >= ts.size || !ts[j + 1].joined) break; adjs += a; if (!step()) return null }
        if (ts[j].low == "bir" && adjs.isNotEmpty() && det.isEmpty() && number == null) { det = "bir"; if (!step()) return null }
        val form = nouns[ts[j].low] ?: return null
        val e = form.entry
        val end = j + 1
        // a colour or size alone: in the form its noun will have
        if (!on(e, want)) {
            val a = adjs.singleOrNull()?.takeIf { on(it, want) && want != null && adjectives[first] != null } ?: return null
            return Hit(i, i + 1, cased(ts[i], if (spanish) Lexicon.esAdjective(a, e.feminine, form.plural) else a.en), listOf(a.id))
        }
        if (adjs.any { !on(it, want) }) return null
        val safe = safeBefore(ts, i)
        val many = form.plural || number != null
        val next = ts.getOrNull(end)?.takeIf { it.joined }
        if (next?.low == "ki") return null
        val ids = listOfNotNull(number?.id) + adjs.map { it.id } + e.id
        val core = core(e, adjs, many)
        val article: String
        if (det.isNotEmpty()) {
            // "garip bir kapı": the article stays Turkish when an unknown word stands before it
            if (det == "bir" && first == "bir" && !safe) return null
            article = determiner(det, e, many)
        } else if (number != null) article = (if (spanish) number!!.es else number!!.en)
        else when {
            form.case == Case.NOM -> article = if (ts[i].clause && e.id !in NO_ARTICLE && (verbLike(next) || e.id in PEOPLE || !POSSESSED.containsMatchIn(next!!.low))) definite(e, many) else ""
            !safe || genitiveBefore(ts, i) -> { if (form.case == Case.ACC && !form.doubtful && !genitiveBefore(ts, i)) return Hit(i, end, cased(ts[i], core), ids); return null }
            else -> article = definite(e, many)
        }
        val phrase = (if (article.isEmpty()) core else "$article $core").let { withCase(it, form.case, e) }
        return Hit(i, end, cased(ts[i], phrase), ids)
    }

    /** "Kapı açıldı", but not "kapı kolu": the article only goes before something that looks like a verb or ends the clause. */
    private fun verbLike(next: Token?) = next == null || Regex("([dt][ıiuü]|m[ıiuü]ş|yor|yordu|mıştı|mişti|muştu|müştü|[dt][ıiuü]ler|[dt][ıiuü]lar)$").containsMatchIn(next.low)

    private fun englishNoun(ts: List<Token>, i: Int, want: Set<String>?): Hit? {
        var j = i
        fun step(): Boolean { j++; return j < ts.size && ts[j].joined && !isName(ts[j]) }
        var det = ""
        var number: Entry? = null
        val first = ts[i].low
        if (first in EN_DET) { det = first; if (!step()) return null }
        else fixed[first]?.firstOrNull { 'n' in it.second.flags && it.first.size == 1 }?.let { if (on(it.second, want)) { number = it.second; if (!step()) return null } }
        val adjs = ArrayList<Entry>()
        while (adjs.size < 2) { val a = adjectives[ts[j].low] ?: break; if (j + 1 >= ts.size || !ts[j + 1].joined) break; adjs += a; if (!step()) return null }
        val form = nouns[ts[j].low] ?: return null
        val e = form.entry
        if (!on(e, want) || adjs.any { !on(it, want) }) return null
        val end = j + 1
        val next = ts.getOrNull(end)?.takeIf { it.joined }
        // "the door handle": the first noun only describes the second
        if (next != null && next.low !in EN_AFTER && !next.low.endsWith("ed")) return null
        if (det.isEmpty() && number == null) {
            val p = ts.getOrNull(i - 1)?.takeIf { ts[i].joined && !ts[i].clause } ?: return null
            if (p.low !in EN_BEFORE && !(p.low !in EN_AFTER && determined(ts, i - 1) && e.en !in EN_VERBY)) return null
        }
        val many = form.plural || number != null
        val article = when { det.isNotEmpty() -> determiner(det, e, many); number != null -> number!!.es; else -> "" }
        val core = core(e, adjs, many)
        return Hit(i, end, cased(ts[i], if (article.isEmpty()) core else "$article $core"), listOfNotNull(number?.id) + adjs.map { it.id } + e.id)
    }

    private fun determined(ts: List<Token>, i: Int): Boolean { var k = i; var n = 0; while (k >= 0 && n < 3) { if (ts[k].low in EN_BEFORE) return true; if (ts[k].clause || ts[k].low in EN_AFTER) return false; k--; n++ }; return false }

    // ---------- writing ----------

    private fun core(e: Entry, adjs: List<Entry>, many: Boolean): String =
        if (spanish) (listOf(if (many) e.esPlural else e.es) + adjs.map { Lexicon.esAdjective(it, e.feminine, many) }).joinToString(" ")
        else (adjs.map { it.en } + if (many) e.enPlural else e.en).joinToString(" ")

    private fun definite(e: Entry, many: Boolean) = when {
        !spanish -> "the"
        many -> if (e.feminine) "las" else "los"
        else -> if (e.gender == 'f') "la" else "el"
    }

    private fun determiner(d: String, e: Entry, many: Boolean): String {
        val f = e.feminine
        if (!spanish) return when (d) { "bir" -> "a"; "her" -> "every"; "o" -> if (many) "those" else "that"; else -> if (many) "these" else "this" }
        return when (d) {
            "bir", "a", "an" -> if (e.gender == 'f') "una" else "un"
            "her", "every" -> "cada"
            "the" -> definite(e, many)
            "o", "that", "those" -> if (many) (if (f) "aquellas" else "aquellos") else if (e.gender == 'f') "aquella" else "aquel"
            else -> if (many) (if (f) "estas" else "estos") else if (e.gender == 'f') "esta" else "este"
        }
    }

    private fun withCase(s: String, c: Case, e: Entry): String {
        var t = s
        if (!spanish) {
            if (e.en == e.enPlural && t.startsWith("a ")) t = t.drop(2)
            if (t.startsWith("a ") && t[2] in "aeiou" && !t.startsWith("a uni") && !t.startsWith("a one") || t.startsWith("a hour")) t = "an" + t.drop(1)
        }
        return when (c) {
            Case.NOM -> t
            Case.ACC -> if (spanish && e.id in PEOPLE) "a $t" else t
            Case.DAT -> if (spanish) "a $t" else "to $t"
            Case.LOC -> if (spanish) "en $t" else if (e.en in EN_ON) "on $t" else if (e.en in EN_AT) "at $t" else "in $t"
            Case.ABL -> if (spanish) "de $t" else "from $t"
        }.let { if (spanish) it.replace(Regex("^a el "), "al ").replace(Regex("^de el "), "del ") else it }
    }

    // ---------- the book ----------

    private class Block(val nodes: List<TextNode>, val starts: IntArray)
    private class Parsed(val doc: Document, val blocks: List<Block>, val length: Int)

    private fun size(s: String) = s.count { it != Hyphenator.SOFT && it != '\r' }

    private fun parse(bytes: ByteArray, xhtml: Boolean): Parsed {
        val doc = HtmlProcessor.parse(bytes, xhtml)
        doc.outputSettings().prettyPrint(false)
        val body = doc.getAllElements().firstOrNull { it.local() == "body" } ?: doc.body()
        val blocks = ArrayList<Block>()
        var at = 0
        var run = ArrayList<TextNode>(); var starts = ArrayList<Int>()
        fun flush() { if (run.isNotEmpty()) blocks += Block(run, starts.toIntArray()); run = ArrayList(); starts = ArrayList() }
        fun walk(n: Node, skip: Boolean) {
            if (n is TextNode) { if (!skip) { run.add(n); starts.add(at) }; at += size(n.wholeText) }
            else if (n is Element) {
                val name = n.local()
                if (name == "script" || name == "style") return
                val block = name in BLOCKS
                if (block) flush()
                val off = skip || name in KEEP
                n.childNodes().toList().forEach { walk(it, off) }
                if (block) flush()
            }
        }
        body.childNodes().toList().forEach { walk(it, false) }
        flush()
        return Parsed(doc, blocks, at)
    }

    fun weave(book: ReflowBook): WeaveResult {
        val parsed = book.chapters.map { p -> book.read(p)?.let { parse(it, book.xhtml) } }
        val tokens = parsed.map { c -> c?.blocks.orEmpty().map { tokens(it.nodes) } }
        val total = tokens.sumOf { c -> c.sumOf { it.size } }

        val lower = HashMap<String, Int>(); val capital = HashMap<String, Int>()
        for (c in tokens) for (b in c) for (t in b) if (!t.cap) lower.merge(t.low, 1, Int::plus) else if (!t.sentence) capital.merge(t.low, 1, Int::plus)
        people.clear(); val seen = HashMap<String, Int>()
        for (c in tokens) for (b in c) for (t in b) if (t.cap) seen.merge(t.low, 1, Int::plus)
        seen.forEach { (w, n) -> if (n > 1 && w !in lower && w !in nouns && w !in adjectives && w !in fixed) people += w }
        names.clear(); capital.forEach { (w, n) -> if (n >= (lower[w] ?: 0)) names += w }

        val counts = HashMap<String, Int>()
        for (c in tokens) for (b in c) { var i = 0; while (i < b.size) { base(b, i)?.let { counts.merge(it.id, 1, Int::plus) }; i++ } }
        val least = if (total < 30) Int.MAX_VALUE else if (total > 15000) 4 else if (total > 3000) 3 else if (total > 250) 2 else 1

        active.clear(); active += plan.known.filter { it in Lexicon.byId && it !in plan.hidden }
        val introduced = ArrayList<String>()
        val steps = plan.steps.sortedBy { it.word }.toMutableList()
        var pace = steps.firstOrNull()?.pace ?: Pace.SLOW
        fun gap() = minOf(pace.gap, maxOf(12, total / pace.few))
        fun ranked(): Set<String> = counts.entries.filter { it.value >= least }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take((total / gap() * 1.5f).toInt() + 6).map { it.key }.toSet()
        var wanted = ranked()
        var nextNew = minOf(25, total / 12)
        var share = 0f
        var word = 0
        var foreign = 0

        val chapters = parsed.mapIndexed { c, p ->
            if (p == null) return@mapIndexed WovenChapter(null, emptyList(), emptyList(), word, IntArray(0))
            val segs = ArrayList<Seg>(); val spots = ArrayList<Spot>()
            val first = word
            val wordStarts = ArrayList<Int>()
            var grown = 0
            p.blocks.forEachIndexed { bi, block ->
                val ts = tokens[c][bi]
                val pieces = HashMap<Int, MutableList<Hit>>()
                for (t in ts) wordStarts += block.starts[t.node] + size(block.nodes[t.node].wholeText.substring(0, t.start))
                var i = 0
                while (i < ts.size) {
                    while (steps.isNotEmpty() && steps[0].word <= word) {
                        val s = steps.removeAt(0)
                        if (pace != s.pace) { pace = s.pace; wanted = ranked() }
                        if (s.ease) { val drop = introduced.filter { it in active }.let { l -> l.takeLast((l.size * .4f).toInt().coerceAtLeast(if (l.isEmpty()) 0 else 1)) }; active -= drop.toSet(); introduced -= drop.toSet(); nextNew = maxOf(nextNew, word + gap() * 2) }
                    }
                    if (word >= nextNew) {
                        val cap = pace.capStart + (pace.capEnd - pace.capStart) * word / total.coerceAtLeast(1)
                        if (share < cap) base(ts, i)?.takeIf { it.id !in active && it.id in wanted }?.let { active += it.id; introduced += it.id; nextNew = word + gap() }
                    }
                    val h = if (active.isEmpty()) null else hit(ts, i, active)
                    val used = if (h == null) 1 else h.to - h.from
                    if (h != null) { pieces.getOrPut(ts[i].node) { ArrayList() }.add(h); foreign += used }
                    repeat(used) { share += ((if (h != null) 1f else 0f) - share) * .006f }
                    word += used; i += used
                }
                block.nodes.forEachIndexed { n, node ->
                    val list = pieces[n] ?: return@forEachIndexed
                    val text = node.wholeText
                    var at = 0
                    for (h in list) {
                        val a = ts[h.from].start; val b = ts[h.to - 1].end
                        if (a > at) node.before(TextNode(text.substring(at, a)))
                        val old = text.substring(a, b)
                        node.before(Element("span").attr("data-pd", h.ids.joinToString("|")).attr("data-t", old.replace("\u00AD", "")).attr("lang", plan.target).appendChild(TextNode(h.text)))
                        val from = block.starts[n] + size(text.substring(0, a))
                        segs += Seg(from, size(old), from + grown, h.text.length)
                        spots += Spot(from + grown, h.ids)
                        grown += h.text.length - size(old)
                        at = b
                    }
                    if (at < text.length) node.before(TextNode(text.substring(at)))
                    node.remove()
                }
            }
            WovenChapter(p.doc.outerHtml().toByteArray(), spots, segs, first, wordStarts.toIntArray())
        }
        return WeaveResult(chapters, introduced, total, foreign.toFloat() / total.coerceAtLeast(1))
    }

    companion object {
        private val WORD = Regex("\\p{L}[\\p{L}\\p{M}\u00AD]*(?:['’][\\p{L}\\p{M}\u00AD]+)?")
        private val BLOCKS = setOf("p", "div", "ul", "ol", "li", "table", "tr", "td", "th", "blockquote", "section", "article", "aside", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "dl", "dt", "dd", "figure", "header", "footer", "nav", "hr", "br")
        private val KEEP = setOf("h1", "h2", "h3", "h4", "h5", "h6", "a", "pre", "code", "sup", "sub", "nav", "svg", "math", "ruby")
        /** Forms that are also another everyday word. */
        private val DENY = setOf("dişi", "ayda", "aydan", "aya", "gözde", "sıra", "buza", "ona", "onu", "onda", "ondan", "yazı", "yaza", "ada'ya", "suda", "ala", "kana", "ete", "tuza", "ine", "ipe", "güne", "kaleme", "dere", "kurda", "ağa", "ela", "anneye", "askere", "topa", "yola", "başa", "sise", "yıla", "kışa")
        private val DEMONSTRATIVE = setOf("bu", "şu", "o")
        private val SAFE = setOf("adam", "kadın", "çocuk", "kız", "ben", "sen", "biz", "onlar", "herkes", "sonra", "hemen", "ve", "ama", "yine", "artık", "şimdi", "bugün", "dün", "yarın", "burada", "orada", "ki", "de", "da", "birden", "yavaşça", "hep", "önce", "tekrar",
            "ona", "onu", "bana", "beni", "sana", "seni", "bize", "bizi", "onlara", "onları", "belki", "sadece", "yalnızca", "çünkü", "fakat", "birlikte", "kendi", "kimse", "hiç", "hâlâ", "hala", "nihayet", "sonunda", "sessizce", "biri", "birisi")
        private val DIGITS = setOf("bir", "iki", "üç", "dört", "beş", "altı", "yedi", "sekiz", "dokuz", "on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan", "yüz", "bin", "buçuk", "hundred", "thousand", "million")
        private val CONVERB = Regex("([ıiuü]p|[ae]r[ae]k|[ıiuü]nc[ae])$")
        private val POSSESSED = Regex("s?[ıiuü](n[ıiuü]n|n[ıiuü]|nd[ae]n?|n[ae]|yl[ae])?$")
        /** Too many meanings in English. */
        private val EN_SKIP = setOf("second", "glass", "glasses", "letter", "square", "orange", "present", "nail", "fly", "well", "number", "step", "wood")
        /** Family members are spoken of like names. */
        private val NO_ARTICLE = setOf("N:kardeş", "N:anne", "N:baba", "N:dede", "N:amca", "N:teyze", "N:insan")
        private val PEOPLE = setOf("N:adam", "N:kadın", "N:çocuk", "N:bebek", "N:oğlan", "N:kız", "N:doktor", "N:hemşire", "N:öğretmen", "N:öğrenci", "N:polis", "N:asker", "N:garson", "N:avukat", "N:ressam", "N:kral", "N:kraliçe", "N:hırsız", "N:katil", "N:düşman", "N:misafir", "N:arkadaş", "N:komşu", "N:yabancı", "N:yolcu", "N:şoför", "N:başkan")
        private val EN_ON = setOf("table", "chair", "bed", "wall", "roof", "road", "street", "avenue", "bridge", "island", "stairs", "carpet", "balcony", "plate", "page", "bench", "beach", "pier", "bicycle", "telephone", "television", "hill", "mountain", "farm", "floor", "tree", "ship", "train", "bus", "plane", "week", "day")
        private val EN_AT = setOf("station", "door", "school", "university", "window", "night", "corner")
        private val EN_DET = setOf("the", "a", "an", "this", "that", "these", "those", "every")
        private val EN_BEFORE = setOf("the", "a", "an", "this", "that", "these", "those", "every", "my", "your", "his", "her", "its", "our", "their", "some", "any", "no", "another", "each", "of", "two", "three", "four", "five", "ten", "many", "few", "with", "without", "by", "for", "from", "into", "in", "on")
        private val EN_AFTER = ("and or but nor so than as if when while because that which who whom whose where of in on at to from with without by for into onto over under behind beside near through across between before after during until since about against along around inside outside up down off out back away again too also now then here there " +
            "is was are were be been had has have did does do will would could can should might must may not never always still only just already soon he she it they we you i him her them us me his their the a an this said asked told went came stood sat took gave made got saw felt knew thought found left kept held ran fell rose grew began broke spoke heard lay led lost met paid put read rang sang sent set shook shone shut slept stuck swung threw woke wore wrote became brought built bought caught drew drove fled flew hung " +
            "looks seems comes goes makes takes gives stands sits says knows wants like").split(' ').toSet()
        private val EN_VERBY = setOf("water", "fire", "book", "ring", "smile", "kiss", "light", "love", "fear", "cage", "park", "name", "colour", "question", "answer", "dream", "sleep", "smoke", "step", "fly", "ship", "land", "sand", "nail", "play", "present", "square", "orange", "well", "lie", "snow", "rain", "fish", "bear", "hope", "box", "glass", "paper", "picture", "story", "page", "wave", "field", "storm", "tower", "promise", "time", "end", "train", "map", "salt", "hammer", "iron")

        /** "tr", "en", or "" when the book is in neither. The text decides; files are often labelled wrongly. */
        fun language(sample: String, label: String): String {
            val w = Regex("\\p{L}+").findAll(sample.take(20000)).map { Lexicon.lower(it.value) }.toList()
            val t = w.count { it in setOf("bir", "ve", "bu", "da", "de", "için", "ama", "gibi", "çok", "ne", "daha", "ile", "sonra", "kadar") }
            val e = w.count { it in setOf("the", "and", "of", "to", "was", "he", "that", "ın", "in", "it", "his", "with", "she", "had") }
            return when { t + e < 3 -> label.take(2).lowercase().takeIf { it == "tr" || it == "en" }.orEmpty(); t > e -> "tr"; e > t -> "en"; else -> "" }
        }
    }
}

/** A book as the reader sees it: the chapters come woven, everything else straight from the file. */
class WovenBook(private val inner: ReflowBook, val plan: WeavePlan) : ReflowBook by inner {
    val result = Weaver(plan).weave(inner)
    override val meta: BookMeta get() = inner.meta
    override fun read(path: String): ByteArray? = inner.chapters.indexOf(path).let { i -> if (i >= 0) result.chapters[i].html else inner.read(path) }
}
