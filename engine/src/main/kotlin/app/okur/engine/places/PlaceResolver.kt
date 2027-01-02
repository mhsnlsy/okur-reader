package app.okur.engine.places

import java.io.IOException
import kotlin.math.*

enum class PlaceStatus { SURE, APPROX, UNKNOWN }

/** A place of the book. [lat] and [lon] are null when nobody knows where it is. */
class FoundPlace(
    val key: String, val name: String, val kind: PlaceKind, val lat: Double?, val lon: Double?, val status: PlaceStatus, val about: String, val sourceId: String, val mentions: List<Mention>,
)

/**
 * Turns names into points. The book itself decides between places that share a name: a "Cambridge" in chapters full of Boston is another one than
 * among London and Oxford. What stays doubtful is marked so, and what nobody knows gets no point at all.
 */
class PlaceResolver(
    private val wiki: PlaceSource, private val street: PlaceSource, private val turkishBook: Boolean,
    /** Characters before each chapter, to measure how far apart two names stand. */
    private val starts: IntArray,
    private val progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    private val stopped: () -> Boolean = { false },
    /** The places that are certain so far, now and then during a long search. */
    private val partly: (List<FoundPlace>) -> Unit = {},
) {
    /** Names that could not be asked about because the connection failed. */
    var unanswered = 0
        private set

    private class Asked(val c: Candidate, val options: List<Option>, val exact: Set<String>, val failed: Boolean)
    private class Anchor(val at: List<Int>, val lat: Double, val lon: Double, val weight: Int)

    fun resolve(all: List<Candidate>): List<FoundPlace> {
        val wanted = all.filter { !it.isPerson && !it.isWord && it.kind?.isVenue != true && (it.kind != null || it.person < 1f || it.place > it.person) }
            .sortedByDescending { (if (it.kind != null) 3f else 0f) + it.place + ln(1f + it.mentions.size) }.take(MAX)
            // one bare mention that nothing speaks for is rarely a place, and every question takes time: a long book leaves these out
            .filterIndexed { i, it -> i < FEW || it.kind != null || it.place >= 0.5f || it.mentions.size > 1 || KnownPlaces.has(it.base) }
        val total = wanted.size + wanted.size / 4
        // a service that was too busy gets a second chance when all the others have been asked
        val first = ArrayList<Asked>()
        wanted.forEachIndexed { i, c -> check(); progress(i, total); first += ask(c); if (first.size % 20 == 0) partly(certain(first)) }
        val asked = first.map { a -> if (a.failed) { check(); ask(a.c) } else a }
        unanswered += asked.count { it.failed }
        val anchors = asked.mapNotNull(::anchor)
        val homes = homes(anchors)
        val out = ArrayList<FoundPlace>()
        val open = ArrayList<Asked>()
        val weak = HashMap<Asked, Pair<FoundPlace, Option>>()
        val twins = HashMap<Asked, FoundPlace>()
        for (a in asked) {
            val p = choose(a, anchors, homes)
            if (p == null) { open.add(a); continue }
            // a little known namesake far from everything around it: the street map is asked for one nearby first
            val o = a.options.first { it.id == p.sourceId }
            if (elsewhere(a.c, o, anchors) != null) { twins[a] = p; open.add(a); continue }
            val confirmed = a.c.cueWord.isNotEmpty() && o.fame >= 15 && closeness(a.c, o.lat, o.lon, anchors, homes) > 0
            if (o.fame < 60 && !confirmed && o.kind != PlaceKind.COUNTRY && closeness(a.c, o.lat, o.lon, anchors, homes, true) == 0.0 && anchors.isNotEmpty()) { weak[a] = p to o; open.add(a) } else out += p
        }
        // Mozart, Beatles, Noel: known all over the world, and not for being a place
        open.removeAll { a -> a !in weak && a !in twins && notAPlace(a, anchors, homes) }
        val local = open.filter { it in weak || it in twins || it.c.kind != null || it.c.place >= 2f && it.c.person < 0.5f && !seldom(it.c) && !isSign(it.c) &&
            it.options.none { o -> !o.placed && o.id in it.exact && PlaceNames.isSomebody(o.about) } }.sortedByDescending { it.c.mentions.size }
        local.forEachIndexed { i, a ->
            check(); progress(wanted.size + i * (total - wanted.size) / max(1, local.size), total)
            val s = onStreet(a.c, anchors, homes)
            val w = weak[a]
            val twin = twins[a]
            when {
                // the quarter of that name among the streets the text is about, not the province far away
                twin != null -> out += if (s.lat != null && s.kind in TOWNLY && near(a.c, anchors).firstOrNull()?.let { km(it.lat, it.lon, s.lat, s.lon!!) < 25 } == true) s else twin
                s.lat != null -> out += s
                w != null && a.c.cueWord.isEmpty() && (w.second.fame >= 15 || a.c.place - a.c.person >= 1f && closeness(a.c, w.second.lat, w.second.lon, anchors, homes) > 0) -> out += FoundPlace(w.first.key, w.first.name, w.first.kind, w.first.lat, w.first.lon, PlaceStatus.APPROX, w.first.about, w.first.sourceId, w.first.mentions)
                a.c.kind != null || a.c.place >= 2f || w != null -> out += s
            }
        }
        return merge(misprints(out))
    }

    /** What can be said before everything has been asked. */
    private fun certain(asked: List<Asked>): List<FoundPlace> {
        val anchors = asked.mapNotNull(::anchor); val homes = homes(anchors)
        if (anchors.size < 3) return emptyList()
        return merge(asked.mapNotNull { a ->
            val p = choose(a, anchors, homes)?.takeIf { it.status == PlaceStatus.SURE } ?: return@mapNotNull null
            val o = a.options.first { it.id == p.sourceId }
            p.takeIf { elsewhere(a.c, o, anchors) == null && (o.fame >= 60 || closeness(a.c, o.lat, o.lon, anchors, homes, true) > 0) }
        })
    }

    /** The anchors named close to a name, the nearest in the text first; the name itself is no witness. */
    private fun near(c: Candidate, anchors: List<Anchor>): List<Anchor> {
        val here = c.mentions.map(::at)
        return anchors.filter { it.at[0] != here[0] }.map { a -> a to a.at.minOf { x -> here.minOf { abs(it - x) } } }.filter { it.second in 1..600 }.sortedBy { it.second }.map { it.first }
    }
    /** "Aksaray" between Fatih and Beyazıt: the text is in one town, and the famous namesake lies far from it. Returns where the text is. */
    private fun elsewhere(c: Candidate, o: Option, anchors: List<Anchor>): Anchor? {
        if (c.cueWord.isNotEmpty() || o.kind !in GROUND || o.kind == PlaceKind.COUNTRY || o.fame >= 150) return null
        val two = near(c, anchors).take(2)
        if (two.size < 2 || km(two[0].lat, two[0].lon, two[1].lat, two[1].lon) > 30) return null
        return two[0].takeIf { two.all { a -> km(a.lat, a.lon, o.lat, o.lon) > 100 } }
    }
    /** A palace is described as the museum it is today; asked for as a palace, it is one. */
    private fun shown(c: Candidate, o: Option) = !o.kind.isVenue || c.kind == PlaceKind.LANDMARK && c.cueWord.isNotEmpty() && o.kind in setOf(PlaceKind.CULTURE, PlaceKind.WORSHIP)

    private fun check() { if (stopped()) throw InterruptedException() }

    // ---------- asking ----------

    /** The spellings to ask for, the most promising first. */
    private fun spellings(c: Candidate): List<String> {
        val roman = PlaceNames.romanize(c.base)
        val kind = c.kind?.takeIf { c.cueWord.isNotEmpty() }
        val list = if (kind == null) listOfNotNull(c.base, roman)
        else listOfNotNull(c.name, roman?.let { "$it ${c.cueWord}" }, if (kind.english.isEmpty() || !turkishBook) null else (roman ?: c.base).let { if (kind == PlaceKind.MOUNTAIN) "Mount $it" else "$it ${kind.english}" },
            if (kind in setOf(PlaceKind.DISTRICT, PlaceKind.CITY)) roman ?: c.base else null)
        val other = if (!turkishBook) emptyList() else PlaceNames.variants(c.base).flatMap { v ->
            when { kind == null -> listOf(v); kind in setOf(PlaceKind.DISTRICT, PlaceKind.CITY) -> listOf(v); kind == PlaceKind.MOUNTAIN -> listOf("Mount $v"); kind.english.isEmpty() -> listOf("$v ${c.cueWord}"); else -> listOf("$v ${kind.english}") }
        }
        return (list + other).distinct()
    }

    private fun ask(c: Candidate): Asked {
        val seen = LinkedHashMap<String, Option>()
        val exact = HashSet<String>()
        val bases = (listOf(c.base) + if (turkishBook) PlaceNames.variants(c.base) else emptyList()).map(PlaceNames::key).distinct()
        var failed = false
        for ((i, s) in spellings(c).withIndex()) {
            val language = if (turkishBook) "tr" else "en"
            val list = try { wiki.search(s, language) } catch (e: IOException) {
                // one bad moment of the connection should not cost a place
                try { wiki.search(s, language) } catch (e: IOException) { failed = true; continue }
            }
            val k = PlaceNames.key(s)
            for (o in list) {
                seen.putIfAbsent(o.id, o)
                val names = o.names.map(PlaceNames::key)
                if (k in names || (c.cueWord.isNotEmpty() && fits(c.kind!!, o.kind) && bases.any { b -> names.any { it == b || it.split(' ').containsAll(b.split(' ')) && it.split(' ').size <= b.split(' ').size + 1 } })) exact += o.id
            }
            if (seen.values.any { it.placed && it.id in exact } && (i > 0 || seen.values.any { it.placed && it.id in exact && it.fame > 3 })) break
        }
        return Asked(c, seen.values.toList(), exact, failed && exact.isEmpty())
    }

    // ---------- the book's surroundings ----------

    private fun at(m: Mention) = starts[m.chapter] + m.start

    /** A name that can hardly mean anything else shows where the book is at that moment. */
    private fun anchor(a: Asked): Anchor? {
        val e = a.options.filter { it.placed && !it.kind.isVenue && it.id in a.exact }.sortedByDescending { it.fame }
        val best = e.firstOrNull() ?: return null
        if (best.fame < 5 || a.c.cueWord.isEmpty() && a.c.place < 1f && best.fame < 60) return null
        if (a.c.cueWord.isEmpty() && a.c.place < 1f && a.options.any { !it.placed && it.id in a.exact && it.fame > best.fame }) return null
        val rival = e.firstOrNull { km(it.lat, it.lon, best.lat, best.lon) > 40 }
        if (rival != null && best.fame < rival.fame * 3) return null
        if (best.kind == PlaceKind.COUNTRY) return null
        return Anchor(a.c.mentions.map(::at), best.lat, best.lon, a.c.mentions.size)
    }

    private fun homes(anchors: List<Anchor>): List<Anchor> {
        val total = anchors.sumOf { it.weight }.coerceAtLeast(1)
        return anchors.filter { a -> anchors.filter { km(it.lat, it.lon, a.lat, a.lon) < 60 }.sumOf { it.weight } >= total * 0.15 }
    }

    private fun closeness(c: Candidate, lat: Double, lon: Double, anchors: List<Anchor>, homes: List<Anchor>, onlyNear: Boolean = false): Double {
        val here = c.mentions.map(::at)
        val beside = anchors.filter { a -> a.at[0] != here[0] && a.at.any { x -> here.any { abs(it - x) in 1..1500 } } }.minOfOrNull { km(it.lat, it.lon, lat, lon) }
        // a place is no witness for itself
        val home = homes.filter { it.at[0] != here[0] }.minOfOrNull { km(it.lat, it.lon, lat, lon) }
        fun score(d: Double?, near: Double, far: Double) = when { d == null -> 0.0; d < 60 -> near; d < 400 && !onlyNear -> far; else -> 0.0 }
        // the places named right beside it count once more
        val next = near(c, anchors).take(3)
        val around = if (next.isEmpty()) 0.0 else 2.0 * next.count { km(it.lat, it.lon, lat, lon) < 60 } / next.size
        return score(beside, 3.0, 1.5) + score(home, 2.0, 1.0) + around
    }

    private fun fits(wanted: PlaceKind, found: PlaceKind): Boolean = wanted == found || wanted in GROUND && found in GROUND ||
        setOf(wanted, found).let { it == setOf(PlaceKind.LANDMARK, PlaceKind.PARK) || it == setOf(PlaceKind.LANDMARK, PlaceKind.WORSHIP) || it == setOf(PlaceKind.LANDMARK, PlaceKind.STREET) ||
            it == setOf(PlaceKind.SHOP, PlaceKind.CAFE) || it == setOf(PlaceKind.LANDMARK, PlaceKind.CULTURE) || it == setOf(PlaceKind.MOUNTAIN, PlaceKind.PARK) }

    private fun notAPlace(a: Asked, anchors: List<Anchor>, homes: List<Anchor>): Boolean {
        if (a.c.cueWord.isNotEmpty()) return false
        // the name of a university, a shop or a hotel and of nothing else
        a.options.filter { it.placed && it.id in a.exact }.let { if (it.isNotEmpty() && it.all { o -> o.kind.isVenue }) return true }
        val other = a.options.filter { !it.placed && it.id in a.exact }.maxOfOrNull { it.fame } ?: return false
        val places = a.options.filter { it.placed && it.id in a.exact }
        return other >= 10 && other > 2 * (places.maxOfOrNull { it.fame } ?: 0) && places.none { closeness(a.c, it.lat, it.lon, anchors, homes, true) > 0 }
    }

    // ---------- choosing ----------

    /** "TV", "MS", "CAF": signs that somewhere are the code of a country. */
    private fun isSign(c: Candidate) = c.base.length <= 2 || c.base.length <= 4 && c.base.none { it.isLowerCase() } && PlaceNames.key(c.base) !in SIGNS

    /**
     * The map would rather miss a place than show one that is none. A bare name needs more than a village that is called so: the book has to speak
     * of it as of a place, and the world must not know something else by it. None of this depends on a list of names, so it holds for any book.
     */
    private fun doubted(a: Asked, o: Option, evidence: Float, close: Double, near: Double): Boolean {
        val c = a.c
        val told = evidence >= 2f && close >= 3 || evidence >= 3f && o.fame >= 60 || evidence >= 1f && KnownPlaces.has(c.base)
        // a square, a station or a street is called so after somebody; by the bare name that somebody is meant
        if (o.kind !in NATURAL && !told) return true
        if (o.kind == PlaceKind.COUNTRY || o.fame >= 150) return false
        val others = a.options.filter { !it.placed && it.id in a.exact }
        val other = others.maxOfOrNull { it.fame } ?: 0
        val meant = told || evidence >= 1f && close >= 3
        if (o.fame < 60 && !meant && others.any { it.fame >= o.fame && PlaceNames.isSomebody(it.about) }) return true
        if (!meant && other > o.fame) return true
        if (evidence <= 0f && close < 2 && other * 4 > o.fame) return true
        // nothing in the book points there, neither the words around the name nor the other places
        if (evidence <= 0f && near == 0.0 && o.fame < 120 && !KnownPlaces.has(c.base)) return true
        return o.fame < 60 && seldom(c)
    }
    /** Named again and again, and hardly ever as a place. */
    private fun seldom(c: Candidate) = ' ' !in c.base && c.mentions.size >= 5 && c.place < c.mentions.size * 0.25f

    private fun choose(a: Asked, anchors: List<Anchor>, homes: List<Anchor>): FoundPlace? {
        val c = a.c
        if (notAPlace(a, anchors, homes)) return null
        val cued = c.cueWord.isNotEmpty()
        if (!cued && isSign(c)) return null
        // "Şimokita" may be known only as a peninsula, "Myogadani" only as a station; such a longer name counts when it lies where the text is
        val bases = (listOf(c.base) + if (turkishBook) PlaceNames.variants(c.base) else emptyList()).map(PlaceNames::key)
        val longer = if (cued) emptySet() else a.options.filter { o -> o.placed && o.id !in a.exact && o.names.any { n -> bases.any { PlaceNames.extends(PlaceNames.key(n), it) } } &&
            closeness(c, o.lat, o.lon, anchors, homes) >= 1.5 }.map { it.id }.toSet()
        val ranked = a.options.filter { it.placed && shown(c, it) && PlaceNames.isLand(it.about, it.kind) && (it.id in a.exact || it.id in longer) && (!cued || it.kind == PlaceKind.PLACE || fits(c.kind!!, it.kind)) }.map { o ->
            var s = FAME * ln(1.0 + o.fame) + closeness(c, o.lat, o.lon, anchors, homes) - if (o.id in longer) 2.0 else 0.0
            if (c.kind != null) s += if (fits(c.kind, o.kind)) 2.0 else -1.5
            // a bare name is the town or the district, seldom the station or the school that carries it
            else s += if (o.kind in GROUND) 1.0 else if (o.kind == PlaceKind.PLACE) -0.5 else 0.0
            o to s
        }.sortedByDescending { it.second }.let { r ->
            // the Black Sea, not a quarter called "Karadeniz": what the whole world knows by a name is meant by it
            val top = r.firstOrNull()?.first; val known = r.firstOrNull { it.first.fame >= 150 && it.first.kind in NATURAL && it.first.id in a.exact }
            if (!cued && top != null && known != null && top.fame * 5 < known.first.fame) listOf(known) + (r - known) else r
        }
        val (best, score) = ranked.firstOrNull() ?: return null
        val rival = ranked.firstOrNull { km(it.first.lat, it.first.lon, best.lat, best.lon) > 30 }
        val near = closeness(c, best.lat, best.lon, anchors, homes)
        val close = closeness(c, best.lat, best.lon, anchors, homes, true)
        val evidence = c.place - c.person
        // the one everybody means has no point here (Kyoto's Kamo River): the street map may have it, its small namesakes are wrong
        if (cued && a.options.any { !it.placed && it.kind != PlaceKind.PLACE && it.id in a.exact && fits(c.kind!!, it.kind) && it.fame > best.fame * 2 }) return null
        if (cued && near == 0.0 && best.fame < 10) return null
        // a word with a capital that merely happens to be a village somewhere
        if (!cued && evidence < 1f && best.fame < 15 && close < 2) return null
        if (!cued && evidence < 0.5f && best.fame < 40 && close < 2) return null
        // without a word in the text that speaks for a place, a by-name is not enough
        if (!cued && evidence < 0.5f && best.id !in longer && PlaceNames.key(best.name) != PlaceNames.key(c.base) && PlaceNames.variants(c.base).none { PlaceNames.key(it) == PlaceNames.key(best.name) }) return null
        if (!cued && doubted(a, best, evidence, close, near)) return null
        // the name means somebody or something else to the world, and the book says nothing that points to a place (Racine, Brahms)
        if (!cued && evidence < 1f && near < 2 && a.options.any { !it.placed && it.id in a.exact && it.fame > best.fame }) return null
        val clear = rival == null || score - rival.second >= 1.2
        val trusted = near >= 1 || best.fame >= 25
        val sure = best.id !in longer && clear && trusted && (cued || evidence >= 0.4f || best.fame >= 60 || near >= 2)
        return place(c, best, if (sure) PlaceStatus.SURE else PlaceStatus.APPROX)
    }

    /** Streets and small quarters: looked for around the places the book names beside them. */
    private fun onStreet(c: Candidate, anchors: List<Anchor>, homes: List<Anchor>): FoundPlace {
        val unknown = FoundPlace(c.key, c.name, c.kind ?: PlaceKind.PLACE, null, null, PlaceStatus.UNKNOWN, "", "", c.mentions)
        val here = c.mentions.map(::at)
        // up to three different neighbourhoods named around it, the closest in the text first
        val around = ArrayList<Anchor>()
        for (a in anchors.filter { a -> a.at.any { x -> here.any { abs(it - x) in 1..3000 } } }.sortedBy { a -> a.at.minOf { x -> here.minOf { abs(it - x) } } } + homes.filter { it.at[0] != here[0] }.sortedByDescending { it.weight })
            if (around.size < 3 && around.none { km(it.lat, it.lon, a.lat, a.lon) < 60 }) around += a
        val roman = PlaceNames.romanize(c.base) ?: c.base
        val asks = (listOf(if (c.cueWord.isNotEmpty() && turkishBook && c.kind!!.english.isNotEmpty() && c.kind != PlaceKind.CAFE) "$roman ${c.kind.english}" else c.name, roman) + if (turkishBook) PlaceNames.variants(c.base) else emptyList()).distinct()
        val same = (listOf(c.base) + if (turkishBook) PlaceNames.variants(c.base) else emptyList()).map(PlaceNames::key)
        var fair: Option? = null
        for (beside in around) for (q in asks) {
            val list = try { street.search(q, "en", beside.lat to beside.lon) } catch (e: IOException) { unanswered++; return unknown }
            fun whole(o: Option) = o.names.any { n -> PlaceNames.key(n).let { it in same || it == PlaceNames.key(q) || words(it) == words(PlaceNames.key(c.name)) } }
            val best = list.filter { o ->
                val part = c.kind != null && o.names.any { n -> same.any { (" ${PlaceNames.key(n)} ").contains(" $it ") } }
                shown(c, o) && (whole(o) || part) && (if (c.kind == null) o.kind in NATURAL && o.kind != PlaceKind.PLACE || o.kind == PlaceKind.STATION && PlaceNames.key(o.name) == PlaceNames.key(c.base) && c.place < 2f else fits(c.kind, o.kind))
            }.minByOrNull { km(it.lat, it.lon, beside.lat, beside.lon) } ?: continue
            val d = km(best.lat, best.lon, beside.lat, beside.lon)
            if (d < 25 && whole(best) && c.kind != null) return place(c, best, PlaceStatus.SURE)
            // a name that only resembles it counts in the closest neighbourhood alone
            if (d < 60 && fair == null && (whole(best) || beside === around[0])) fair = best
        }
        return fair?.let { place(c, it, PlaceStatus.APPROX) } ?: unknown
    }

    /** "Park Inokashira" and "Inokashira Park" are one. */
    private fun words(key: String) = key.split(' ').toSet()

    private fun place(c: Candidate, o: Option, s: PlaceStatus) = FoundPlace(c.key, c.name, if (c.cueWord.isNotEmpty()) c.kind!! else if (o.kind == PlaceKind.PLACE) c.kind ?: o.kind else o.kind, o.lat, o.lon, s, o.about, o.id, c.mentions)

    /** A name nobody knows that is one letter away from one the book uses more often is that name misprinted ("Şinyuku" for "Şinjuku"). */
    private fun misprints(list: List<FoundPlace>): List<FoundPlace> = list.map { p ->
        if (p.lat != null) return@map p
        val k = p.key.substringBefore('|')
        val meant = if (k.length < 6) null else list.filter { it.lat != null && it.mentions.size > p.mentions.size && it.key.substringAfter('|', "") == p.key.substringAfter('|', "") && oneLetterApart(k, it.key.substringBefore('|')) }.maxByOrNull { it.mentions.size }
        if (meant == null) p else FoundPlace(meant.key, meant.name, meant.kind, meant.lat, meant.lon, meant.status, meant.about, meant.sourceId, p.mentions)
    }
    private fun oneLetterApart(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1 || a == b || a[0] != b[0]) return false
        var i = 0; while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
        var x = a.length; var y = b.length
        while (x > i && y > i && a[x - 1] == b[y - 1]) { x--; y-- }
        return x - i <= 1 && y - i <= 1
    }

    /** Two spellings that led to one point are one place, named as the book does most often. */
    private fun merge(list: List<FoundPlace>): List<FoundPlace> = list.groupBy { it.sourceId.ifEmpty { it.key } }.values.map { g ->
        val p = g.maxBy { it.mentions.size }
        if (g.size == 1) p else FoundPlace(p.key, p.name, p.kind, p.lat, p.lon, g.minOf { it.status }, p.about, p.sourceId, g.flatMap { it.mentions }.distinct())
    }.map { p -> FoundPlace(p.key, p.name, p.kind, p.lat, p.lon, p.status, p.about, p.sourceId, p.mentions.sortedWith(compareBy({ it.chapter }, { it.start }))) }
        .sortedWith(compareBy({ it.mentions[0].chapter }, { it.mentions[0].start }))

    companion object {
        const val MAX = 450
        private const val FEW = 100
        /** How much being known weighs against being close: Berlin stays in Germany even beside Boston, Cambridge does not stay in England. */
        private const val FAME = 1.6
        private val TOWNLY = setOf(PlaceKind.DISTRICT, PlaceKind.CITY, PlaceKind.STATION)
        private val NATURAL = setOf(PlaceKind.CITY, PlaceKind.DISTRICT, PlaceKind.COUNTRY, PlaceKind.ISLAND, PlaceKind.MOUNTAIN, PlaceKind.WATER, PlaceKind.PLACE)
        private val SIGNS = "ABD USA SSCB USSR KKTC BAE UAE KKTC NYC".split(' ').map(PlaceNames::key).toSet()
        private val GROUND = setOf(PlaceKind.CITY, PlaceKind.DISTRICT, PlaceKind.COUNTRY, PlaceKind.ISLAND)
        fun km(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
            val r = Math.PI / 180
            val h = sin((bLat - aLat) * r / 2).pow(2) + cos(aLat * r) * cos(bLat * r) * sin((bLon - aLon) * r / 2).pow(2)
            return 12742 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}

/** How far the book has been read, and what of it may be shown. Positions are "chapter:offset". */
object Reach {
    private fun abs(starts: IntArray, location: String): Int {
        val p = location.split(':')
        val c = (p.getOrNull(0)?.toIntOrNull() ?: return -1).coerceIn(0, starts.size - 2)
        return starts[c] + (p.getOrNull(1)?.toIntOrNull() ?: 0)
    }
    /** Pages to turn after a jump ahead before it counts as reading on from there. */
    const val TURNS = 5

    /** The new end of what has been read, on a page from [from] to [to]. A jump ahead (contents, search, the map) reveals nothing by itself. */
    fun next(starts: IntArray, reach: String, from: String, to: String, turnsSinceJump: Int): String = when {
        reach.isEmpty() -> to
        abs(starts, to) <= abs(starts, reach) -> reach
        abs(starts, from) <= abs(starts, reach) + 5 || turnsSinceJump >= TURNS -> to
        else -> reach
    }
    fun covers(starts: IntArray, reach: String, chapter: Int, offset: Int) = reach.isNotEmpty() && starts[chapter.coerceIn(0, starts.size - 2)] + offset < abs(starts, reach)
}

/** The sentence around a mention, short enough for a card. */
object Sentences {
    fun around(text: String, start: Int, end: Int, limit: Int = 170): String {
        fun stop(i: Int) = text[i] == '\n' || text[i] in ".!?…" && (i + 1 >= text.length || text[i + 1].isWhitespace() || text[i + 1].isUpperCase() || text[i + 1] in "\"”»’“«—–-") ||
            // paragraphs follow each other without a space
            text[i].isLowerCase() && i + 1 < text.length && text[i + 1].isUpperCase()
        var a = start.coerceIn(0, text.length); while (a > 0 && !stop(a - 1)) a--
        var b = end.coerceIn(a, text.length); while (b < text.length && !stop(b)) b++
        if (b < text.length && text[b] != '\n') b++
        var left = false; var right = false
        if (b - a > limit) {
            val pad = (limit - (end - start)).coerceAtLeast(20) / 2
            if (start - a > pad) { a = text.indexOf(' ', start - pad).let { if (it in 0 until start) it + 1 else start }; left = true }
            if (b - end > pad) { b = text.lastIndexOf(' ', minOf(text.length - 1, end + pad)).let { if (it > end) it else end }; right = true }
        }
        return (if (left) "…" else "") + text.substring(a, b).replace(Regex("\\s+"), " ").trim().trimStart('”', '"', ' ') + if (right) "…" else ""
    }
}
