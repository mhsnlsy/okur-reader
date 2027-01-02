package app.okur.engine.places

/** Where a name stands in the book, as in every other location of the app: chapter and offsets of [app.okur.engine.TextIndex]. */
data class Mention(val chapter: Int, val start: Int, val end: Int)

/** A name that may be a place. [place] and [person] add up what the sentences around it say. */
class Candidate(val key: String, base: String, name: String, val kind: PlaceKind?, val cueWord: String) {
    var base = base; private set
    var name = name; private set
    /** A heading writes a name in capitals; the spelling of the running text is the one to show and to ask for. */
    fun respell(b: String, n: String) { if (base != b && loud(base) && !loud(b)) { base = b; name = n } }
    private fun loud(s: String) = s.length > 2 && s.none { it.isLowerCase() }
    /** A title, a people, a given name, an author or an ordinary word of this book: never a place, whatever village carries that name. */
    var never = false
    val mentions = ArrayList<Mention>()
    /** Mentions that only begin a sentence, where every word has a capital. */
    var lone = 0
    /** Nothing but the beginnings of sentences speaks for it: an ordinary word, which is never looked up. */
    val isWord get() = kind == null && place == 0f && lone == mentions.size && !KnownPlaces.has(base)
    var place = 0f
    var person = 0f
    /** Somebody rather than somewhere. */
    val isPerson get() = kind == null && (never || person >= 1.5f && person > place * 1.2f)
}

/**
 * Finds names of places in the text itself, on the device. Nothing is looked up here: capital letters, endings ("'da", "'daki"), words such as
 * "istasyonu" and the verbs around a name decide what is worth asking about.
 */
class PlaceFinder(private val texts: List<String>, /** Off only in tests, to see what the rules are worth without the list. */ private val list: Boolean = true) {
    private class Word(val start: Int, val end: Int, val base: String, val suffix: String, val first: Boolean, val gap: String) {
        val capital get() = base[0].isUpperCase()
        val folded = PlaceNames.fold(base)
        /** "Arthur's Seat", "King's Cross": the ending belongs to the name when another capital follows. */
        val possessive get() = suffix == "s"
        /** All in capitals, as in a heading. */
        val loud get() = base.length > 2 && base.none { it.isLowerCase() }
    }
    private val capitalInside = HashSet<String>()
    /** Words the book also writes small, on top of the usual beginnings of sentences. */
    private val small = HashSet(BEGINNINGS)

    /** How often the book writes a word small, and the names of authors ("Uzunçarşılı, İ. H.", "H. İnalcık"). */
    private val smallCount = HashMap<String, Int>()
    private val authors = HashSet<String>()

    private fun authors(list: List<Word>) {
        fun initial(k: Int) = k in list.indices && list[k].capital && list[k].base.length <= 2 && list.getOrNull(k + 1)?.gap?.startsWith(".") != false
        for ((i, x) in list.withIndex()) {
            if (!x.capital || x.base.length < 3 || x.suffix.isNotEmpty() || KnownPlaces.has(x.base)) continue
            val next = list.getOrNull(i + 1)
            val listed = next != null && next.capital && next.gap.startsWith(",") && next.gap.isNotBlank() && '\n' !in next.gap && (initial(i + 1) || FROM_THERE.matches(x.folded))
            if (listed || x.gap == ". " && initial(i - 1)) authors += x.folded
        }
    }

