package app.okur.engine.places

import app.okur.engine.TextIndex
import app.okur.engine.tr
import java.text.Normalizer

/** What sort of place a name stands for; [english] is the word that completes a name in a search ("Shinjuku Station"). */
enum class PlaceKind(val english: String, private val text: () -> String) {
    COUNTRY("", { tr("Ülke", "Country", "País") }), CITY("", { tr("Şehir", "City", "Ciudad") }), DISTRICT("", { tr("Semt", "District", "Barrio") }),
    STATION("Station", { tr("İstasyon", "Station", "Estación") }), STREET("Street", { tr("Cadde, sokak", "Street", "Calle") }), PARK("Park", { tr("Park", "Park", "Parque") }),
    SCHOOL("University", { tr("Okul", "School", "Escuela") }), HOSPITAL("Hospital", { tr("Hastane", "Hospital", "Hospital") }), CAFE("Cafe", { tr("Kafe, lokanta", "Café, restaurant", "Café, restaurante") }),
    HOTEL("Hotel", { tr("Otel", "Hotel", "Hotel") }), CULTURE("Museum", { tr("Kültür", "Culture", "Cultura") }), SHOP("Store", { tr("Mağaza", "Shop", "Tienda") }),
    WORSHIP("Temple", { tr("İbadet yeri", "Place of worship", "Lugar de culto") }), LANDMARK("", { tr("Yapı", "Landmark", "Edificio") }), MOUNTAIN("Mount", { tr("Dağ", "Mountain", "Montaña") }),
    WATER("River", { tr("Su", "Water", "Agua") }), ISLAND("Island", { tr("Ada", "Island", "Isla") }), PLACE("", { tr("Yer", "Place", "Lugar") });
    val label get() = text()
    /** A business or an institution. The map is about towns, districts, streets and the land; these are never looked up or shown by themselves. */
    val isVenue get() = this in setOf(SCHOOL, HOSPITAL, CAFE, HOTEL, CULTURE, SHOP, WORSHIP)
}

object PlaceNames {
    /** Length preserving lower case that treats every i alike. */
    fun fold(s: String) = TextIndex.fold(s)

