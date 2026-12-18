package app.okur

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.okur.data.*
import app.okur.engine.Theme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Reads a folder written by the Mac app, then writes back; the host checks that the Mac app understands the answer. */
@RunWith(AndroidJUnit4::class)
class SyncTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as OkurApp

    private fun copyAssets(path: String, to: File) {
        val assets = inst.context.assets
        val list = assets.list(path) ?: emptyArray()
        if (list.isEmpty()) { to.parentFile?.mkdirs(); assets.open(path).use { i -> to.outputStream().use { i.copyTo(it) } } }
        else { to.mkdirs(); list.forEach { copyAssets("$path/$it", File(to, it)) } }
    }

    @Test fun macFolderRoundTrip() { runBlocking {
        val dir = File(app.filesDir, "xshared").apply { deleteRecursively() }
        copyAssets("xshared", dir)
        val fp = File(dir, "books").list()!!.first().substringBefore('.')
        val dao = app.db.dao()
        dao.books().first().forEach { app.library.remove(it, false) }
        app.sync.setFolder(Uri.fromFile(dir))
        val text = app.sync.run()
        println("SYNC1: $text")
        val book = dao.books().first().single { it.fingerprint == fp }
        assertEquals("2:120", book.location)
        assertEquals(0.3f, book.progress, 0.001f)
        val marks = dao.bookmarks(book.id).first()
        assertEquals(1, marks.size); assertEquals("mac yer imi", marks[0].title); assertEquals(1700000000000, marks[0].createdAt)
        val hl = dao.highlights(book.id).first()
        assertEquals(1, hl.size); assertEquals("mac notu", hl[0].note); assertEquals("#81C784", hl[0].color)
        assertTrue(dao.shelves().first().any { it.name == "Roman" })
        assertEquals(1, dao.bookShelves().first().size)
        val cfg = app.prefs.config.first()
        assertEquals(Theme.NIGHT, cfg.reader.theme)
        assertEquals("#000000", cfg.reader.palettes[Theme.NIGHT]?.background)
        assertEquals(150, cfg.styles.map.values.first().size)

        // local changes made on the phone
        dao.insert(Bookmark(bookId = book.id, location = "3:77", title = "telefon yer imi", createdAt = System.currentTimeMillis()))
        dao.insert(Highlight(bookId = book.id, selectedText = "telefon", location = "3:5:12", color = "#64B5F6", note = "telefon notu", createdAt = System.currentTimeMillis()))
        dao.savePosition(book.id, "4:9", 0.5f, 7, 23, System.currentTimeMillis() + 5, ReadingStatus.READING)
        dao.setStatus(book.id, ReadingStatus.FINISHED)
        dao.delete(marks[0]) // deleting the Mac's bookmark must reach the Mac
        Thread.sleep(30)
        println("SYNC2: " + app.sync.run())
        val mine = File(dir, "devices").list()!!.single { it.startsWith("android-") }
        val j = JSONObject(File(dir, "devices/$mine").readText())
        val b = j.getJSONObject("books").getJSONObject(fp)
        assertEquals("4:9", b.getString("location"))
        assertEquals("FINISHED", b.getString("status"))
        assertEquals(2, b.getJSONObject("bookmarks").length())
        assertTrue(b.getJSONObject("bookmarks").toString().contains("deleted"))
        assertEquals(2, b.getJSONObject("highlights").length())
        // second run changes nothing
        println("SYNC3: " + app.sync.run())
        File(app.filesDir, "xshared-out").deleteRecursively(); dir.copyRecursively(File(app.filesDir, "xshared-out"))
    } }
}
