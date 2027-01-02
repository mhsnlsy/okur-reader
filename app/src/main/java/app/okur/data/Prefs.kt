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

private val Context.store by preferencesDataStore("dil")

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

}