    /**
     * One key for every spelling of a name: "Şinjuku", "Shinjuku" and "Shinjūku" are the same place, as are "Kiçijoji" and "Kichijōji".
     * Both sides of a comparison pass through it, so it may be crude.
     */
    fun key(s: String): String {
        val a = fold(s).replace("ş", "sh").replace("ç", "ch").replace("ğ", "g")
        val plain = Normalizer.normalize(a, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return plain.replace(Regex("c(?!h)"), "j").replace("ou", "o").replace("oo", "o").replace("oh", "o").replace("uu", "u").replace("w", "v")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    /** Turkish spelling of a foreign name turned into the international one, or null when it holds no Turkish sound letter. */
    fun romanize(s: String): String? {
        if (s.none { it in "şŞçÇıcCğĞöÖüÜİ" }) return null
        val sb = StringBuilder()
        for ((i, ch) in s.withIndex()) sb.append(when (ch) {
            'ş' -> "sh"; 'Ş' -> "Sh"; 'ç' -> "ch"; 'Ç' -> "Ch"; 'ı' -> "i"; 'İ' -> "I"; 'ğ' -> "g"; 'Ğ' -> "G"; 'ö' -> "o"; 'Ö' -> "O"; 'ü' -> "u"; 'Ü' -> "U"
            'c' -> if (s.getOrNull(i + 1) == 'h') "c" else "j"
            'C' -> if (s.getOrNull(i + 1) == 'h') "C" else "J"
            else -> ch
        })
        return sb.toString().takeIf { it != s }
    }

    /**
     * Other international spellings a Turkish translation may stand for, likeliest first. Turkish writes w as v ("Koişikava" is Koishikawa), and
     * translations made by way of French have ş where the English spelling has ch ("Oşanomizu" is Ochanomizu).
     */
    fun variants(s: String): List<String> {
        val r = romanize(s) ?: s
        val out = LinkedHashSet<String>()
        val w = r.replace('v', 'w').replace('V', 'W')
        if (w != r) out += w
        if (s.any { it in "şŞ" }) romanize(s.replace('ş', 'ç').replace('Ş', 'Ç'))?.let { out += it.replace('v', 'w').replace('V', 'W') }
        return out.filter { it != s && it != r }
    }

    /** Words that follow a name and say what it is, as Turkish writes them in a compound ("Şinjuku istasyonu"). */
    private val turkish: Map<String, PlaceKind> = buildMap {
        fun of(k: PlaceKind, words: String) = words.split(' ').forEach { put(fold(it), k) }
        of(PlaceKind.STATION, "istasyonu garı durağı iskelesi havaalanı havalimanı terminali metrosu")
        of(PlaceKind.STREET, "caddesi sokağı bulvarı yokuşu yolu geçidi")
        of(PlaceKind.PARK, "parkı bahçesi bahçeleri korusu ormanı")
        of(PlaceKind.SCHOOL, "üniversitesi lisesi koleji okulu enstitüsü akademisi fakültesi yurdu kampüsü")
        of(PlaceKind.HOSPITAL, "hastanesi sanatoryumu senatoryumu kliniği")
        of(PlaceKind.CAFE, "kafesi kahvesi kahvehanesi barı lokantası restoranı kulübü meyhanesi pastanesi birahanesi")
        of(PlaceKind.HOTEL, "oteli pansiyonu moteli hanı")
        of(PlaceKind.CULTURE, "müzesi kütüphanesi tiyatrosu sineması operası galerisi stadyumu stadı")
        of(PlaceKind.SHOP, "kitabevi mağazası çarşısı pazarı kitapçısı")
        of(PlaceKind.WORSHIP, "tapınağı mabedi manastırı camisi camii kilisesi katedrali türbesi şapeli")
        of(PlaceKind.LANDMARK, "köprüsü kulesi kalesi sarayı mezarlığı meydanı limanı anıtı hapishanesi")
        of(PlaceKind.MOUNTAIN, "dağı dağları tepesi yaylası vadisi")
        of(PlaceKind.WATER, "nehri ırmağı çayı deresi gölü denizi körfezi boğazı kanalı okyanusu plajı sahili")
        of(PlaceKind.ISLAND, "adası adaları yarımadası")
        of(PlaceKind.DISTRICT, "semti mahallesi ilçesi bölgesi eyaleti")
        of(PlaceKind.CITY, "köyü kasabası kenti şehri")
    }
    /** These also mean something else after a person's name ("Naoko çayı içti"), so they count only when capitalised. */
    private val doubtful = "çayı hanı barı kahvesi okulu yurdu yolu tepesi bahçesi kulübü odası bölgesi şehri kenti köyü pazarı geçidi parkı".split(' ').map(::fold).toSet()

    private val english: Map<String, PlaceKind> = buildMap {
        fun of(k: PlaceKind, words: String) = words.split(' ').forEach { put(it, k) }
        of(PlaceKind.STATION, "station airport terminal"); of(PlaceKind.STREET, "street avenue road lane boulevard alley")
        of(PlaceKind.PARK, "park garden gardens forest woods"); of(PlaceKind.SCHOOL, "university college school institute academy")
        of(PlaceKind.HOSPITAL, "hospital sanatorium clinic"); of(PlaceKind.CAFE, "cafe café restaurant bar pub diner"); of(PlaceKind.HOTEL, "hotel inn motel hostel")
        of(PlaceKind.CULTURE, "museum library theatre theater cinema stadium gallery"); of(PlaceKind.SHOP, "bookstore bookshop market mall")
        of(PlaceKind.WORSHIP, "temple shrine church cathedral mosque abbey monastery chapel")
        of(PlaceKind.LANDMARK, "bridge tower castle palace square cemetery harbor harbour prison"); of(PlaceKind.MOUNTAIN, "mountain mountains hill hills valley")
        of(PlaceKind.WATER, "river lake sea bay strait ocean canal beach"); of(PlaceKind.ISLAND, "island islands peninsula"); of(PlaceKind.DISTRICT, "district county province")
    }
    /** Words that stand before a name: "Café Dug", "Mount Fuji", "Rue Mouffetard". */
    private val leading: Map<String, PlaceKind> = mapOf("cafe" to PlaceKind.CAFE, "café" to PlaceKind.CAFE, "kafe" to PlaceKind.CAFE, "hotel" to PlaceKind.HOTEL, "hôtel" to PlaceKind.HOTEL,
        "otel" to PlaceKind.HOTEL, "mount" to PlaceKind.MOUNTAIN, "mt" to PlaceKind.MOUNTAIN, "lake" to PlaceKind.WATER, "rue" to PlaceKind.STREET, "calle" to PlaceKind.STREET, "via" to PlaceKind.STREET,
        "place" to PlaceKind.LANDMARK, "piazza" to PlaceKind.LANDMARK, "plaza" to PlaceKind.LANDMARK, "gare" to PlaceKind.STATION)

    private val general = (turkish.keys + english.keys + "ward metro prefecture region area rayonu ku cho machi shi shima jima misaki zaki".split(' ')).map(::key).toSet()
    /** True when [name] is [base] with one general word: "Shimokita Peninsula" for "Şimokita", "Myōgadani Station" for "Myogadani". Both are keys. */
    fun extends(name: String, base: String) = name.length > base.length + 1 && name.startsWith("$base ") && name.substring(base.length + 1) in general

    class Cue(val kind: PlaceKind, /** The word without its case ending. */ val word: String)

    private val caseEnding = Regex("^(n(in|un|ün|da|de|dan|den|a|e|i|u|ü|daki|deki|ca|ce)|yla|yle|ydi|ydu|ydü|dir|dur|dür|y?s[ae])?$")

    /** The kind that [word], standing after a name, gives to it. */
    fun cueAfter(word: String, suffix: String): Cue? {
        val f = fold(word)
        val capital = word.first().isUpperCase()
        // "park", "bar" and "otel" are everyday words in Turkish as well, so the English ones count only as part of a name
        english[f]?.let { if (capital) return Cue(it, word) }
        turkish[f]?.let { if (capital || f !in doubtful) return Cue(it, word) }
        if (suffix.isNotEmpty()) return null
        // "istasyonunda", "caddesinden"
        for (cut in 1..5) {
            val stem = f.dropLast(cut)
            val kind = turkish[stem] ?: continue
            if ((capital || stem !in doubtful) && caseEnding.matches(f.substring(stem.length))) return Cue(kind, word.dropLast(cut))
        }
        return null
    }
    fun cueBefore(word: String): PlaceKind? = leading[word.lowercase().trimEnd('.')]

    /** Kind of a found place, from the one line that describes it (Wikidata, in English) or its OpenStreetMap tag. */
    fun kindOf(description: String): PlaceKind {
        // "city in Cambridgeshire" is a city and no bridge: what stands before "in" or "of" says what it is, the rest only where
        val head = HEAD.find(description)?.groupValues?.get(1).orEmpty()
        val kind = if (head.isEmpty()) PlaceKind.PLACE else kindIn(head)
        return if (kind != PlaceKind.PLACE) kind else kindIn(description)
    }
    private val HEAD = Regex("""^(.+?)(?: in | of | on | at | from | near | between | located |,|\(|:)""")
    /** Words of a description that tell of something else than a spot on the earth, wherever its point may lie. */
    private val OTHER = Regex("""\b(battle|war|campaign|siege|treaty|revolution|revolt|event|massacre|painting|sculpture|statue|film|novel|book|poem|album|song|band|series|newspaper|magazine|journal|language|dialect|languages|alphabet|script|company|firm|corporation|bank|brand|manufacturer|organi[sz]ation|agency|association|federation|confederation|party|union|broadcaster|broadcasting|network|body for|institution|parliament|ministry|court|police|headquarters|army|regiment|division|ship|brig|sloop|brig-sloop|frigate|submarine|championship|tournament|club|team|league|award|prize|declaration|document|law|caliphate|empire|dynasty|civili[sz]ation|culture|people|tribe|ethnic|religion|think tank|festival|exhibition|music hall|software|website|asteroid|crater|spacecraft|given name|family name|surname)\b""", RegexOption.IGNORE_CASE)
    private val SOMEBODY = Regex("""\b(given name|first name|family name|surname|nickname|title|honorific|character|deity|god|goddess|prophet|saint|king|queen|emperor|sultan|prince|princess|politician|statesman|president|general|officer|writer|author|novelist|poet|playwright|philosopher|scientist|physicist|chemist|biologist|naturalist|mathematician|painter|artist|composer|musician|singer|actor|actress|director|footballer|player|historian|journalist|revolutionary|architect|engineer|physician|economist|explorer|lawyer|theologian)\b|\(\d{3,4}\s*[–-]|\bborn\b""", RegexOption.IGNORE_CASE)
    private val LAND = Regex("""\b(continent|subcontinent|region|area|department|locality|place|land|mainland|possessions|desert|cape|plain|plateau|cave|islands|countries|country|county|territory|settlement|site|inlet|waterway|basin|coast|steppe|oasis)\b""", RegexOption.IGNORE_CASE)
    private fun headOf(d: String) = HEAD.find(d)?.groupValues?.get(1) ?: d
    /** A spot on the earth by its description; battles, paintings, languages and companies have a point as well. */
    fun isLand(description: String, kind: PlaceKind) = !OTHER.containsMatchIn(headOf(description)) && (kind != PlaceKind.PLACE || LAND.containsMatchIn(description))
    fun isSomebody(description: String) = SOMEBODY.containsMatchIn(description)
    private fun kindIn(description: String): PlaceKind {
        val d = " " + description.lowercase() + " "
        fun has(vararg w: String) = w.any { it in d }
        return when {
            has("station", "airport", "railway stop", "tram stop", "aerodrome", "bus stop") -> PlaceKind.STATION
            has("university", "college", "school", "academy", "institute", "dormitory", "kindergarten") -> PlaceKind.SCHOOL
            has("hospital", "sanatorium", "clinic") -> PlaceKind.HOSPITAL
            has("street", "road", "avenue", "boulevard", "highway", "residential", "pedestrian", "thoroughfare") -> PlaceKind.STREET
            has("cafe", "café", "coffee", "restaurant", " bar ", "pub", "nightclub", "jazz club", "fast_food") -> PlaceKind.CAFE
            has("hotel", "hostel", "guest_house", "ryokan") -> PlaceKind.HOTEL
            has("museum", "theatre", "theater", "library", "cinema", "stadium", "gallery", "concert hall", "arts_centre") -> PlaceKind.CULTURE
            has("temple", "shrine", "church", "cathedral", "mosque", "monastery", "place_of_worship", "abbey") -> PlaceKind.WORSHIP
            has("store", "shop", "mall", "market") -> PlaceKind.SHOP
            has("bridge", "tower", "castle", "palace", "cemetery", "square", "monument", "building", "harbour", "harbor") -> PlaceKind.LANDMARK
            "port " in d && "city" !in d && "town" !in d -> PlaceKind.LANDMARK
            has("mountain", "volcano", " hill", " peak", "valley", "summit") -> PlaceKind.MOUNTAIN
            has("river", " lake", " sea ", " bay", "strait", "ocean", "stream", "canal", "beach", "gulf") -> PlaceKind.WATER
            has("park", "garden", "forest", "wood ") -> PlaceKind.PARK
            has("country", "sovereign state", "republic in", "nation ") -> PlaceKind.COUNTRY
            has("island", "archipelago", "peninsula") -> PlaceKind.ISLAND
            has("mahalle", "ward", "neighborhood", "neighbourhood", "district", "quarter", "suburb", "borough", "quarter ") -> PlaceKind.DISTRICT
            has("city", "town", "village", "capital", "municipality", "metropolis", "settlement", "hamlet", "prefecture", "province", "region", "state", "county", "commune") -> PlaceKind.CITY
            else -> PlaceKind.PLACE
        }
    }
}
