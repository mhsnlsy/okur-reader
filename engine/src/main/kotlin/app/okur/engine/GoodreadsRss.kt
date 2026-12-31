package app.okur.engine

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.text.SimpleDateFormat
import java.util.Locale

/** One book of a Goodreads RSS shelf. Only what the feed provides: missing values stay empty (never guessed). */
data class GoodreadsItem(
    val bookId: Long, val title: String, val author: String, val isbn: String, val isbn13: String, val cover: String,
    val averageRating: Float?, val userRating: Int, val readAt: Long, val dateAdded: Long, val pages: Int, val published: String,
    val link: String, val otherShelves: List<String>,
)

enum class FeedProblem { NETWORK, DENIED, NOT_FOUND, RATE_LIMIT, SERVER, PARSE, EMPTY }
class GoodreadsFeedException(val problem: FeedProblem, message: String) : Exception(message)

/** The public RSS shelves of a Goodreads profile: URLs, parsing and the comparison with what is stored. */
object GoodreadsRss {
    val SHELVES = listOf("read", "currently-reading", "to-read")

    class Profile(val userId: String, val key: String)

    /** Accepts a profile link, an RSS link (a `key` parameter is kept) or just the numeric user id. */
    fun profile(input: String): Profile? {
        val s = input.trim()
        if (s.isEmpty()) return null
        val id = Regex("^(\\d{1,12})$").find(s)?.groupValues?.get(1)
            ?: Regex("goodreads\\.com/(?:[a-z]{2}/)?(?:user/show|review/list_rss|review/list|user/compare)/(\\d{1,12})", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)
            ?: return null
        val key = Regex("[?&]key=([A-Za-z0-9_-]+)").find(s)?.groupValues?.get(1).orEmpty()
        return Profile(id, key)
    }

    fun profileUrl(userId: String) = "https://www.goodreads.com/user/show/$userId"

    fun plainFeedUrl(userId: String, shelf: String, key: String = ""): String =
        "https://www.goodreads.com/review/list_rss/$userId?shelf=$shelf" + if (key.isNotEmpty()) "&key=$key" else ""

    fun shelfPageUrl(userId: String, shelf: String, page: Int, perPage: Int): String =
        "https://www.goodreads.com/review/list/$userId?shelf=$shelf&per_page=$perPage&page=$page&view=table&sort=date_added&order=d"

    private val stars = mapOf("did not like it" to 1, "it was ok" to 2, "liked it" to 3, "really liked it" to 4, "it was amazing" to 5)

    private fun htmlDate(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        return listOf("MMM dd, yyyy", "MMM d, yyyy", "MMM yyyy", "yyyy").firstNotNullOfOrNull { f -> runCatching { SimpleDateFormat(f, Locale.ENGLISH).parse(s.trim())?.time }.getOrNull() } ?: 0
    }

    /**
     * Reads one page of the public shelf page (table view). The page is HTML, not an API, so every cell is optional: a missing cell stays empty.
     * A page with no book table is a [FeedProblem.DENIED] (login / private) or [FeedProblem.PARSE] (changed layout) error; an empty shelf is an empty list.
     */
    fun parseShelfHtml(html: String, shelf: String): List<Stored> {
        if (html.isBlank()) throw GoodreadsFeedException(FeedProblem.EMPTY, tr("Boş yanıt", "Empty response", "Respuesta vacía"))
        val doc = Jsoup.parse(html)
        val rows = doc.select("tr.bookalike, tr[id^=review_]")
        if (rows.isEmpty()) {
            if (doc.selectFirst("#booksBody, table#books, .noResults, #noBooksMessage") != null || doc.text().contains("No matching items", true)) return emptyList()
            if (doc.selectFirst("form[action*=sign_in], input[name=user[email]]") != null || doc.title().contains("sign in", true)) throw GoodreadsFeedException(FeedProblem.DENIED, tr("Giriş sayfası", "Sign-in page", "Página de inicio de sesión"))
            throw GoodreadsFeedException(FeedProblem.PARSE, tr("Raf sayfası tanınmadı", "Shelf page not recognized", "No se reconoce la página de la estantería"))
        }
        fun cell(r: Element, c: String) = r.selectFirst("td.field.$c")
        fun value(r: Element, c: String) = cell(r, c)?.selectFirst(".value")?.text()?.trim().orEmpty()
        return rows.mapNotNull { r ->
            val a = cell(r, "title")?.selectFirst("a[href*=/book/show/]") ?: return@mapNotNull null
            val id = Regex("/book/show/(\\d+)").find(a.attr("href"))?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            val title = (a.attr("title").ifBlank { a.ownText() }.ifBlank { a.text() }).trim().ifEmpty { return@mapNotNull null }
            val img = cell(r, "cover")?.selectFirst("img")?.attr("src").orEmpty()
            val cover = if (img.startsWith("http") && !img.contains("nophoto")) img.replace(Regex("\\._S[XY]\\d+_"), "") else ""
            val my = cell(r, "rating")?.selectFirst("span.staticStars")?.attr("title")?.trim()?.lowercase()?.let { stars[it] } ?: 0
            val readText = cell(r, "date_read")?.selectFirst("span.date_read_value")?.text()
            val addedText = cell(r, "date_added")?.selectFirst("span")?.let { it.attr("title").ifBlank { it.text() } }
            Stored(GoodreadsItem(id, title, value(r, "author").replace(Regex("\\s*\\*$"), "").split(',').let { if (it.size == 2) "${it[1].trim()} ${it[0].trim()}" else it.joinToString(",").trim() },
                value(r, "isbn"), value(r, "isbn13"), cover, value(r, "avg_rating").toFloatOrNull()?.takeIf { it > 0f }, my, htmlDate(readText), htmlDate(addedText),
                value(r, "num_pages").replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0, value(r, "date_pub").takeLast(4).takeIf { it.all(Char::isDigit) }.orEmpty(),
                "https://www.goodreads.com/book/show/$id", emptyList()), shelf)
        }
    }

