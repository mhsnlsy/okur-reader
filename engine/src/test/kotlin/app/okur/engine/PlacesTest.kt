package app.okur.engine

import app.okur.engine.places.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class PlacesTest {
    private val dir = File(System.getProperty("samples"), "places")
    private fun chapters(f: File) = f.readText().split(Regex("(?=(?:Birinci|İkinci|Üçüncü|First|Second) (?:Bölüm|Part)\n)")).filter { it.isNotBlank() }
    private fun starts(t: List<String>) = IntArray(t.size + 1).also { s -> t.forEachIndexed { i, x -> s[i + 1] = s[i] + x.length } }
    private fun find(vararg t: String) = PlaceFinder(t.toList()).find()
    private fun wanted(c: List<Candidate>) = c.filter { !it.isPerson }.map { it.name }

    @Test fun spellingsOfOneName() {
        for ((a, b) in listOf("Şinjuku" to "Shinjuku", "Şincuku" to "Shinjuku", "Kiçijoji" to "Kichijōji", "İnokaşira" to "Inokashira", "Çiba" to "Chiba", "Cambridge" to "cambridge", "Kyōto" to "Kyoto"))
            assertEquals("$a = $b", PlaceNames.key(b), PlaceNames.key(a))
        assertEquals("Shinjuku", PlaceNames.romanize("Şinjuku")); assertNull(PlaceNames.romanize("Ginza"))
    }

    @Test fun endingsAreNotPartOfTheName() {
        val c = find("Biz Şinjuku'da buluştuk. Sonra Shinjuku istasyonundan çıktık. Vaseda Üniversitesi'nin önünde durduk, Fuji Dağı'nı gördük.")
        assertEquals(listOf("Şinjuku", "Shinjuku istasyonu", "Vaseda Üniversitesi", "Fuji Dağı"), c.map { it.name })
        assertEquals(PlaceKind.STATION, c[1].kind); assertEquals(PlaceKind.MOUNTAIN, c[3].kind)
        assertEquals(1, find("Dün Şinjuku'da idik. Bugün Shinjuku'ya döndük.").size)
    }

    @Test fun peopleAreNotPlaces() {
        val c = find("\"Gel\" dedi Naoko. Naoko'nun gözleri doldu. O gün Naoko bana baktı. Naoko'yla yürüdük. Selim Bey güldü. Kyoto'da kaldık.")
        assertEquals(listOf("Kyoto"), wanted(c).filter { it in listOf("Kyoto", "Naoko", "Selim") })
    }

    @Test fun beginningsOfSentences() {
        val names = wanted(find("Yağmur başladı. Kahve kötüydü. Dün yağmur vardı ve kahve içtik. Pazar günü Nara'ya gittik. Ekim bitti."))
        assertEquals(listOf("Nara"), names)
    }

    @Test fun english() {
        val c = find("We lived in Boston. Mr. Harris smiled. Near Kenmore Square we met Anna. Anna said nothing. She walked to the University of Tokyo.")
        assertTrue(wanted(c).containsAll(listOf("Boston", "Kenmore Square", "University of Tokyo"))); assertFalse("Harris" in wanted(c)); assertFalse("Anna" in wanted(c))
        assertEquals(listOf("Arthur's Seat", "King's Cross Station"), wanted(find("He climbed Arthur's Seat in March. We met near King's Cross Station. Take me home.")))
    }

    /** Turkish translations write w as v, and those made from French have ş for ch. */
    @Test fun spellingsOfTranslations() {
        assertEquals(PlaceNames.key("Kawagoe"), PlaceNames.key("Kavagoe"))
        assertTrue("Ochiai" in PlaceNames.variants("Oşiai")); assertTrue("Kawagoe" in PlaceNames.variants("Kavagoe")); assertTrue(PlaceNames.variants("Ginza").isEmpty())
        fun o(id: String, name: String, lat: Double, lon: Double, fame: Int, k: PlaceKind = PlaceKind.CITY) = Option(id, name, listOf(name), lat, lon, "", fame, k)
        val world = listOf(o("1", "Tokyo", 35.7, 139.7, 300), o("2", "Ochiai", 35.71, 139.69, 8), o("3", "Shinagawa", 35.62, 139.74, 60), o("4", "Racine", 42.7, -87.8, 80), o("5", "Racine", Option.NOWHERE, Option.NOWHERE, 120, PlaceKind.PLACE))
        val source = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = world.filter { it.name == name } }
        val t = "Tokyo'da yaşardık. Oşiai'de indik. Şinagava'da oturduk, Şinagava'yı severdik. Bir gün Şinagaba'da kaldık. O yıl Racine okudum."
        val found = PlaceResolver(source, source, true, starts(listOf(t))).resolve(find(t)).associateBy { it.name }
        assertEquals(35.71, found["Oşiai"]!!.lat!!, 0.001); assertEquals("the misprint is the same place", 3, found["Şinagava"]!!.mentions.size)
        assertNull("the poet, not the town: " + found["Racine"]?.let { "${it.lat} ${it.status} ${it.sourceId}" }, found["Racine"])
    }

    /** The map is about districts and streets, not about businesses. */
    @Test fun noVenues() {
        val asked = ArrayList<String>()
        val source = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> { asked += name; return if (name == "Tokyo") listOf(Option("1", "Tokyo", listOf("Tokyo"), 35.7, 139.7, "", 300, PlaceKind.CITY)) else if (name == "Lark") listOf(Option("2", "Lark", listOf("Lark"), 35.7, 139.7, "", 30, PlaceKind.CAFE)) else emptyList() } }
        val t = "Tokyo'da yaşardık. Kadife Kafesi'nde oturduk, Mavi Oteli'nde kaldık, Lark'ta içtik. Güneş Sokağı'nda yürüdük."
        val f = PlaceResolver(source, source, true, starts(listOf(t))).resolve(find(t))
        assertEquals(listOf("Tokyo", "Güneş Sokağı"), f.filter { it.name != "Lark" }.map { it.name }); assertTrue(f.none { it.name == "Lark" && it.lat != null })
        assertTrue(asked.none { "Kafe" in it || "Cafe" in it || "Otel" in it || "Hotel" in it })
    }

    /** A far namesake is no answer, and what the world knows as something else is no place. */
    @Test fun ratherUnknownThanWrong() {
        fun o(id: String, name: String, lat: Double, lon: Double, fame: Int, k: PlaceKind = PlaceKind.CITY) = Option(id, name, listOf(name), lat, lon, "", fame, k)
        val no = Option.NOWHERE
        val world = listOf(o("1", "Tokyo", 35.7, 139.7, 300), o("2", "Yokohama", 35.44, 139.64, 150), o("3", "Velvet Palace", 41.0, 14.3, 40, PlaceKind.LANDMARK), o("4", "Mozart", no, no, 250, PlaceKind.PLACE), o("5", "Mozart", 45.0, -90.0, 4), o("6", "Lark Station", 35.71, 139.72, 9, PlaceKind.STATION))
        val source = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = world.filter { it.name.startsWith(name) } }
        val t = "Tokyo'da yaşardık, Yokohama'ya giderdik. Bir gün Velvet Palace önünde durduk. Akşam Mozart'tan bir parça çaldı. Sonra Lark'ta indik. Tokyo'da kar vardı."
        val f = PlaceResolver(source, source, true, starts(listOf(t))).resolve(find(t)).associateBy { it.name }
        assertNull(f["Velvet Palace"]!!.lat); assertNull(f["Mozart"])
        assertEquals("known only by a longer name", 35.71, f["Lark"]!!.lat!!, 0.001); assertEquals(PlaceStatus.APPROX, f["Lark"]!!.status)
    }

    @Test fun peopleFromPlaces() {
        val c = find("Nagasakiliydi ve resim yapardı. O gün Güçlü bir rüzgâr vardı. Kocası, Şikokulu bir aileden gelirdi. Orada güçlü ağaçlar vardı.")
        assertTrue(wanted(c).toString(), wanted(c).containsAll(listOf("Nagasaki", "Şikoku")))
        assertEquals(listOf("Londra"), find("Londra uzaktı. Kancayı çekti.").filter { !it.isWord }.map { it.name })
        assertTrue("ordinary words are not looked up", find("Taştan bir duvar. Kancayı çekti. Baksana buraya.").all { it.isWord })
    }

    /** A history book: titles, peoples, given names and authors are no places, whatever villages are called so. */
    @Test fun historyBook() {
        val c = find(*chapters(File(dir, "osmanli.txt")).toTypedArray()); val n = wanted(c).filter { w -> c.any { it.name == w && !it.isWord } }
        for (x in listOf("Osmanlı", "Osman", "Yeniçeri", "Çelebi", "Kâtib Çelebi", "Kanunî", "Mustafa", "Paşa", "Sokollu Mehmed Paşa", "Harem", "DEVLET", "Uzunçarşı", "Uzunçarşılı", "Epçe", "Epçeli", "İnalcık")) assertFalse("$x in $n", x in n)
        assertTrue(n.toString(), n.containsAll(listOf("İstanbul", "Topkapı Sarayı", "Aksaray", "Fatih", "Beyazıt", "Laleli", "Galata", "Üsküdar", "Edirne", "Bursa")))
    }

    /** The rule has to hold for names no list knows: a station called after a writer, a battle, a painting, a language, a country code. */
    @Test fun noListNeeded() {
        fun o(id: String, name: String, about: String, lat: Double, lon: Double, fame: Int) = Option(id, name, listOf(name), lat, lon, about, fame, PlaceNames.kindOf(about))
        val no = Option.NOWHERE
        val world = listOf(o("1", "Paris", "capital of France", 48.85, 2.35, 300), o("2", "Lyon", "city of France", 45.76, 4.84, 150), o("3", "Voltaire", "Paris Métro station", 48.857, 2.38, 12), o("4", "Voltaire", "French writer (1694–1778)", no, no, 180),
            o("5", "Sarı Ev", "painting by Vincent van Gogh", 52.3, 4.88, 20), o("6", "Lehçe", "West Slavic language", 52.0, 20.0, 190), o("7", "TV", "country in Oceania", -8.0, 179.0, 200), o("8", "Umut", "village in Turkey", 39.0, 35.0, 3), o("9", "Umut", "male given name", no, no, 6),
            o("10", "Karadeniz", "sea between Europe and Asia", 43.0, 34.0, 190), o("11", "Cambridge", "city in Cambridgeshire, England", 52.2, 0.12, 140))
        val source = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = world.filter { it.name == name } }
        val t = "Paris'te yaşardık, Lyon'a giderdik. Orada Voltaire okurduk. Duvarda Sarı Ev asılıydı, Lehçe konuşulurdu. Akşam TV açıktı. O gün Umut geldi, sonra Umut gitti. Biz yazın Karadeniz'e, kışın Cambridge'e giderdik."
        val f = PlaceResolver(source, source, true, starts(listOf(t))).resolve(PlaceFinder(listOf(t), false).find()).filter { it.lat != null }
        assertEquals(setOf("Paris", "Lyon", "Karadeniz", "Cambridge"), f.map { it.name }.toSet()); assertEquals(PlaceKind.CITY, f.first { it.name == "Cambridge" }.kind)
    }

    /** "Aksaray" between Fatih and Beyazıt is the quarter; beside Konya it is the town. */
    @Test fun theQuarterNotTheProvince() {
        fun o(id: String, name: String, lat: Double, lon: Double, fame: Int, k: PlaceKind) = Option(id, name, listOf(name), lat, lon, "", fame, k)
        val towns = listOf(o("1", "İstanbul", 41.01, 28.96, 250, PlaceKind.CITY), o("2", "Fatih", 41.017, 28.945, 50, PlaceKind.DISTRICT), o("3", "Beyazıt", 41.01, 28.964, 20, PlaceKind.DISTRICT), o("4", "Aksaray", 38.37, 34.03, 100, PlaceKind.CITY),
            o("6", "Konya", 37.87, 32.48, 110, PlaceKind.CITY), o("7", "Nevşehir", 38.62, 34.71, 90, PlaceKind.CITY), o("8", "Topkapı Sarayı", 41.0115, 28.983, 90, PlaceKind.CULTURE))
        val quarter = o("5", "Aksaray", 41.01, 28.95, 8, PlaceKind.DISTRICT); val street = quarter.copy(id = "osm:5", fame = 0)
        fun source(l: List<Option>) = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = l.filter { it.name == name } }
        fun solve(t: String, wiki: List<Option>) = PlaceResolver(source(wiki), source(listOf(street)), true, starts(listOf(t))).resolve(find(t)).associateBy { it.name }
        val city = "İstanbul'da gezdik. Fatih'ten Aksaray'a indik. Aksaray'da çarşı vardı, Aksaray kalabalıktı. Beyazıt'ta durduk. Topkapı Sarayı'na gittik."
        assertEquals("both are known", 41.01, solve(city, towns + quarter)["Aksaray"]!!.lat!!, 0.01)
        assertEquals("only the map knows the quarter", 41.01, solve(city, towns)["Aksaray"]!!.lat!!, 0.01)
        assertEquals("a palace that is a museum today", 41.0115, solve(city, towns)["Topkapı Sarayı"]!!.lat!!, 0.001)
        assertEquals(38.37, solve("Konya'da kaldık. Oradan Aksaray'a geçtik, Aksaray'da yedik. Nevşehir'e vardık.", towns + quarter)["Aksaray"]!!.lat!!, 0.01)
    }

    /** A little world: two towns share a name, and the one near the others is meant. */
    @Test fun surroundingsDecide() {
        fun o(id: String, name: String, lat: Double, lon: Double, fame: Int, k: PlaceKind = PlaceKind.CITY) = Option(id, name, listOf(name), lat, lon, "", fame, k)
        val world = listOf(o("1", "Cambridge", 52.2, 0.12, 120), o("2", "Cambridge", 42.37, -71.1, 90), o("3", "Boston", 42.36, -71.06, 200), o("4", "Salem", 42.52, -70.9, 60), o("5", "London", 51.5, -0.12, 300), o("6", "Oxford", 51.75, -1.25, 150))
        val source = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = world.filter { it.name == name } }
        fun solve(t: String) = PlaceFinder(listOf(t)).find().let { PlaceResolver(source, source, true, starts(listOf(t))).resolve(it) }.associateBy { it.name }
        assertEquals(42.37, solve("Boston'da otururduk, Salem'e giderdik. Boston'da kar vardı. Ablam Cambridge'de okurdu.")["Cambridge"]!!.lat!!, 0.01)
        assertEquals(52.2, solve("London'da otururduk, Oxford'a giderdik. London'da kar vardı. Ablam Cambridge'de okurdu.")["Cambridge"]!!.lat!!, 0.01)
        val lost = solve("London'da otururduk. Kadife Sokağı'nda buluştuk.")["Kadife Sokağı"]!!
        assertEquals(PlaceStatus.UNKNOWN, lost.status); assertNull(lost.lat)
    }

    @Test fun onlyWhatHasBeenRead() {
        val s = intArrayOf(0, 1000, 2000, 3000)
        var r = Reach.next(s, "", "0:0", "0:300", 0); assertEquals("0:300", r)
        r = Reach.next(s, r, "0:300", "0:600", 1); assertEquals("0:600", r)
        assertEquals("a jump ahead shows nothing", r, Reach.next(s, r, "2:0", "2:300", 0))
        assertEquals("a look around there neither", r, Reach.next(s, r, "2:300", "2:600", 4))
        assertEquals("reading on does", "2:900", Reach.next(s, r, "2:600", "2:900", 5))
        assertEquals("nor does going back hide anything", r, Reach.next(s, r, "0:0", "0:300", 1))
        assertEquals("over a chapter's end", "1:300", Reach.next(s, "0:1000", "1:0", "1:300", 1))
        assertTrue(Reach.covers(s, "1:300", 1, 299)); assertFalse(Reach.covers(s, "1:300", 1, 300)); assertFalse(Reach.covers(s, "1:300", 2, 0))
    }

    /** The text of a chapter has no space between its paragraphs. */
    @Test fun paragraphsRunTogether() {
        val t = "İkinci BölümMina Kyoto'ya taşındı. \"Gel\" dedi Mina. Mina güldü. Treni gördü.Kobe'de doğmuştu.\"Nara'daki geyikler\" dedi.Osaka'da DUGWatanabe bekledi."
        val c = find(t)
        assertTrue(wanted(c).toString(), wanted(c).containsAll(listOf("Kyoto", "Kobe", "Nara", "Osaka", "DUG")))
        val m = c.first { it.name == "Kobe" }.mentions[0]
        assertEquals("Kobe'de doğmuştu.", Sentences.around(t, m.start, m.end))
        val k = c.first { it.name == "Kyoto" }.mentions[0]
        assertEquals("Mina Kyoto'ya taşındı.", Sentences.around(t, k.start, k.end)); assertEquals("Kyoto'", t.substring(k.start, k.end + 1))
    }

    @Test fun sentences() {
        val t = "İlk cümle. Sonra Şinjuku'da buluştuk! Üçüncü."
        val i = t.indexOf("Şinjuku")
        assertEquals("Sonra Şinjuku'da buluştuk!", Sentences.around(t, i, i + 7))
        val long = "kelime ".repeat(80) + "Nara " + "sözcük ".repeat(80)
        val j = long.indexOf("Nara"); val cut = Sentences.around(long, j, j + 4)
        assertTrue(cut.length < 190 && "Nara" in cut && cut.startsWith("…") && cut.endsWith("…"))
    }

    /** What the JavaScript port in desktop/ must arrive at as well, with recorded answers of the services. PLACES_RECORD=1 asks for them anew. */
    @Test fun reference() {
        val file = File(dir, "answers.json"); val record = System.getenv("PLACES_RECORD") == "1"
        val type = MapSerializer(String.serializer(), ListSerializer(Option.serializer()))
        val answers = (if (file.exists()) Json.decodeFromString(type, file.readText()) else emptyMap()).toMutableMap()
        assumeTrue(record || answers.isNotEmpty())
        fun over(tag: String, live: PlaceSource) = object : PlaceSource {
            override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
                val k = "$tag|$language|$name|${near?.let { "%.1f,%.1f".format(java.util.Locale.US, it.first, it.second) }.orEmpty()}"
                return answers[k] ?: if (record) live.search(name, language, near).also { answers[k] = it } else error("not recorded: $k")
            }
        }
        val out = File("build/ref").apply { mkdirs() }
        fun Float.s() = "%.3f".format(java.util.Locale.US, this)
        fun Double?.s() = if (this == null) "" else "%.5f".format(java.util.Locale.US, this)
        fun where(m: List<Mention>) = m.joinToString(";") { "${it.chapter}:${it.start}:${it.end}" }
        for (l in listOf("tr", "en")) {
            val texts = chapters(File(dir, "$l.txt")); val names = PlaceFinder(texts).find()
            val r = PlaceResolver(over("wd", Wikidata(fetch(400))), over("osm", Nominatim(fetch(1200))), l == "tr", starts(texts))
            val places = r.resolve(names)
            if (record) file.writeText(Json.encodeToString(type, answers.toSortedMap()))
            assertEquals("run it again to ask for the rest", 0, r.unanswered)
            fun rows(x: List<List<String>>) = JsonArray(x.map { row -> JsonArray(row.map(::JsonPrimitive)) })
            File(out, "places-$l.json").writeText(buildJsonObject {
                put("candidates", rows(names.map { c -> val m = c.mentions[0]; listOf(c.key, c.name, c.kind?.name.orEmpty(), c.cueWord, c.place.s(), c.person.s(), c.isPerson.toString(), where(c.mentions), Sentences.around(texts[m.chapter], m.start, m.end)) }))
                put("places", rows(places.map { listOf(it.key, it.name, it.kind.name, it.lat.s(), it.lon.s(), it.status.name, where(it.mentions)) }))
            }.toString())
        }
    }

    /** With PLACES_LIVE=1: the sample story against the real services. The numbers go to the log. */
    @Test fun live() { assumeTrue(System.getenv("PLACES_LIVE") == "1"); live("tr"); live("en"); live("osmanli") }
    private fun live(language: String) {
        val texts = chapters(File(dir, "$language.txt"))
        val r = PlaceResolver(Wikidata(fetch(340)), Fallback(Photon(fetch(600)), Nominatim(fetch(1200))), language != "en", starts(texts))
        val found = r.resolve(PlaceFinder(texts).find())
        var right = 0; var wrong = 0; var missed = 0; val used = HashSet<String>()
        for (line in File(dir, "$language.gold.tsv").readLines()) {
            val (name, lat, lon, km) = line.split('\t')
            val k = PlaceNames.key(name)
            val p = found.firstOrNull { PlaceNames.key(it.name) == k || it.mentions.any { m -> PlaceNames.key(texts[m.chapter].substring(m.start, m.end)) == k } }
            if (p != null) used += p.key
            if (lat == "x") { if (p == null) right++ else wrong++; println("PLACE ${if (p == null) "ok" else "WRONG"}\t$name (no venue)"); continue }
            val d = if (p?.lat != null && lat != "-") PlaceResolver.km(p.lat!!, p.lon!!, lat.toDouble(), lon.toDouble()) else null
            val state = when { p == null -> { missed++; "MISSED" }; lat == "-" -> if (p.lat == null) { right++; "ok" } else { wrong++; "WRONG" }; d == null -> { missed++; "NO POINT" }; d <= km.toDouble() -> { right++; "ok" }; else -> { wrong++; "WRONG" } }
            println("PLACE $state\t$name\t${p?.status}\t${p?.lat},${p?.lon}\t${d?.let { "%.1f km".format(it) }}\t${p?.sourceId} ${p?.about}")
        }
        found.filter { it.key !in used }.forEach { println("PLACE EXTRA\t${it.name}\t${it.status}\t${it.lat},${it.lon}\t${it.sourceId} ${it.about}") }
        println("PLACE TOTAL $language right=$right wrong=$wrong missed=$missed unanswered=${r.unanswered}")
    }
    /** With PLACES_WILD=1: articles on very different subjects, with and without the list of words, to see what slips through. */
    @Test fun wild() {
        val part = System.getenv("PLACES_WILD")?.toIntOrNull(); val kept = File(System.getenv("PLACES_KEPT") ?: "none")
        assumeTrue(part != null)
        // with PLACES_KEPT the texts and answers of an earlier run are used again, and nothing is asked
        val type = MapSerializer(String.serializer(), ListSerializer(Option.serializer()))
        val seen = HashMap<String, List<Option>>(); val offline = kept.isDirectory
        if (offline) kept.listFiles()!!.filter { it.name.endsWith(".answers.json") }.forEach { f -> seen += Json.decodeFromString(type, f.readText()).mapValues { (k, v) -> if (k.startsWith("wd|")) v.map { it.copy(kind = PlaceNames.kindOf(it.about)) } else v } }
        var unknown = 0
        fun over(tag: String, s: PlaceSource) = object : PlaceSource { override fun search(name: String, language: String, near: Pair<Double, Double>?) = seen.getOrPut("$tag|$language|$name|${near?.let { "%.1f,%.1f".format(java.util.Locale.US, it.first, it.second) }}") { if (offline) { unknown++; emptyList() } else s.search(name, language, near) } }
        val wiki = over("wd", Wikidata(fetch(150))); val street = over("osm", Fallback(Photon(fetch(500)), Nominatim(fetch(1200))))
        val out = File("build/wild").apply { mkdirs() }
        for ((n, line) in File(dir, "wild.txt").readLines().filter { it.isNotBlank() }.withIndex()) {
            if (!offline && n % 5 != part) continue
            val (l, title) = line.split('|')
            val o by lazy { Json.parseToJsonElement(fetch(300).get("https://$l.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&prop=extracts&explaintext=1&redirects=1&titles=" + java.net.URLEncoder.encode(title, "UTF-8"))).jsonObject }
            val text = if (offline) File(kept, "$n.txt").takeIf { it.exists() }?.readText().orEmpty() else o["query"]!!.jsonObject["pages"]!!.jsonArray[0].jsonObject["extract"]?.jsonPrimitive?.content.orEmpty().take(40000).also { File(out, "$n.txt").writeText(it) }
            val t = text.split(Regex("(?=\n== )")).filter { it.isNotBlank() }
            if (t.isEmpty()) { println("WILD $line EMPTY"); continue }
            for (with in listOf(true, false)) {
                val names = PlaceFinder(t, with).find(); val r = PlaceResolver(wiki, street, l == "tr", starts(t)); val f = r.resolve(names)
                println("WILD ## $line list=$with chars=${text.length} shown=${f.count { it.lat != null }} unanswered=${r.unanswered} unknown=$unknown")
                if (!offline) File(out, "$part.answers.json").writeText(Json.encodeToString(type, seen))
                for (p in f.filter { it.lat != null }.sortedBy { it.status }) { val c = names.firstOrNull { it.key == p.key }; val m = p.mentions[0]
                    println("WILD ${if (p.status == PlaceStatus.SURE) "S" else "A"} ${p.name} | ${p.kind} | ${p.about.take(60)} | p=${c?.place} h=${c?.person} n=${p.mentions.size} | ${Sentences.around(t[m.chapter], m.start, m.end, 70)}") }
            }
        }
    }
    private fun fetch(pause: Long) = Fetch { url ->
        Thread.sleep(pause)
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "PapyrioReader/test (https://github.com/mhsnlsy/okur-reader)"); c.connectTimeout = 15000; c.readTimeout = 20000
        if (c.responseCode != 200) { println("PLACE HTTP ${c.responseCode} ${url.substringBefore('?')}"); throw java.io.IOException("HTTP ${c.responseCode}") }
        c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
