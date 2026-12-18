package app.okur.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The shipped dictionary files load, are sorted for the binary search, and answer typical lookups. */
class DictionaryFilesTest {
    private fun core(name: String): DictionaryCore {
        val f = File("../app/src/main/assets/dict/$name.tsv")
        val k = ArrayList<String>(); val v = ArrayList<String>()
        f.forEachLine { l -> val t = l.indexOf('\t'); if (t > 0) { k += l.substring(0, t); v += l.substring(t + 1) } }
        for (i in 1 until k.size) assertTrue("$name not sorted at ${k[i]}", k[i - 1] < k[i])
        return DictionaryCore(k.toTypedArray(), v.toTypedArray())
    }
    private fun has(name: String, word: String, vararg parts: String) {
        val e = core(name).lookup(word)
        assertNotNull("$name: $word", e)
        for (p in parts) assertTrue("$name $word: ${e!!.meaning}", e.meaning.contains(p, ignoreCase = true))
    }
    @Test fun english() { has("en-en", "house", "dwelling"); has("en-en", "running", "run") }
    @Test fun spanishToEnglish() { has("es-en", "casa", "house") }
    @Test fun englishToSpanish() { has("en-es", "house", "casa") }
    @Test fun englishToFrench() { has("en-fr", "house", "maison") }
    @Test fun englishToGerman() { has("en-de", "house", "Haus") }
    @Test fun englishToChinese() { has("en-zh", "house", "房") }
    @Test fun turkishStillThere() { has("en-tr", "house", "ev") }
}