    fun feedUrl(userId: String, shelf: String, page: Int, perPage: Int, key: String = ""): String =
        "https://www.goodreads.com/review/list_rss/$userId?shelf=$shelf&per_page=$perPage&page=$page" + if (key.isNotEmpty()) "&key=$key" else ""

    private fun child(e: Element, name: String): String? =
        e.children().firstOrNull { it.normalName() == name }?.text()?.trim()?.takeIf { it.isNotEmpty() }

    private fun date(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        return listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss Z", "yyyy-MM-dd", "yyyy/MM/dd").firstNotNullOfOrNull { f ->
            runCatching { SimpleDateFormat(f, Locale.ENGLISH).parse(s)?.time }.getOrNull()
        } ?: 0
    }

    /** Parses one RSS page. A page that is not RSS (login page, error page) is a [FeedProblem.PARSE] error; an empty shelf is an empty list. */
    fun parse(xml: String): List<GoodreadsItem> {
        val head = xml.trimStart().take(400).lowercase()
        if (head.isEmpty()) throw GoodreadsFeedException(FeedProblem.EMPTY, tr("Boş yanıt", "Empty response", "Respuesta vacía"))
        if (!head.contains("<rss") && !head.contains("<?xml") && !head.contains("<channel")) throw GoodreadsFeedException(FeedProblem.PARSE, tr("Yanıt RSS değil", "The response isn't RSS", "La respuesta no es RSS"))
        val doc = runCatching { Jsoup.parse(xml, "", Parser.xmlParser()) }.getOrElse { throw GoodreadsFeedException(FeedProblem.PARSE, tr("RSS okunamadı", "The RSS couldn't be read", "No se pudo leer el RSS")) }
        if (doc.selectFirst("rss, channel") == null) throw GoodreadsFeedException(FeedProblem.PARSE, tr("Yanıt RSS değil", "The response isn't RSS", "La respuesta no es RSS"))
        return doc.select("item").mapNotNull { item ->
            val id = (child(item, "book_id") ?: item.selectFirst("book")?.attr("id"))?.toLongOrNull() ?: return@mapNotNull null
            val title = child(item, "title") ?: return@mapNotNull null
            GoodreadsItem(
                bookId = id, title = title, author = child(item, "author_name").orEmpty(),
                isbn = child(item, "isbn").orEmpty(), isbn13 = child(item, "isbn13").orEmpty(),
                cover = (child(item, "book_large_image_url") ?: child(item, "book_medium_image_url") ?: child(item, "book_image_url") ?: child(item, "book_small_image_url")).orEmpty()
                    .takeUnless { it.contains("nophoto") }.orEmpty(),
                averageRating = child(item, "average_rating")?.toFloatOrNull()?.takeIf { it > 0f },
                userRating = child(item, "user_rating")?.toIntOrNull()?.coerceIn(0, 5) ?: 0,
                readAt = date(child(item, "user_read_at")), dateAdded = date(child(item, "user_date_added")),
                pages = child(item, "num_pages")?.toIntOrNull() ?: item.selectFirst("num_pages")?.text()?.trim()?.toIntOrNull() ?: 0,
                published = child(item, "book_published").orEmpty(), link = child(item, "link").orEmpty(),
                otherShelves = child(item, "user_shelves")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
        }
    }

    /** A book that is stored: the item as last seen and the shelf it was in. */
    data class Stored(val item: GoodreadsItem, val shelf: String)

    class Plan(val upserts: List<Stored>, val added: Int, val updated: Int, val removed: List<Long>)

    /**
     * Compares the stored shelves with what the feeds returned. [fetched] holds the books of the shelves that were read successfully
     * ([readShelves]); books of a shelf that could not be read are left alone, so an outage never deletes anything.
     * A book that is no longer on any shelf that was read is removed from the Goodreads view.
     */
    fun plan(existing: List<Stored>, fetched: List<Stored>, readShelves: Set<String>): Plan {
        val seen = LinkedHashMap<Long, Stored>()
        for (f in fetched) seen.putIfAbsent(f.item.bookId, f) // one record per book, even if it shows up in two feeds
        val old = existing.associateBy { it.item.bookId }
        val upserts = ArrayList<Stored>()
        var added = 0; var updated = 0
        for ((id, f) in seen) {
            val o = old[id]
            if (o == null) { added++; upserts += f } else if (o != f) { updated++; upserts += f }
        }
        val removed = existing.filter { it.shelf in readShelves && it.item.bookId !in seen }.map { it.item.bookId }
        return Plan(upserts, added, updated, removed)
    }

    fun shelfLabel(shelf: String) = when (shelf) { "read" -> tr("Okundu", "Read", "Leídos"); "currently-reading" -> tr("Okunuyor", "Reading", "Leyendo"); "to-read" -> tr("Okunacak", "To read", "Por leer"); else -> shelf }

    /** Splits CSV text into rows (quotes, doubled quotes and line breaks inside quoted fields are handled). */
    fun csvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>(); var row = ArrayList<String>(); val f = StringBuilder(); var q = false; var i = 0
        val t = text.removePrefix("\uFEFF")
        while (i < t.length) {
            val c = t[i]
            if (q) { if (c == '"') { if (i + 1 < t.length && t[i + 1] == '"') { f.append('"'); i++ } else q = false } else f.append(c) }
            else when (c) {
                '"' -> q = true
                ',' -> { row.add(f.toString()); f.setLength(0) }
                '\n', '\r' -> { if (c == '\r' && i + 1 < t.length && t[i + 1] == '\n') i++; row.add(f.toString()); f.setLength(0); if (row.any { it.isNotEmpty() }) rows.add(row); row = ArrayList() }
                else -> f.append(c)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row.add(f.toString()); if (row.any { it.isNotEmpty() }) rows.add(row) }
        return rows
    }

    /** Reads Goodreads' "Export Library" CSV. Books on shelves other than read / currently-reading / to-read are skipped. The export has no cover links. */
    fun parseCsv(text: String): List<Stored> {
        val rows = csvRows(text)
        if (rows.isEmpty()) throw GoodreadsFeedException(FeedProblem.EMPTY, tr("Dosya boş", "The file is empty", "El archivo está vacío"))
        val h = rows[0].map { it.trim() }
        fun col(n: String) = h.indexOf(n)
        val cId = col("Book Id"); val cTitle = col("Title"); val cShelf = col("Exclusive Shelf")
        if (cId < 0 || cTitle < 0 || cShelf < 0) throw GoodreadsFeedException(FeedProblem.PARSE, tr("Bu bir Goodreads dışa aktarma dosyası değil", "This isn't a Goodreads export file", "No es un archivo exportado de Goodreads"))
        fun v(r: List<String>, c: Int) = if (c in r.indices) r[c].trim().removePrefix("=").trim('"').trim() else ""
        val cAuthor = col("Author"); val cIsbn = col("ISBN"); val cIsbn13 = col("ISBN13"); val cMy = col("My Rating"); val cAvg = col("Average Rating")
        val cPages = col("Number of Pages"); val cYear = col("Year Published"); val cRead = col("Date Read"); val cAdded = col("Date Added"); val cShelves = col("Bookshelves")
        return rows.drop(1).mapNotNull { r ->
            val id = v(r, cId).toLongOrNull() ?: return@mapNotNull null
            val shelf = v(r, cShelf); if (shelf !in SHELVES) return@mapNotNull null
            val title = v(r, cTitle).ifEmpty { return@mapNotNull null }
            Stored(GoodreadsItem(id, title, v(r, cAuthor), v(r, cIsbn), v(r, cIsbn13), "", v(r, cAvg).toFloatOrNull()?.takeIf { it > 0f },
                v(r, cMy).toIntOrNull()?.coerceIn(0, 5) ?: 0, date(v(r, cRead)), date(v(r, cAdded)), v(r, cPages).toIntOrNull() ?: 0, v(r, cYear),
                "https://www.goodreads.com/book/show/$id", v(r, cShelves).split(',').map { it.trim() }.filter { it.isNotEmpty() }), shelf)
        }
    }
}
