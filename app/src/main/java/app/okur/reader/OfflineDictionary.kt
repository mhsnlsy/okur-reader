package app.okur.reader

import app.okur.engine.tr
import android.content.Context
import app.okur.engine.DictEntry
import app.okur.engine.DictionaryCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * English → Turkish dictionary that works without a connection: the FreeDict English–Turkish data (36,000+ headwords, GPL; see assets/dict/LICENSE.txt),
 * kept as a sorted file in the app and searched with a binary search. Inflected forms are traced back to their headword.
 */
/** The offline dictionaries shipped in the app (assets/dict).  */
enum class Dict(val id: String, private val text: () -> String, val file: String, val credit: String) {
    EN_TR("en-tr", { tr("İngilizce → Türkçe", "English → Turkish", "Inglés → Turco") }, "en-tr.tsv", "FreeDict (GPL)"),
    EN_EN("en-en", { tr("İngilizce → İngilizce", "English → English", "Inglés → Inglés") }, "en-en.tsv", "Princeton WordNet 3.1"),
    ES_EN("es-en", { tr("İspanyolca → İngilizce", "Spanish → English", "Español → Inglés") }, "es-en.tsv", "FreeDict (GPL) + Wiktionary (CC BY-SA)"),
    EN_ES("en-es", { tr("İngilizce → İspanyolca", "English → Spanish", "Inglés → Español") }, "en-es.tsv", "Wiktionary (CC BY-SA 4.0)");
    val label get() = text()
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: EN_TR }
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
    suspend fun lookup(context: Context, raw: String, dict: Dict): DictEntry? = load(context, dict).lookup(raw)
    /** A selection in a mixed book may be in either language: the foreign one is tried first. */
    suspend fun any(context: Context, raw: String, plan: app.okur.engine.weave.WeavePlan?): String? {
        val order = when { plan?.source == "en" -> listOf(Dict.EN_TR, Dict.ES_EN); plan?.target == "es" -> listOf(Dict.ES_EN, Dict.EN_TR); else -> listOf(Dict.EN_TR, Dict.ES_EN) }
        return order.firstNotNullOfOrNull { lookup(context, raw, it)?.short }
    }
    fun shorten(meaning: String) = DictionaryCore.shorten(meaning)
    fun lines(meaning: String) = DictionaryCore.lines(meaning)
}