    fun find(): List<Candidate> {
        val chapters = texts.map(::words)
        for (list in chapters) for (w in list) if (!w.capital) { small += w.folded; smallCount.merge(w.folded, 1, Int::plus) } else if (!w.first && !w.loud) capitalInside += w.folded
        chapters.forEach(::authors)
        val found = LinkedHashMap<String, Candidate>()
        chapters.forEachIndexed { c, list -> scan(c, list, found) }
        for (x in found.values) if (x.kind == null) {
            val last = x.base.substringAfterLast(' '); val f = PlaceNames.fold(x.base)
            x.never = if (last !== x.base) never(last) && x.place < 2f
            else never(x.base) || x.key in SIDES || !KnownPlaces.has(x.base) && (f in authors && x.place < 2f || (smallCount[f] ?: 0) >= x.mentions.size && x.place < 2f)
        }
        val people = found.values.filter { it.isPerson && (!it.never || it.person >= 1.5f) }.flatMap { it.key.split(' ') }.toSet()
        for (x in found.values.toList()) {
            if (' ' !in x.base) continue
            val first = x.base.substringBefore(' ')
            val rest = x.base.split(' ').drop(1).dropWhile { !it[0].isUpperCase() }.joinToString(" ")
            if (rest.isEmpty()) continue
            val alone = found[PlaceNames.key(first)]
            val named = found[PlaceNames.key(rest) + (if (x.cueWord.isNotEmpty()) "|" + x.kind else "")] ?: found[PlaceNames.key(rest)]
            val someone = PlaceNames.key(first) in people || x.cueWord.isEmpty() && never(first) && !never(rest) || (alone != null && alone.place == 0f || alone == null && x.cueWord.isEmpty() && PlaceNames.fold(first) !in capitalInside) && named != null && !named.isPerson
            if (!someone) continue
            // "Mina Kyoto'ya taşındı": who and where stand side by side, and only the second is the place
            if (x.cueWord.isNotEmpty() || x.place >= 1f || named != null && !named.isPerson) {
                found.remove(x.key)
                val key = PlaceNames.key(rest) + (if (x.cueWord.isNotEmpty()) "|" + x.kind else "")
                val y = found.getOrPut(key) { Candidate(key, rest, if (x.cueWord.isNotEmpty()) rest + " " + x.cueWord else rest, x.kind, x.cueWord) }
                y.mentions += x.mentions.map { it.copy(start = it.start + x.base.length - rest.length) }; y.mentions.sortWith(compareBy({ it.chapter }, { it.start }))
                y.place += x.place; y.person += x.person; y.lone += x.lone
            } else x.person += 3f
        }
        return found.values.toList()
    }

    private fun never(word: String) = list && PlaceNames.key(word) in NEVER

    private fun words(t: String): List<Word> {
        val out = ArrayList<Word>()
        var last = 0
        for (m in WORD.findAll(t)) {
            val gap = t.substring(last, m.range.first)
            val first = out.isEmpty() || gap.isEmpty() || gap.any { it in ".!?…:\n\"“”«»—–•*" } && !(gap == ". " && out.last().base.length <= 2 && out.last().capital)
            out += Word(m.range.first, m.groups[1]!!.range.last + 1, m.groupValues[1], PlaceNames.fold(m.groupValues[2]), first, gap)
            last = m.range.last + 1
        }
        return out
    }

    private fun scan(chapter: Int, w: List<Word>, found: HashMap<String, Candidate>) {
        var i = 0
        while (i < w.size) {
            if (!w[i].capital || w[i].base.length < 2) { i++; continue }
            // the longest run of capitals, over small joining words ("Place de la Concorde")
            var j = i
            while (j + 1 < w.size && (w[j].suffix.isEmpty() || w[j].possessive && w[j + 1].capital)) {
                val n = w[j + 1]
                if (n.gap != " " && n.gap != "-" && n.gap != "\u00A0") break
                if (n.capital) { j++; continue }
                var k = j + 1
                while (k < w.size && k < j + 3 && w[k].base in JOIN && w[k].gap == " ") k++
                if (k > j + 1 && k < w.size && w[k].capital && w[k].gap == " ") { j = k; continue }
                break
            }
            var from = i
            // a sentence begins with a capital whatever its word is
            while (from <= j && (!w[from].capital || w[from].folded in STOP || w[from].first && !(from + 1 == j && w[j].capital && PlaceNames.cueAfter(w[j].base, w[j].suffix) != null) && w[from].suffix.isEmpty() && w[from].folded in small && w[from].folded !in capitalInside)) from++
            var to = j
            while (to >= from && w[to].folded in STOP) to--
            if (from <= to) add(chapter, w, from, to, found)
            i = j + 1
        }
    }

