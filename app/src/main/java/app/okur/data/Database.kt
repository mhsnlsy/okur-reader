package app.okur.data

import app.okur.engine.tr
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class ReadingStatus(private val text: () -> String) { TO_READ({ tr("Okunacak", "To read", "Por leer") }), READING({ tr("Okunuyor", "Reading", "Leyendo") }), FINISHED({ tr("Tamamlandı", "Finished", "Terminados") }); val label get() = text() }
enum class FileType { EPUB, MOBI, PDF, DOC, DOCX, TXT, RTF, HTML }

@Entity(tableName = "books", indices = [Index(value = ["fingerprint"], unique = true)])
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String,
    /** Where the book was added from. The app reads its own private copy. */
    val fileUri: String,
    val fileType: FileType,
    val coverUri: String? = null,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val progress: Float = 0f,
    val addedAt: Long,
    val lastOpenedAt: Long = 0,
    /** When the place in the book last changed by reading or jumping; opening a book does not count. Decides between devices. 0: before 1.22. */
    @ColumnInfo(defaultValue = "0") val movedAt: Long = 0,
    val readingStatus: ReadingStatus = ReadingStatus.TO_READ,
    /** "chapter:offset" for EPUB and MOBI, page index for PDF. */
    val location: String = "",
    val fingerprint: String,
    val fileSize: Long = 0,
    val fileName: String = "",
    val description: String = "",
    val publisher: String = "",
    val language: String = "",
    val format: String = "",
    val publishDate: String = "",
    val identifier: String = "",
    /** Links already followed, one per line. */
    val visited: String = "",
    /** The end of what has been read, "chapter:offset"; the map of the book shows nothing beyond it. */
    @ColumnInfo(defaultValue = "") val reach: String = "",
    /** How words of another language are mixed in ([app.okur.engine.weave.WeavePlan] as JSON); "" for the plain text. Places stay those of the plain text either way. */
    @ColumnInfo(defaultValue = "") val weave: String = "",
)

private const val BOOK = "bookId"

@Entity(tableName = "bookmarks", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)], indices = [Index(BOOK)])
data class Bookmark(@PrimaryKey(autoGenerate = true) val id: Long = 0, val bookId: Long, val location: String, val title: String, val createdAt: Long)

@Entity(tableName = "highlights", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)], indices = [Index(BOOK)])
data class Highlight(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val bookId: Long, val selectedText: String,
    /** "chapter:start:end" or "page:start:end" */
    val location: String, val color: String, val note: String = "", val createdAt: Long,
)

/** One row per reading session. */
@Entity(tableName = "reading_history", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)], indices = [Index(BOOK)])
data class ReadingHistory(@PrimaryKey(autoGenerate = true) val id: Long = 0, val bookId: Long, val lastPosition: String, val readingTime: Long, val lastReadAt: Long)

/**
 * A place named in a book. [mentions] holds every "chapter:offset", the first one first. What the reader changed ([user]) or removed ([hidden])
 * survives a new scan: the scan never touches such a row, and [key] keeps it from bringing the place back.
 */
@Entity(tableName = "places", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)], indices = [Index(BOOK)])
data class BookPlace(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val bookId: Long, val key: String, val name: String, val kind: String,
    val lat: Double?, val lon: Double?, val status: String, val about: String, val mentions: String, val sentence: String,
    val user: Boolean = false, val hidden: Boolean = false,
    /** When the reader last changed, removed or put it back; the newest change wins between devices. */
    @ColumnInfo(defaultValue = "0") val at: Long = 0,
)

/** How far the search for the places of a book has come. [state]: "running", "done", or "offline" when names are still waiting for a connection. */
@Entity(tableName = "place_scans", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)])
data class PlaceScan(@PrimaryKey val bookId: Long, val version: Int, val state: String, val at: Long)

/** Reading settings that belong to one book only. */
@Entity(tableName = "book_settings", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)])
data class BookSettings(@PrimaryKey val bookId: Long, val config: String)

@Entity(tableName = "theme_profiles")
data class ThemeProfile(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val config: String)

