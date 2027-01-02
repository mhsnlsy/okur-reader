package app.okur.data

import app.okur.BuildConfig
import app.okur.OkurApp
import app.okur.engine.TextIndex
import app.okur.engine.tr
import app.okur.engine.places.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The places of a book: finds them once, in the background, and keeps them with the book. The text is read on the phone; only the names that look
 * like places are sent, one by one, to Wikidata and OpenStreetMap. A search starts when the map of a book is opened for the first time, after the
 * reader has agreed to that (Prefs.mapAllowed). The Mac and iPhone apps do the same in desktop/src/main/places.js.
 */
class BookPlaces(private val app: OkurApp) {
    private val dao get() = app.db.dao()
    /** The book being searched and how much of it is done, 0..1. */
    data class Running(val bookId: Long, val part: Float)
    private val _running = MutableStateFlow<Running?>(null)
    val running: StateFlow<Running?> get() = _running
    private var job: Job? = null

    fun start(book: Book, index: TextIndex) {
        if (job?.isActive == true && _running.value?.bookId == book.id) return
        job?.cancel()
        _running.value = Running(book.id, 0f)
        job = app.scope.launch {
            try {
                dao.setPlaceScan(PlaceScan(book.id, VERSION, "running", System.currentTimeMillis()))
                val state = withContext(Dispatchers.IO) { scan(book, index) }
                dao.setPlaceScan(PlaceScan(book.id, VERSION, state, System.currentTimeMillis()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { dao.setPlaceScan(PlaceScan(book.id, VERSION, "offline", System.currentTimeMillis())) }
            } finally {
                if (_running.value?.bookId == book.id) _running.value = null
            }
        }
    }

    /** Goes on with a search that was begun and not finished; never begins one. */
    suspend fun resume(book: Book, index: TextIndex) {
        val s = dao.placeScanNow(book.id) ?: return
        if ((s.state != "done" || s.version < VERSION) && app.prefs.mapAllowed.first()) start(book, index)
    }

    /** The first look at the map: begins the search unless there is a finished one. */
    suspend fun open(book: Book, index: TextIndex) {
        if (dao.placeScanNow(book.id) == null) { if (app.prefs.mapAllowed.first()) start(book, index) } else resume(book, index)
    }

    private suspend fun scan(book: Book, index: TextIndex): String {
        val thread = Thread.currentThread(); val priority = thread.priority
        val answers = Answers(File(app.filesDir, "places").apply { mkdirs() }.resolve("${book.fingerprint}.json"))
        try {
            // reading comes first
            thread.priority = Thread.MIN_PRIORITY
            val context = kotlin.coroutines.coroutineContext
            val turkishBook = book.language.startsWith("tr", true) || book.language.isBlank() && index.texts.sumOf { t -> t.count { it in "ığşİĞŞ" } } > index.total / 200
            val resolver = PlaceResolver(
                answers.over("wd", Wikidata(http(350))), answers.over("osm", Fallback(Photon(http(700)), Nominatim(http(1200)))), turkishBook, index.starts,
                progress = { done, total -> _running.value = Running(book.id, if (total == 0) 0f else done.toFloat() / total) }, stopped = { !context.isActive },
                partly = { list -> if (list.isNotEmpty()) kotlinx.coroutines.runBlocking { dao.replaceFoundPlaces(book.id, rows(book, index, list)) } },
            )
            val found = try { runInterruptible { resolver.resolve(PlaceFinder(index.texts).find()) } } catch (e: InterruptedException) { throw CancellationException() }
            val offline = resolver.unanswered > 0
            dao.replaceFoundPlaces(book.id, rows(book, index, found))
            if (!offline) answers.delete()
            return if (offline) "offline" else "done"
        } finally {
            answers.save()
            thread.priority = priority
        }
    }

    private fun rows(book: Book, index: TextIndex, found: List<FoundPlace>) = found.map { p ->
        val m = p.mentions[0]
        BookPlace(bookId = book.id, key = p.key, name = p.name, kind = p.kind.name, lat = p.lat, lon = p.lon, status = p.status.name, about = p.about,
            mentions = p.mentions.joinToString(";") { "${it.chapter}:${it.start}" }, sentence = Sentences.around(index.texts[m.chapter], m.start, m.end))
    }

    /** Answers already given for a book, so that a search that was interrupted does not ask again. Gone once the search is complete. */
    private class Answers(private val file: File) {
        private val type = MapSerializer(String.serializer(), ListSerializer(Option.serializer()))
        private val map = runCatching { Json.decodeFromString(type, file.readText()) }.getOrDefault(emptyMap()).toMutableMap()
        private var fresh = 0
        private var gone = false
        fun over(tag: String, source: PlaceSource) = object : PlaceSource {
            override fun search(name: String, language: String, near: Pair<Double, Double>?): List<Option> {
                val key = "$tag|$language|$name|${near?.let { "%.1f,%.1f".format(java.util.Locale.US, it.first, it.second) }.orEmpty()}"
                map[key]?.let { return it }
                return source.search(name, language, near).also { map[key] = it; if (++fresh % 25 == 0) save() }
            }
        }
        fun save() { if (!gone && fresh > 0) runCatching { file.writeText(Json.encodeToString(type, map)) } }
        fun delete() { gone = true; file.delete() }
    }

    // ---------- the reader's own changes ----------

    /** Looks a name up for the reader, who then picks the right one. */
    suspend fun lookUp(name: String, near: Pair<Double, Double>?): List<Option> = withContext(Dispatchers.IO) {
        val wiki = runCatching { Wikidata(http(0)).search(name, tr("tr", "en", "es")) }
        val osm = runCatching { Fallback(Photon(http(0)), Nominatim(http(0))).search(name, "en", near) }
        if (wiki.isFailure && osm.isFailure) throw IOException()
        (wiki.getOrDefault(emptyList()).filter { it.placed }.sortedByDescending { it.fame }.take(6) + osm.getOrDefault(emptyList()).take(6)).distinctBy { "%.3f,%.3f".format(it.lat, it.lon) }
    }

    fun hide(p: BookPlace) = app.scope.launch { dao.update(p.copy(hidden = true, at = System.currentTimeMillis())) }
    fun restore(p: BookPlace) = app.scope.launch { dao.update(p.copy(hidden = false, at = System.currentTimeMillis())) }
    fun move(p: BookPlace, name: String, lat: Double, lon: Double, about: String, kind: PlaceKind?) = app.scope.launch {
        dao.update(p.copy(name = name, lat = lat, lon = lon, about = about, kind = kind?.name ?: p.kind, status = PlaceStatus.SURE.name, user = true, hidden = false, at = System.currentTimeMillis()))
    }
    /** Adds a place where the book first names it, or at [here] when it never does. */
    suspend fun add(book: Book, index: TextIndex, name: String, lat: Double, lon: Double, about: String, kind: PlaceKind?, here: String): Long {
        // a name that is already there, or was removed, is put right rather than added twice
        dao.placesNow(book.id).firstOrNull { it.key == PlaceNames.key(name) }?.let { move(it, name, lat, lon, about, kind).join(); return it.id }
        val hits = withContext(Dispatchers.Default) { index.search(name).filter { h -> h.start == 0 || !index.texts[h.chapter][h.start - 1].isLetter() } }
        val at = hits.firstOrNull()?.let { Mention(it.chapter, it.start, it.end) } ?: here.split(':').let { Mention(it[0].toInt(), it.getOrNull(1)?.toIntOrNull() ?: 0, it.getOrNull(1)?.toIntOrNull() ?: 0) }
        return dao.insert(BookPlace(bookId = book.id, key = PlaceNames.key(name), name = name, kind = (kind ?: PlaceKind.PLACE).name, lat = lat, lon = lon, status = PlaceStatus.SURE.name, about = about,
            mentions = if (hits.isEmpty()) "${at.chapter}:${at.start}" else hits.joinToString(";") { "${it.chapter}:${it.start}" }, sentence = Sentences.around(index.texts[at.chapter], at.start, at.end), user = true, at = System.currentTimeMillis()))
    }

    // ---------- sync: the same fields as in desktop/src/main/places.js ----------

    private val BookPlace.edited get() = if (at > 0) at else if (user || hidden) 1L else 0L

    /** What this phone tells the other devices about a book. Positions and names only; the sentences stay here. */
    suspend fun share(bookId: Long): JSONObject? {
        val list = dao.placesNow(bookId); val scan = dao.placeScanNow(bookId)
        if (list.isEmpty() && scan == null) return null
        val edits = JSONObject()
        for (p in list) if (p.edited > 0) edits.put(p.key, JSONObject().put("name", p.name).put("kind", p.kind).put("lat", p.lat ?: JSONObject.NULL).put("lon", p.lon ?: JSONObject.NULL).put("status", p.status)
            .put("about", p.about).put("mentions", p.mentions).put("user", p.user).put("hidden", p.hidden).put("at", p.edited))
        val out = JSONObject().put("edits", edits)
        if (scan?.state == "done") out.put("v", scan.version).put("found", JSONArray(list.filter { !it.user && !it.hidden }.map { p ->
            JSONArray(listOf(p.key, p.name, p.kind, p.lat ?: JSONObject.NULL, p.lon ?: JSONObject.NULL, p.status, p.about, p.mentions)) }))
        return out
    }

    /** Takes over what other devices found and changed; returns how many of the reader's changes were new here. */
    suspend fun merge(book: Book, entries: List<JSONObject>): Int {
        fun order(l: String) = l.split(':').let { (it[0].toLongOrNull() ?: 0L) * 10_000_000_000L + (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        entries.map { it.optString("reach") }.filter { it.isNotEmpty() }.maxByOrNull(::order)?.let { far -> if (book.reach.isEmpty() || order(far) > order(book.reach)) dao.setReach(book.id, far) }
        val list = entries.mapNotNull { it.optJSONObject("places") }
        if (list.isEmpty() || _running.value?.bookId == book.id) return 0
        fun JSONArray.number(i: Int) = if (isNull(i)) null else getDouble(i)
        fun JSONObject.number(k: String) = if (isNull(k)) null else getDouble(k)
        val own = dao.placeScanNow(book.id)
        list.filter { it.has("found") }.maxByOrNull { it.optInt("v") }?.let { best ->
            if (own != null && own.state == "done" && best.optInt("v") <= own.version) return@let
            val a = best.getJSONArray("found")
            dao.replaceFoundPlaces(book.id, (0 until a.length()).map { i -> a.getJSONArray(i).let { p ->
                BookPlace(bookId = book.id, key = p.getString(0), name = p.getString(1), kind = p.getString(2), lat = p.number(3), lon = p.number(4), status = p.getString(5), about = p.getString(6), mentions = p.getString(7), sentence = "") } })
            dao.setPlaceScan(PlaceScan(book.id, best.optInt("v"), "done", System.currentTimeMillis()))
            File(app.filesDir, "places/${book.fingerprint}.json").delete()
        }
        val newest = HashMap<String, JSONObject>()
        for (p in list) { val e = p.optJSONObject("edits") ?: continue; for (k in e.keys()) { val x = e.getJSONObject(k); if (k !in newest || x.optLong("at") > newest.getValue(k).optLong("at")) newest[k] = x } }
        val here = dao.placesNow(book.id).associateBy { it.key }; var n = 0
        for ((k, x) in newest) {
            val old = here[k]
            if (x.optLong("at") <= (old?.edited ?: 0L)) continue
            val p = BookPlace(old?.id ?: 0, book.id, k, x.getString("name"), x.getString("kind"), x.number("lat"), x.number("lon"), x.getString("status"), x.optString("about"), x.getString("mentions"), old?.sentence.orEmpty(),
                x.optBoolean("user"), x.optBoolean("hidden"), x.getLong("at"))
            if (old == null) dao.insert(p) else dao.update(p)
            n++
        }
        return n
    }

    private fun http(pause: Long): Fetch {
        var last = 0L
        return Fetch { url ->
            val wait = last + pause - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            last = System.currentTimeMillis()   // one question at a time, and no more than one per pause
            for (attempt in 0..1) {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 12_000; c.readTimeout = 20_000
                    c.setRequestProperty("User-Agent", AGENT); c.setRequestProperty("Accept-Encoding", "gzip")
                    val code = c.responseCode
                    if (code == 200) {
                        val raw = c.inputStream.use { it.readBytes() }
                        return@Fetch (if (c.contentEncoding == "gzip") java.util.zip.GZIPInputStream(raw.inputStream()).readBytes() else raw).toString(Charsets.UTF_8)
                    }
                    // asked to slow down: wait as told, once
                    if ((code == 429 || code == 503) && attempt == 0 && pause > 0) Thread.sleep(((c.getHeaderField("Retry-After")?.toLongOrNull() ?: 10L).coerceIn(1, 60)) * 1000)
                    else throw IOException("HTTP $code")
                } finally { c.disconnect() }
            }
            throw IOException("no answer")
        }
    }

    companion object {
        /** Raised when the finder improves enough to search every book again; the reader's own changes stay. */
        const val VERSION = 5
        private val AGENT = "PapyrioReader/${BuildConfig.VERSION_NAME} (Android; https://github.com/mhsnlsy/okur-reader)"
    }
}