    private fun add(chapter: Int, w: List<Word>, start: Int, to: Int, found: HashMap<String, Candidate>) {
        // "Sokollu Mehmed Paşa Edirne'ye gitti": only what stands behind the title is the place
        var from = start
        if (w[to].suffix.isNotEmpty() && !never(w[to].base) && PlaceNames.cueAfter(w[to].base, w[to].suffix) == null) while (from < to && never(w[from].base)) from++
        if (to - from > 5) return
        var end = to
        var cue: PlaceNames.Cue? = if (to > from) PlaceNames.cueAfter(w[to].base, w[to].suffix) else null
        val next = w.getOrNull(to + 1)?.takeIf { it.gap == " " }
        var nameEnd = to
        if (cue != null) nameEnd = to - 1
        else if (next != null && w[to].suffix.isEmpty() && !next.capital) {
            cue = PlaceNames.cueAfter(next.base, next.suffix)
            if (cue != null) end = to + 1
        }
        val lead = if (cue == null && to > from) PlaceNames.cueBefore(w[from].base) else null
        val base = join(w, from, nameEnd)
        if (base.all { it.isDigit() || !it.isLetter() } || base.length < 2) return
        // "Nagasakili", "Şikokulu": somebody or something from a place, written without an apostrophe
        if (from == to && cue == null && w[from].suffix.isEmpty() && !KnownPlaces.has(base)) FROM_THERE.find(w[from].folded)?.let { m ->
            if (w[from].folded in authors) return
            val stem = base.take(m.groupValues[1].length)
            if (never(base) || never(stem)) return@let
            if (stem.length >= 4 && PlaceNames.fold(stem) !in small && w[from].folded !in small) {
                val key = PlaceNames.key(stem)
                val x = found.getOrPut(key) { Candidate(key, stem, stem, null, "") }
                x.mentions += Mention(chapter, w[from].start, w[from].start + stem.length); x.place += 1f
                return
            }
        }
        val name = if (cue != null) base + (w[end].gap) + cue.word else base
        val key = PlaceNames.key(base) + (cue?.let { "|" + it.kind } ?: "")
        // a lone word at the start of a sentence is trusted only when the book writes it with a capital elsewhere too, or its ending is set apart
        val lone = from == to && w[from].first && w[from].suffix.isEmpty() && cue == null && w[from].folded !in capitalInside
        if (lone && w[from].folded in small) return
        val x = found.getOrPut(key) { Candidate(key, base, name, cue?.kind ?: lead, cue?.word.orEmpty()) }
        x.respell(base, name)
        x.mentions += Mention(chapter, w[from].start, w[end].end)
        if (lone) { x.person += 0.2f; x.lone++ }
        weigh(x, w, from, end)
    }

    private fun join(w: List<Word>, from: Int, to: Int): String {
        fun word(k: Int) = if (k < to && w[k].possessive) w[k].base + "'s" else w[k].base
        val sb = StringBuilder(word(from))
        for (k in from + 1..to) sb.append(if (w[k].gap == "-") "-" else " ").append(word(k))
        return sb.toString()
    }

    private fun weigh(x: Candidate, w: List<Word>, from: Int, to: Int) {
        val s = w[to].suffix
        fun near(k: Int) = w.getOrNull(k)?.folded.orEmpty()
        val after = listOf(near(to + 1), near(to + 2), near(to + 3))
        val sameSentence = w.getOrNull(to + 1)?.first == false
        when {
            LOCAL.matches(s) -> x.place += 2f
            WITHIN.matches(s) -> x.place += 3f
            FROM.matches(s) -> x.place += if (after.any { it.starts(LEAVE) }) 1.5f else 0.5f
            TO.matches(s) -> x.place += if (after.any { it.starts(GO) }) 1.5f else 0.2f
            OF_PLACE.matches(s) -> x.place += 2f
            WITH.matches(s) -> x.person += 1f
            OF.matches(s) -> if (after.take(2).any { it in BODY }) x.person += 1.5f
            s.isEmpty() && sameSentence && after.take(2).any { it.starts(SPEAK) } -> x.person += 1.5f
            s == "s" -> if (after[0] in BODY) x.person += 1.5f
        }
        if (after[0].starts(BESIDE)) x.place += 2f
        if (after[0] in TITLES_AFTER) x.person += 3f
        val before = near(from - 1)
        if (before in TITLES) x.person += 3f
        if (before.starts(SAID) && w[from].gap.trim().isEmpty() && !after[0].starts(BESIDE)) x.person += 1.5f
        if (w[from].gap == " ") when (before) {
            "in" -> x.place += 2f
            "near", "around", "through", "toward", "towards", "outside", "across" -> x.place += 1f
            "to", "from", "at" -> x.place += 0.5f
        }
    }

