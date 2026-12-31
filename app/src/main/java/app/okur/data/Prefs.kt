package app.okur.data

import app.okur.engine.tr
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import app.okur.engine.ReadingConfig
import app.okur.engine.readingConfig
import app.okur.engine.toJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class UiTheme(private val text: () -> String) { SYSTEM({ tr("Sistem", "System", "Sistema") }), LIGHT({ tr("Açık", "Light", "Claro") }), DARK({ tr("Koyu", "Dark", "Oscuro") }); val label get() = text() }
enum class SortBy(private val text: () -> String) { RECENT({ tr("Son okunan", "Recently read", "Leídos recientemente") }), ADDED({ tr("Eklenme", "Date added", "Fecha de alta") }), TITLE({ tr("Ad", "Title", "Título") }), AUTHOR({ tr("Yazar", "Author", "Autor") }), PROGRESS({ tr("İlerleme", "Progress", "Progreso") }); val label get() = text() }
/** How the pages of a PDF are shown; the names are those of the Mac and iPhone apps. */
enum class PdfMode(private val text: () -> String) { CONT({ tr("Sürekli kaydırma", "Continuous scroll", "Desplazamiento continuo") }), SINGLE({ tr("Tek sayfa", "One page", "Una página") }), TWO({ tr("İki sayfa", "Two pages", "Dos páginas") }); val label get() = text() }

enum class PdfFit(private val text: () -> String) { PAGE({ tr("Sayfaya sığdır", "Fit page", "Ajustar a la página") }), WIDTH({ tr("Genişliğe sığdır", "Fit width", "Ajustar al ancho") }); val label get() = text() }

enum class WarmMode(private val text: () -> String) { OFF({ tr("Kapalı", "Off", "No") }), ON({ tr("Açık", "On", "Sí") }), EVENING({ tr("19.00–07.00", "7 pm – 7 am", "19:00 – 7:00") }); val label get() = text() }

/** General app settings. */
data class AppSettings(
    val uiTheme: UiTheme = UiTheme.SYSTEM,
    val grid: Boolean = true,
    val sort: SortBy = SortBy.RECENT,
    val openLastBook: Boolean = false,
    val speechRate: Float = 1f,
    /** Screen brightness while reading, 0..1; negative follows the phone. */
    val brightness: Float = -1f,
    val warmMode: WarmMode = WarmMode.OFF,
    /** Strength of the blue light filter, 0..1. */
    val warmth: Float = 0.45f,
)

/** PDF display settings, separate from the reflowable text settings. */
data class PdfSettings(val fit: PdfFit = PdfFit.PAGE, val applyTheme: Boolean = true, val dim: Float = 0f, val mode: PdfMode = PdfMode.SINGLE,
    /** Turning a page keeps the zoom, and how far to the side the page was moved. */
    val keepZoom: Boolean = true)

private val Context.store by preferencesDataStore("okur")

class Prefs(private val context: Context) {
    private object Keys {
        val config = stringPreferencesKey("reader_config")
        val uiTheme = stringPreferencesKey("ui_theme")
        val grid = booleanPreferencesKey("grid")
        val sort = stringPreferencesKey("sort")
        val openLast = booleanPreferencesKey("open_last")
        val rate = floatPreferencesKey("speech_rate")
        val brightness = floatPreferencesKey("brightness")
        val warmMode = stringPreferencesKey("warm_mode")
        val warmth = floatPreferencesKey("warmth")
        val pdfFit = stringPreferencesKey("pdf_fit")
        val pdfMode = stringPreferencesKey("pdf_mode")
        val pdfKeepZoom = booleanPreferencesKey("pdf_keep_zoom")
        val pdfTheme = booleanPreferencesKey("pdf_theme")
        val pdfDim = floatPreferencesKey("pdf_dim")
        val mapAllowed = booleanPreferencesKey("map_allowed")
        val grId = stringPreferencesKey("gr_user_id")
        val grKey = stringPreferencesKey("gr_key")
        val grLast = longPreferencesKey("gr_last_at")
        val grStatus = stringPreferencesKey("gr_status")
        val grMessage = stringPreferencesKey("gr_message")
        val grChanged = intPreferencesKey("gr_changed")
    }

