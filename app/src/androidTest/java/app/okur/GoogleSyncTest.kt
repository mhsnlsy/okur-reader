package app.okur

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.okur.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Signs in to a local stand-in for Google, reads what the Mac wrote there, then writes back. */
@RunWith(AndroidJUnit4::class)
class GoogleSyncTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as OkurApp

    @Test fun googleRoundTrip() { runBlocking {
        val dao = app.db.dao()
        dao.books().first().forEach { app.library.remove(it, false) }
        app.sync.googleSignOut()
        app.sync.debugGoogle("http://10.0.2.2:8765")
        var shown = ""
        val email = app.sync.googleSignIn { c, _ -> shown = c }
        assertEquals("ABCD-EFGH", shown); assertEquals("okur.test@example.com", email)
        println("SYNC1: " + app.sync.run())
        val books = dao.books().first()
        assertEquals(2, books.size)
        val epub = books.single { it.fileType == FileType.EPUB }; val pdf = books.single { it.fileType == FileType.PDF }
        assertEquals("2:120", epub.location)
        assertEquals(1, dao.bookmarks(epub.id).first().size)
        val hl = dao.highlights(pdf.id).first()
        assertEquals(1, hl.size); assertEquals("mac pdf notu", hl[0].note); assertTrue(hl[0].location.contains("@"))
        assertEquals(900000L, dao.history().first().filter { it.bookId == epub.id }.sumOf { it.readingTime })

        // changes on the phone
        val mark = dao.bookmarks(epub.id).first()[0]
        dao.delete(mark)
        dao.insert(Bookmark(bookId = epub.id, location = "3:77", title = "telefon yer imi", createdAt = System.currentTimeMillis()))
        dao.insert(Highlight(bookId = pdf.id, selectedText = "telefon pdf", location = "0:-1:-1@0.5000,0.2000,0.8000,0.2300", color = "#64B5F6", note = "telefon pdf notu", createdAt = System.currentTimeMillis()))
        dao.insert(Highlight(bookId = pdf.id, selectedText = "eski", location = "0:5:25", color = "#F48FB1", note = "eski pdf notu", createdAt = System.currentTimeMillis() + 1))
        dao.savePosition(epub.id, "4:9", 0.5f, 7, 23, System.currentTimeMillis() + 5, ReadingStatus.READING)
        dao.setStatus(epub.id, ReadingStatus.FINISHED)
        dao.insert(ReadingHistory(bookId = epub.id, lastPosition = "4:9", readingTime = 120000, lastReadAt = System.currentTimeMillis()))
        Thread.sleep(30)
        println("SYNC2: " + app.sync.run())
        println("SYNC3: " + app.sync.run())
    } }
}
