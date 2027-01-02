package app.okur

import android.app.Application
import app.okur.data.AppDatabase
import app.okur.data.FontStore
import app.okur.data.Library
import app.okur.data.Prefs
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Small manual dependency container. */
class OkurApp : Application() {
    /** Outlives screens so that the last position is written even while the reader closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val db by lazy { AppDatabase.create(this) }
    val prefs by lazy { Prefs(this) }
    val fonts by lazy { FontStore(this) }
    val library by lazy { Library(this, db) }
    val sync by lazy { app.okur.data.Sync(this) }
    val places by lazy { app.okur.data.BookPlaces(this) }
    val goodreads by lazy { app.okur.data.Goodreads(this) }

    val voice by lazy { app.okur.reader.Voice(this) }

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
    }
}
