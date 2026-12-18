package app.okur.engine

import org.junit.Assert.*
import org.junit.Test

class DictionaryCoreTest {
    private val core: DictionaryCore by lazy {
        val k = ArrayList<String>(); val v = ArrayList<String>()
        javaClass.getResourceAsStream("/en-tr.tsv")!!.bufferedReader().useLines { for (l in it) { val t = l.indexOf('\t'); if (t > 0) { k += l.substring(0, t); v += l.substring(t + 1) } } }
        DictionaryCore(k.toTypedArray(), v.toTypedArray())
    }
    private fun m(w: String) = core.lookup(w)?.meaning

    @Test fun plainWords() {
        assertTrue(m("abide")!!.contains("kalmak")); assertTrue(m("Abide,")!!.contains("kalmak")); assertTrue(m("  ABIDE ")!!.contains("kalmak"))
        assertNull(m("zzzzqx")); assertNull(m("")); assertNull(m("123"))
    }
    @Test fun inflectedForms() {
        assertEquals("jump", core.lookup("jumping")!!.headword); assertEquals("run", core.lookup("runs")!!.headword)
        assertEquals("carry", core.lookup("carried")!!.headword); assertEquals("city", core.lookup("cities")!!.headword); assertEquals("quick", core.lookup("quickly")!!.headword); assertEquals("abide", core.lookup("abides")!!.headword)
        assertEquals("abide", core.lookup("abided")!!.headword); assertEquals("abide", core.lookup("abiding")!!.headword)
        assertEquals("succinct", core.lookup("succinctly")!!.headword)
        assertEquals("stop", core.lookup("stopped")!!.headword)
        assertEquals("box", core.lookup("boxes")!!.headword)
    }
    @Test fun crossReferenceAndApostrophes() {
        assertEquals("run", core.lookup("ran")!!.headword)
        assertEquals("book", core.lookup("book’s")!!.headword)
    }
    @Test fun phrasesAndShort() {
        assertNotNull(m("a la carte"))
        val two = core.lookup("abide abort")!!
        assertTrue(two.meaning.lines().size == 2 && two.short.contains(" · "))
        assertNull(m("abide abort abound abrupt absent"))
        assertTrue(core.lookup("run")!!.short.startsWith("koşmak")) // the leading grammar note in parentheses is left out
        assertTrue(core.lookup("succinct")!!.short.length < 60)
    }
}