@Entity(tableName = "collections", indices = [Index(value = ["name"], unique = true)])
data class Shelf(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "book_collection", primaryKeys = [BOOK, "collectionId"], indices = [Index("collectionId")],
    foreignKeys = [
        ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE),
        ForeignKey(Shelf::class, ["id"], ["collectionId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class BookShelf(val bookId: Long, val collectionId: Long)

data class BookTime(val bookId: Long, val total: Long)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM books") fun books(): Flow<List<Book>>
    @Query("SELECT * FROM books WHERE id = :id") fun bookFlow(id: Long): Flow<Book?>
    @Query("SELECT * FROM books WHERE id = :id") suspend fun book(id: Long): Book?
    @Query("SELECT * FROM books WHERE fingerprint = :f") suspend fun byFingerprint(f: String): Book?
    @Query("SELECT * FROM books ORDER BY lastOpenedAt DESC LIMIT 1") suspend fun lastOpened(): Book?
    @Insert suspend fun insert(b: Book): Long
    @Update suspend fun update(b: Book)
    @Query("DELETE FROM books WHERE id = :id") suspend fun delete(id: Long)

    @Query("UPDATE books SET location = :location, progress = :progress, currentPage = :page, totalPages = :pages, lastOpenedAt = MAX(lastOpenedAt, :at), movedAt = :at, readingStatus = :status WHERE id = :id")
    suspend fun savePosition(id: Long, location: String, progress: Float, page: Int, pages: Int, at: Long, status: ReadingStatus)
    /** The page count of a place that did not change, or the first place of a new book. */
    @Query("UPDATE books SET location = :location, progress = :progress, currentPage = :page, totalPages = :pages WHERE id = :id AND location IN ('', :location)")
    suspend fun saveSamePlace(id: Long, location: String, progress: Float, page: Int, pages: Int)
    @Query("UPDATE books SET movedAt = CASE WHEN movedAt = 0 THEN MAX(lastOpenedAt, 1) ELSE movedAt END, lastOpenedAt = :at WHERE id = :id") suspend fun touch(id: Long, at: Long)
    @Query("UPDATE books SET readingStatus = :status WHERE id = :id") suspend fun setStatus(id: Long, status: ReadingStatus)
    @Query("UPDATE books SET visited = :visited WHERE id = :id") suspend fun setVisited(id: Long, visited: String)

    @Query("UPDATE books SET reach = :reach WHERE id = :id") suspend fun setReach(id: Long, reach: String)
    @Query("UPDATE books SET weave = :weave WHERE id = :id") suspend fun setWeave(id: Long, weave: String)
    @Query("SELECT * FROM words ORDER BY lastAt DESC") fun words(): Flow<List<Word>>
    @Query("SELECT * FROM words WHERE id = :id") suspend fun word(id: String): Word?
    @Query("SELECT * FROM words WHERE target = :target") suspend fun wordsIn(target: String): List<Word>
    @Upsert suspend fun save(w: Word)
    @Query("SELECT * FROM places WHERE bookId = :id") fun places(id: Long): Flow<List<BookPlace>>
    @Query("SELECT * FROM places WHERE bookId = :id") suspend fun placesNow(id: Long): List<BookPlace>
    @Insert suspend fun insert(p: BookPlace): Long
    @Update suspend fun update(p: BookPlace)
    @Query("DELETE FROM places WHERE bookId = :id AND user = 0 AND hidden = 0") suspend fun clearFoundPlaces(id: Long)
    /** New results of a search; what the reader changed or removed stays as it is. */
    @Transaction suspend fun replaceFoundPlaces(id: Long, list: List<BookPlace>) {
        val old = placesNow(id); val mine = old.filter { it.user || it.hidden }.map { it.key }.toSet(); val before = old.associateBy { it.key }
        clearFoundPlaces(id)
        list.filter { it.key !in mine }.forEach { insert(it.copy(id = before[it.key]?.id ?: 0, at = before[it.key]?.at ?: 0)) }
    }
    @Query("SELECT * FROM place_scans WHERE bookId = :id") fun placeScan(id: Long): Flow<PlaceScan?>
    @Query("SELECT * FROM place_scans WHERE bookId = :id") suspend fun placeScanNow(id: Long): PlaceScan?
    @Upsert suspend fun setPlaceScan(s: PlaceScan)

    @Query("SELECT * FROM bookmarks WHERE bookId = :id ORDER BY createdAt DESC") fun bookmarks(id: Long): Flow<List<Bookmark>>
    @Insert suspend fun insert(b: Bookmark): Long
    @Delete suspend fun delete(b: Bookmark)

    @Query("SELECT * FROM highlights WHERE bookId = :id ORDER BY createdAt DESC") fun highlights(id: Long): Flow<List<Highlight>>
    @Insert suspend fun insert(h: Highlight): Long
    @Update suspend fun update(h: Highlight)
    @Delete suspend fun delete(h: Highlight)

    @Insert suspend fun insert(h: ReadingHistory): Long
    @Query("SELECT * FROM reading_history ORDER BY lastReadAt DESC") fun history(): Flow<List<ReadingHistory>>
    @Query("SELECT bookId, SUM(readingTime) AS total FROM reading_history GROUP BY bookId") fun readingTimes(): Flow<List<BookTime>>

    @Query("SELECT config FROM book_settings WHERE bookId = :id") fun bookConfig(id: Long): Flow<String?>
    @Upsert suspend fun setBookConfig(s: BookSettings)
    @Query("DELETE FROM book_settings WHERE bookId = :id") suspend fun clearBookConfig(id: Long)
    @Query("DELETE FROM book_settings") suspend fun clearAllBookConfigs()

    @Query("SELECT * FROM theme_profiles ORDER BY name") fun profiles(): Flow<List<ThemeProfile>>
    @Insert suspend fun insert(p: ThemeProfile): Long
    @Delete suspend fun delete(p: ThemeProfile)

    @Query("SELECT * FROM collections ORDER BY name") fun shelves(): Flow<List<Shelf>>
    @Query("SELECT * FROM book_collection") fun bookShelves(): Flow<List<BookShelf>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(s: Shelf): Long
    @Delete suspend fun delete(s: Shelf)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(b: BookShelf)
    @Delete suspend fun remove(b: BookShelf)

    @Query("SELECT * FROM goodreads_books") fun goodreads(): Flow<List<GoodreadsBook>>
    @Query("SELECT * FROM goodreads_books") suspend fun goodreadsNow(): List<GoodreadsBook>
    @Upsert suspend fun upsertGoodreads(list: List<GoodreadsBook>)
    @Query("DELETE FROM goodreads_books WHERE bookId IN (:ids)") suspend fun deleteGoodreads(ids: List<Long>)
    @Query("DELETE FROM goodreads_books") suspend fun clearGoodreads()

    @Query("SELECT * FROM vocabulary ORDER BY lastAt DESC") fun vocabulary(): Flow<List<VocabEntry>>
    @Query("SELECT * FROM vocabulary WHERE wordKey = :key") suspend fun vocabByKey(key: String): VocabEntry?
    @Upsert suspend fun upsertVocab(e: VocabEntry)
    @Query("DELETE FROM vocabulary WHERE id = :id") suspend fun deleteVocab(id: Long)
    @Query("DELETE FROM vocabulary") suspend fun clearVocab()
}

/** A word or short phrase the reader translated, for the vocabulary notebook. [wordKey] is the lower-cased word: one row per word. */
@Entity(tableName = "vocabulary", indices = [Index("wordKey", unique = true)])
data class VocabEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val word: String, val wordKey: String, val meaning: String,
    val bookId: Long, val bookTitle: String, val createdAt: Long, val lastAt: Long, val count: Int = 1,
)

/** A word of the built-in list the reader has met in a mixed book. [id] is "language|entry"; [right] counts right answers in a row when practising. */
@Entity(tableName = "words")
data class Word(@PrimaryKey val id: String, val target: String, val entry: String, val seen: Int = 0, val taps: Int = 0, val right: Int = 0, val known: Boolean = false, val firstAt: Long, val lastAt: Long)

/** A book of the user's public Goodreads shelves (RSS). Kept apart from the local library: nothing here is a file of the app. */
@Entity(tableName = "goodreads_books")
data class GoodreadsBook(
    @PrimaryKey val bookId: Long, val title: String, val author: String, val isbn: String, val isbn13: String, val coverUrl: String,
    val averageRating: Float?, val userRating: Int, val shelf: String, val readAt: Long, val addedAt: Long, val pages: Int,
    val published: String, val link: String, val otherShelves: String, val updatedAt: Long,
)

fun GoodreadsBook.stored() = app.okur.engine.GoodreadsRss.Stored(
    app.okur.engine.GoodreadsItem(bookId, title, author, isbn, isbn13, coverUrl, averageRating, userRating, readAt, addedAt, pages, published, link,
        otherShelves.split('\n').filter { it.isNotEmpty() }), shelf)

fun app.okur.engine.GoodreadsRss.Stored.entity(now: Long) = item.let {
    GoodreadsBook(it.bookId, it.title, it.author, it.isbn, it.isbn13, it.cover, it.averageRating, it.userRating, shelf, it.readAt, it.dateAdded, it.pages,
        it.published, it.link, it.otherShelves.joinToString("\n"), now)
}

/** Schema changes need a Migration here; exported schemas are kept in app/schemas. */
@Database(
    entities = [Book::class, Bookmark::class, Highlight::class, ReadingHistory::class, BookSettings::class, ThemeProfile::class, Shelf::class, BookShelf::class, GoodreadsBook::class, VocabEntry::class, BookPlace::class, PlaceScan::class, Word::class],
    version = 7, exportSchema = true, autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6), AutoMigration(6, 7)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, AppDatabase::class.java, "okur.db").build()
    }
}
