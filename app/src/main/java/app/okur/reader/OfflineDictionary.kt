package app.okur.reader

import app.okur.engine.tr
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.okur.OkurApp
import app.okur.data.Book
import app.okur.data.VocabEntry
import app.okur.engine.DictEntry
import app.okur.engine.DictionaryCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * English → Turkish dictionary that works without a connection: the FreeDict English–Turkish data (36,000+ headwords, GPL; see assets/dict/LICENSE.txt),
 * kept as a sorted file in the app and searched with a binary search. Inflected forms are traced back to their headword.
 */
/** The offline dictionaries shipped in the app (assets/dict). The user's choice is kept in [DictPrefs]. */
enum class Dict(val id: String, private val text: () -> String, val file: String, val credit: String) {
    EN_TR("en-tr", { tr("İngilizce → Türkçe", "English → Turkish", "Inglés → Turco") }, "en-tr.tsv", "FreeDict (GPL)"),
    EN_EN("en-en", { tr("İngilizce → İngilizce", "English → English", "Inglés → Inglés") }, "en-en.tsv", "Princeton WordNet 3.1"),
    ES_EN("es-en", { tr("İspanyolca → İngilizce", "Spanish → English", "Español → Inglés") }, "es-en.tsv", "FreeDict (GPL) + Wiktionary (CC BY-SA)"),
    EN_ES("en-es", { tr("İngilizce → İspanyolca", "English → Spanish", "Inglés → Español") }, "en-es.tsv", "Wiktionary (CC BY-SA 4.0)"),
    EN_ZH("en-zh", { tr("İngilizce → Çince", "English → Chinese", "Inglés → Chino") }, "en-zh.tsv", "Wiktionary (CC BY-SA 4.0)"),
    EN_FR("en-fr", { tr("İngilizce → Fransızca", "English → French", "Inglés → Francés") }, "en-fr.tsv", "Wiktionary (CC BY-SA 4.0)"),
    EN_DE("en-de", { tr("İngilizce → Almanca", "English → German", "Inglés → Alemán") }, "en-de.tsv", "Wiktionary (CC BY-SA 4.0)");
    val label get() = text()
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: EN_TR }
}

object DictPrefs {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("dict", Context.MODE_PRIVATE)
    fun selected(c: Context): Dict = Dict.of(p(c).getString("selected", tr("en-tr", "en-en", "en-es")))
    fun select(c: Context, d: Dict) { p(c).edit().putString("selected", d.id).apply() }
}

/**
 * Dictionaries that work without a connection: sorted files in the app (see assets/dict/LICENSE-*.txt), searched with a binary search.
 * Inflected forms are traced back to their headword. One file is loaded the first time it is used.
 */
object OfflineDictionary {
    private val cores = HashMap<String, DictionaryCore>()
    private val mutex = Mutex()

    private suspend fun load(context: Context, d: Dict): DictionaryCore {
        synchronized(cores) { cores[d.id] }?.let { return it }
        return mutex.withLock {
            synchronized(cores) { cores[d.id] } ?: withContext(Dispatchers.IO) {
                val k = ArrayList<String>(80000); val v = ArrayList<String>(80000)
                context.assets.open("dict/${d.file}").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) { val t = line.indexOf('\t'); if (t > 0) { k += line.substring(0, t); v += line.substring(t + 1) } }
                }
                DictionaryCore(k.toTypedArray(), v.toTypedArray())
            }.also { c -> synchronized(cores) { cores[d.id] = c } }
        }
    }

    /** A word, an entry such as "a la carte", or up to three words. Null if nothing is found. */
    suspend fun lookup(context: Context, raw: String, dict: Dict = DictPrefs.selected(context)): DictEntry? = load(context, dict).lookup(raw)
    fun shorten(meaning: String) = DictionaryCore.shorten(meaning)
    fun lines(meaning: String) = DictionaryCore.lines(meaning)
}

object Connectivity {
    fun online(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

/** The vocabulary notebook: words the reader translated. One row per word; translating it again only counts it again. */
object Vocabulary {
    fun qualifies(text: String): Boolean {
        val t = text.replace(Regex("\\s+"), " ").trim()
        return t.isNotEmpty() && t.length <= 40 && t.count { it == ' ' } < 4 && t.any { it.isLetter() }
    }

    suspend fun save(app: OkurApp, text: String, meaning: String, book: Book) {
        val word = text.replace(Regex("\\s+"), " ").trim().trim('.', ',', ';', ':', '!', '?', '"', '“', '”', '(', ')')
        if (word.isEmpty()) return
        val key = word.lowercase(Locale.ENGLISH).replace('’', '\'')
        val dao = app.db.dao(); val now = System.currentTimeMillis()
        val old = dao.vocabByKey(key)
        if (old == null) dao.upsertVocab(VocabEntry(word = word, wordKey = key, meaning = meaning, bookId = book.id, bookTitle = book.title, createdAt = now, lastAt = now))
        else dao.upsertVocab(old.copy(lastAt = now, count = old.count + 1, meaning = old.meaning.ifBlank { meaning }))
    }
}