    private inline fun <reified T : Enum<T>> enum(name: String?, fallback: T) = enumValues<T>().firstOrNull { it.name == name } ?: fallback

    /** Global default reading configuration (reader settings and text styles). */
    val config: Flow<ReadingConfig> = context.store.data.map { readingConfig(it[Keys.config]) ?: ReadingConfig() }.distinctUntilChanged()

    suspend fun setConfig(c: ReadingConfig) { context.store.edit { it[Keys.config] = c.toJson() } }

    val app: Flow<AppSettings> = context.store.data.map {
        AppSettings(enum(it[Keys.uiTheme], UiTheme.SYSTEM), it[Keys.grid] ?: true, enum(it[Keys.sort], SortBy.RECENT), it[Keys.openLast] ?: false, it[Keys.rate] ?: 1f, it[Keys.brightness] ?: -1f,
            enum(it[Keys.warmMode], WarmMode.OFF), it[Keys.warmth] ?: 0.45f)
    }.distinctUntilChanged()

    suspend fun setApp(a: AppSettings) {
        context.store.edit {
            it[Keys.uiTheme] = a.uiTheme.name; it[Keys.grid] = a.grid; it[Keys.sort] = a.sort.name
            it[Keys.openLast] = a.openLastBook; it[Keys.rate] = a.speechRate; it[Keys.brightness] = a.brightness
            it[Keys.warmMode] = a.warmMode.name; it[Keys.warmth] = a.warmth
        }
    }

    val pdf: Flow<PdfSettings> = context.store.data.map {
        PdfSettings(enum(it[Keys.pdfFit], PdfFit.PAGE), it[Keys.pdfTheme] ?: true, it[Keys.pdfDim] ?: 0f, enum(it[Keys.pdfMode], PdfMode.SINGLE), it[Keys.pdfKeepZoom] ?: true)
    }.distinctUntilChanged()

    suspend fun setPdf(p: PdfSettings) {
        context.store.edit { it[Keys.pdfFit] = p.fit.name; it[Keys.pdfTheme] = p.applyTheme; it[Keys.pdfDim] = p.dim; it[Keys.pdfMode] = p.mode.name; it[Keys.pdfKeepZoom] = p.keepZoom }
    }

    /** The reader has been told, and agreed, that the map looks place names up on the internet. */
    val mapAllowed: Flow<Boolean> = context.store.data.map { it[Keys.mapAllowed] ?: false }.distinctUntilChanged()
    suspend fun setMapAllowed(on: Boolean) { context.store.edit { it[Keys.mapAllowed] = on } }

    /** The Goodreads profile this app reads (the user's own profile is the default until it is changed). */
    val goodreads: Flow<GoodreadsConnection> = context.store.data.map {
        GoodreadsConnection(it[Keys.grId] ?: GoodreadsConnection.DEFAULT_USER, it[Keys.grKey].orEmpty(), it[Keys.grLast] ?: 0L, it[Keys.grStatus].orEmpty(), it[Keys.grMessage].orEmpty(), it[Keys.grChanged] ?: 0)
    }.distinctUntilChanged()

    suspend fun setGoodreads(c: GoodreadsConnection) {
        context.store.edit {
            it[Keys.grId] = c.userId; it[Keys.grKey] = c.key; it[Keys.grLast] = c.lastAt
            it[Keys.grStatus] = c.status; it[Keys.grMessage] = c.message; it[Keys.grChanged] = c.changed
        }
    }
}

/** provider = Goodreads (public RSS). [status]: "", "ok", "partial" or "error"; [lastAt] is the last time at least one shelf was read. */
data class GoodreadsConnection(val userId: String, val key: String = "", val lastAt: Long = 0, val status: String = "", val message: String = "", val changed: Int = 0) {
    val profileUrl get() = if (userId.isEmpty()) "" else app.okur.engine.GoodreadsRss.profileUrl(userId)
    companion object { const val DEFAULT_USER = "" }
}
