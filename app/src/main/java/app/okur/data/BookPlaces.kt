package app.okur.data

import app.okur.BuildConfig
import app.okur.OkurApp
import app.okur.engine.TextIndex
import app.okur.engine.turkish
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
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The places of a book: finds them once, in the background, and keeps them with the book. The text is read on the phone; only the names that look
 * like places are sent, one by one, to Wikidata and OpenStreetMap. A search starts when the map of a book is opened for the first time.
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
        if (s.state != "done" || s.version != VERSION) start(book, index)
    }

    /** The first look at the map: begins the search unless there is a finished one. */
    suspend fun open(book: Book, index: TextIndex) {
        if (dao.placeScanNow(book.id) == null) start(book, index) else resume(book, index)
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
            )
            val found = try { runInterruptible { resolver.resolve(PlaceFinder(index.texts).find()) } } catch (e: InterruptedException) { throw CancellationException() }
            val offline = resolver.unanswered > 0
            val mine = dao.placesNow(book.id).filter { it.user || it.hidden }.map { it.key }.toSet()
            dao.replaceFoundPlaces(book.id, found.filter { it.key !in mine }.map { p ->
                val m = p.mentions[0]
                BookPlace(bookId = book.id, key = p.key, name = p.name, kind = p.kind.name, lat = p.lat, lon = p.lon, status = p.status.name, about = p.about,
                    mentions = p.mentions.joinToString(";") { "${it.chapter}:${it.start}" }, sentence = Sentences.around(index.texts[m.chapter], m.start, m.end))
            })
            if (!offline) answers.delete()
            return if (offline) "offline" else "done"
        } finally {
            answers.save()
            thread.priority = priority
        }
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
        val wiki = runCatching { Wikidata(http(0)).search(name, if (turkish) "tr" else "en") }
        val osm = runCatching { Fallback(Photon(http(0)), Nominatim(http(0))).search(name, "en", near) }
        if (wiki.isFailure && osm.isFailure) throw IOException()
        (wiki.getOrDefault(emptyList()).sortedByDescending { it.fame }.take(6) + osm.getOrDefault(emptyList()).take(6)).distinctBy { "%.3f,%.3f".format(it.lat, it.lon) }
    }

    fun hide(p: BookPlace) = app.scope.launch { dao.update(p.copy(hidden = true)) }
    fun restore(p: BookPlace) = app.scope.launch { dao.update(p.copy(hidden = false)) }
    fun move(p: BookPlace, name: String, lat: Double, lon: Double, about: String, kind: PlaceKind?) = app.scope.launch {
        dao.update(p.copy(name = name, lat = lat, lon = lon, about = about, kind = kind?.name ?: p.kind, status = PlaceStatus.SURE.name, user = true))
    }
    /** Adds a place where the book first names it, or at [here] when it never does. */
    suspend fun add(book: Book, index: TextIndex, name: String, lat: Double, lon: Double, about: String, kind: PlaceKind?, here: String): Long {
        val hits = withContext(Dispatchers.Default) { index.search(name).filter { h -> h.start == 0 || !index.texts[h.chapter][h.start - 1].isLetter() } }
        val at = hits.firstOrNull()?.let { Mention(it.chapter, it.start, it.end) } ?: here.split(':').let { Mention(it[0].toInt(), it.getOrNull(1)?.toIntOrNull() ?: 0, it.getOrNull(1)?.toIntOrNull() ?: 0) }
        return dao.insert(BookPlace(bookId = book.id, key = PlaceNames.key(name), name = name, kind = (kind ?: PlaceKind.PLACE).name, lat = lat, lon = lon, status = PlaceStatus.SURE.name, about = about,
            mentions = if (hits.isEmpty()) "${at.chapter}:${at.start}" else hits.joinToString(";") { "${it.chapter}:${it.start}" }, sentence = Sentences.around(index.texts[at.chapter], at.start, at.end), user = true))
    }

    private fun http(pause: Long): Fetch {
        var last = 0L
        return Fetch { url ->
            val wait = last + pause - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            for (attempt in 0..1) {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 12_000; c.readTimeout = 20_000
                    c.setRequestProperty("User-Agent", AGENT); c.setRequestProperty("Accept-Encoding", "gzip")
                    val code = c.responseCode
                    last = System.currentTimeMillis()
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
        const val VERSION = 2
        private val AGENT = "PapyrioReader/${BuildConfig.VERSION_NAME} (Android; https://github.com/mhsnlsy/okur-reader)"
    }
}
