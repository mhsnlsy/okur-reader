package app.okur.data

import app.okur.engine.tr
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class ReadingStatus(private val text: () -> String) { TO_READ({ tr("Okunacak", "To read") }), READING({ tr("Okunuyor", "Reading") }), FINISHED({ tr("Tamamlandı", "Finished") }); val label get() = text() }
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

    @Query("UPDATE books SET location = :location, progress = :progress, currentPage = :page, totalPages = :pages, lastOpenedAt = :at, readingStatus = :status WHERE id = :id")
    suspend fun savePosition(id: Long, location: String, progress: Float, page: Int, pages: Int, at: Long, status: ReadingStatus)
    @Query("UPDATE books SET lastOpenedAt = :at WHERE id = :id") suspend fun touch(id: Long, at: Long)
    @Query("UPDATE books SET readingStatus = :status WHERE id = :id") suspend fun setStatus(id: Long, status: ReadingStatus)
    @Query("UPDATE books SET visited = :visited WHERE id = :id") suspend fun setVisited(id: Long, visited: String)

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
    entities = [Book::class, Bookmark::class, Highlight::class, ReadingHistory::class, BookSettings::class, ThemeProfile::class, Shelf::class, BookShelf::class, GoodreadsBook::class, VocabEntry::class],
    version = 3, exportSchema = true, autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, AppDatabase::class.java, "okur.db").build()
    }
}
