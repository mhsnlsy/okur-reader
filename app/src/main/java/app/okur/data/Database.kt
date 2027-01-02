package app.okur.data

import app.okur.engine.tr
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class ReadingStatus(private val text: () -> String) { TO_READ({ tr("Okunacak", "To read", "Por leer") }), READING({ tr("Okunuyor", "Reading", "Leyendo") }), FINISHED({ tr("Tamamlandı", "Finished", "Terminados") }); val label get() = text() }
enum class FileType { EPUB, MOBI, DOC, DOCX, TXT, RTF, HTML }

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
    /** When the place in the book last changed by reading or jumping; opening a book does not count. */
    val movedAt: Long = 0,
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
    /** The end of what has been read, "chapter:offset"; words count as met up to here. */
    val reach: String = "",
    /** How the foreign words are mixed in ([app.okur.engine.weave.WeavePlan] as JSON); "" until the reader has chosen, "off" for the plain text. */
    val weave: String = "",
    /** Share of the text in the other language, and how many words the book brings; known once it has been opened. */
    val mixShare: Float = 0f, val mixWords: Int = 0,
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

/** Reading settings that belong to one book only. */
@Entity(tableName = "book_settings", foreignKeys = [ForeignKey(Book::class, ["id"], [BOOK], onDelete = ForeignKey.CASCADE)])
data class BookSettings(@PrimaryKey val bookId: Long, val config: String)

@Entity(tableName = "theme_profiles")
data class ThemeProfile(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val config: String)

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

    @Query("UPDATE books SET weave = :weave WHERE id = :id") suspend fun setWeave(id: Long, weave: String)
    @Query("UPDATE books SET mixShare = :share, mixWords = :words WHERE id = :id") suspend fun setMix(id: Long, share: Float, words: Int)
    @Query("SELECT * FROM bookmarks WHERE bookId = :id") suspend fun bookmarksNow(id: Long): List<Bookmark>
    @Query("SELECT * FROM highlights WHERE bookId = :id") suspend fun highlightsNow(id: Long): List<Highlight>
    @Update suspend fun update(b: Bookmark)

    @Query("SELECT * FROM words ORDER BY lastAt DESC") fun words(): Flow<List<Word>>
    @Query("SELECT * FROM words WHERE id = :id") suspend fun word(id: String): Word?
    @Query("SELECT * FROM words WHERE target = :target") suspend fun wordsIn(target: String): List<Word>
    @Upsert suspend fun save(w: Word)
}

/** A word of the word list the reader has met. [id] is "language|entry"; [right] counts right answers in a row when practising. */
@Entity(tableName = "words")
data class Word(@PrimaryKey val id: String, val target: String, val entry: String, val seen: Int = 0, val taps: Int = 0, val right: Int = 0, val known: Boolean = false, val firstAt: Long, val lastAt: Long)

@Database(entities = [Book::class, Bookmark::class, Highlight::class, ReadingHistory::class, BookSettings::class, ThemeProfile::class, Word::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, AppDatabase::class.java, "dil.db").build()
    }
}