    private fun String.starts(stems: List<String>) = stems.any { this.startsWith(it) }

    companion object {
        // the text runs on from one paragraph to the next without a space ("...geldi.Kobe", "BölümMina"), so a capital inside a word begins another one
        private val WORD = Regex("((?:Mc|Mac(?=\\p{Lu}))?\\p{L}(?:[\\p{Ll}\\p{M}\\p{Nd}]+|[\\p{Lu}\\p{Nd}]+(?!\\p{Ll}))?)(?:['’‘ʼ`´](\\p{Ll}+))?")
        private fun set(s: String) = s.split(' ').map(PlaceNames::fold).toSet()
        private fun stems(s: String) = s.split(' ').map(PlaceNames::fold)
        private val JOIN = setOf("de", "la", "le", "du", "des", "of", "the", "del", "di", "da", "von", "der", "van", "am", "en", "sur")
        private val LOCAL = Regex("[dt][ae](y?d[iuü].*|ym.*|n|s[iuü].*)?")
        private val WITHIN = Regex("[dt][ae]k[iu].*")
        private val FROM = Regex("[dt][ae]n.*")
        private val TO = Regex("y?[ae]")
        private val OF_PLACE = Regex("l[iuü](y?d.*|lar.*|ler.*|k.*)?")
        private val FROM_THERE = Regex("^(.+)l[iuü](y[iuü]?[dms].*|d[iuü]r.*|lar.*|ler.*|s[iuü]n.*)?$")
        private val WITH = Regex("(y?l[ae]|gil.*)")
        private val OF = Regex("n?[iuü]n")
        private val GO = stems("git gid dön var ulaş taşın uğra gel in çık yolculuk yolla götür sefer giden kadar doğru")
        private val LEAVE = stems("gel ayrıl dön geç kalk çık uzak bin taşın kaç")
        private val BESIDE = stems("yakın civar çevre kıyı sahil dolay")
        private val SPEAK = stems("dedi diye sordu güldü gülümse söyle anlat başını cevap yanıt ekledi fısılda bağır omuz iç said asked laughed smiled nodded replied sigara")
        private val SAID = stems("dedi sordu güldü söyledi yanıtladı cevapladı ekledi fısıldadı said asked replied")
        private val SIDES = set("batı doğu kuzey güney west east north south").map(PlaceNames::key).toSet()
        /** Words that are never a place by themselves: titles, peoples, offices, given names, the parts of a book. "Mustafa Paşa Camii" is not touched by this. */
        private val NEVER = ("yunan yunanlar rus ruslar tümen tugay alay osmanlı türk türkler arap araplar rum rumlar ermeni yahudi müslüman müslümanlar hristiyan hıristiyan islam islâm moğol moğollar tatar tatarlar kürt acem frenk selçuklu memluk memlûk safevi safevî abbasi emevi kızılbaş celali celâli bektaşi mevlevi sünni şii yeniçeri yeniçeriler sipahi devşirme kapıkulu paşa çelebi bey ağa efendi hatun hanım sultan padişah şah şehzade halife vezir vezîr veziriazam vezîriâzam sadrazam şeyh şeyhülislam şeyhülislâm kadı kazasker defterdar nişancı beylerbeyi sancakbeyi subaşı valide kanuni kanunî harem enderun divan dîvân ocak sancak tımar timar vakıf medrese ulema ulemâ reaya reâyâ devlet devleti hükümet imparatorluk imparatorluğu krallık cumhuriyet meclis saray tarih tarihi önsöz giriş sonuç kaynakça bibliyografya dizin içindekiler cilt sayfa makale kitap kitabı ansiklopedi ansiklopedisi yayınları yayınevi basımevi matbaası üniversite arşiv arşivi kuran kur'an peygamber hazret hazreti mustafa mehmed mehmet ahmed ahmet süleyman selim murad murat osman orhan bayezid beyazid ibrahim mahmud mahmut abdülhamid abdülmecid abdülaziz ali hasan hüseyin ömer yusuf halil ismail ismâil musa isa davud davut yakub yakup iskender ferhad kemal hamza bekir ebubekir salih rüstem sokollu köprülü sinan evliya ayşe fatma zeynep emine hatice kösem hürrem nurbanu safiye turhan ottoman ottomans janissary janissaries sultan pasha empire islam muslim muslims christian christians introduction preface bibliography index").split(' ').map(PlaceNames::key).toSet()
        private val BODY = set("eli elleri elini gözleri gözlerini yüzü yüzünü yüzüne saçı saçları sesi annesi babası odası omzu omzuna kolu kolunu yanına yanında mektubu ablası kardeşi sevgilisi face hand hands eyes voice mother father room hair letter")
        private val TITLES = set("bay bayan mr mrs miss ms dr doktor profesör madam sayın yüzbaşı albay kral prens lord sir")
        private val TITLES_AFTER = set("bey hanım san kun chan sensei efendi paşa abi abla")
        private val BEGINNINGS = set("ablam abim annem babam kardeşim kız çocuk adam kadın sonra önce dün bugün yarın ertesi oradan buradan orada burada şimdi artık hâlâ hala yine gene belki sanki ne neden niçin nasıl nerede kim kimse " +
            "hiç her bütün tüm bazı birkaç biraz çok az daha en böyle şöyle öyle böylece ancak yalnız sadece zaten demek yani hem ya da ki için gibi kadar göre doğru karşı bana sana ona bize size onu beni seni bunu şunu onun benim senin bunun " +
            "bizim sizin kendi içimden birden birdenbire derken oysa üstelik ayrıca hatta gerçekten elbette tabii galiba herhalde sabah akşam gece öğle öğleden gün günler hafta ay yıl yıllar iki üç dört beş altı yedi sekiz dokuz on ilk son eski yeni büyük küçük " +
            "uzun kısa güzel iyi kötü geç erken yağmur kar rüzgâr rüzgar hava güneş kapı oda ev kahve çay bira işte ayrı arada aradan ardından bir var yok kuzey güney doğu batı tren otobüs taksi hayali eğer her hangi hangi boğaz " +
            "take come go let look see tell give get make keep put leave stay wait listen please don didn wasn couldn wouldn isn thank thanks good hello well oh ah this that these those there here where why how who which while after before until since because if as so or for with without by into over under when once still even just only now today yesterday tomorrow one two three our your their its me him us them " +
            "every each some any all most many few much more old new big small long little good bad nothing something everything someone everyone nobody maybe perhaps suddenly finally later again also have has had was were is are be been did do does near inside outside")
        /** Capitalised words that are never a place. */
        private val STOP = set("birinci ikinci üçüncü dördüncü beşinci altıncı yedinci sekizinci dokuzuncu onuncu ocak şubat mart nisan mayıs haziran temmuz ağustos eylül ekim kasım aralık pazartesi salı çarşamba perşembe cuma cumartesi pazar bölüm kısım tanrı allah " +
            "ben sen biz siz onlar bir bu şu ve ama fakat ancak çünkü evet hayır peki tamam bay bayan bey hanım january february march april may june july august september october november december " +
            "monday tuesday wednesday thursday friday saturday sunday chapter part first second third god mr mrs miss dr the and but he she it they we you in on at to of from his her my i yes no then when what " +
            "ingilizce türkçe almanca fransızca japonca ispanyolca italyanca rusça english french german japanese spanish turkish")
    }
}
