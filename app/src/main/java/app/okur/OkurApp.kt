package app.okur

import android.app.Application
import app.okur.data.AppDatabase
import app.okur.data.FontStore
import app.okur.data.Library
import app.okur.data.Prefs
import app.okur.reader.Voice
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
    val voice by lazy { Voice(this) }
}
