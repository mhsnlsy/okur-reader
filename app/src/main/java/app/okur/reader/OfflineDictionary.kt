package app.okur.reader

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
object OfflineDictionary {
    private var core: DictionaryCore? = null
    private val mutex = Mutex()

    private suspend fun load(context: Context): DictionaryCore {
        core?.let { return it }
        return mutex.withLock {
            core ?: withContext(Dispatchers.IO) {
                val k = ArrayList<String>(36000); val v = ArrayList<String>(36000)
                context.assets.open("dict/en-tr.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) { val t = line.indexOf('\t'); if (t > 0) { k += line.substring(0, t); v += line.substring(t + 1) } }
                }
                DictionaryCore(k.toTypedArray(), v.toTypedArray())
            }.also { core = it }
        }
    }

    /** A word, an entry such as "a la carte", or up to three words. Null if nothing is found. */
    suspend fun lookup(context: Context, raw: String): DictEntry? = load(context).lookup(raw)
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
