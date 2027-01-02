package app.okur.engine.weave

import app.okur.engine.*
import org.junit.Assert.*
import org.junit.Test

private class Mem(val pages: List<String>) : ReflowBook {
    override val meta = BookMeta("t"); override val toc = emptyList<TocEntry>(); override val coverPath = null; override val xhtml = true
    override val chapters = pages.indices.map { "$it.xhtml" }
    override fun read(path: String) = Synth.page("t", pages[path.substringBefore('.').toInt()], "tr").toByteArray()
    override fun close() {}
}

class WeaverTest {
    private fun all(source: String) = Lexicon.entries.filter { source == "tr" || "-e" !in it.flags }.map { it.id }
    private fun full(text: String, source: String = "tr", target: String = "es", known: List<String> = all(source)): String {
        val b = WovenBook(Mem(listOf("<p>$text</p>")), WeavePlan(source, target, listOf(Step(0, Pace.SLOW)), known))
        return TextIndex.build(b).texts[0]
    }

    @Test fun nounsAndCases() {
        assertEquals("La puerta açıldı.", full("Kapı açıldı."))
        assertEquals("Defne la carta açtı. Defne güldü.", full("Defne mektubu açtı. Defne güldü.", known = listOf("N:mektup")))
        assertEquals("En la casa kimse yoktu.", full("Evde kimse yoktu."))
        assertEquals("Del jardín döndüler.", full("Bahçeden döndüler."))
        assertEquals("Al jardín çıktı.", full("Bahçeye çıktı."))
        assertEquals("Las puertas kapandı.", full("Kapılar kapandı."))
    }
    @Test fun adjectivesAgree() {
        assertEquals("Una puerta verde vardı.", full("Yeşil bir kapı vardı."))
        assertEquals("Esta casa vieja bizimdi.", full("Bu eski ev bizimdi."))
        assertEquals("Dos gatos geldi.", full("İki kedi geldi."))
        assertEquals("Roja kapı açıldı.", full("Kırmızı kapı açıldı.", known = listOf("A:kırmızı")))
    }
    @Test fun doubtfulWordsStay() {
        // his book, his door, a name, a compound
        assertEquals("Ali'nin kitabı kayıptı.", full("Ali'nin kitabı kayıptı."))
        assertEquals("Adamın evi uzaktaydı.", full("Adamın evi uzaktaydı."))
        assertEquals("Sonunda Deniz geldi ve Deniz güldü.", full("Sonunda Deniz geldi ve Deniz güldü.", known = listOf("N:deniz")))
        assertEquals("Çok büyük evde oturuyordu.", full("Çok büyük evde oturuyordu.", known = listOf("N:ev")))
    }
    @Test fun englishTarget() {
        assertEquals("An old man geldi.", full("Yaşlı bir adam geldi.", target = "en"))
        assertEquals("She was twenty-six.", full("She was twenty-six.", "en"))
        assertEquals("In the kitchen bekledi.", full("Mutfakta bekledi.", target = "en"))
    }
    @Test fun englishSource() {
        assertEquals("El perro was asleep y la puerta azul was open.", full("The dog was asleep and the blue door was open.", "en"))
        assertEquals("He held the door handle.", full("He held the door handle.", "en"))
        assertEquals("Teşekkür et, yirmi altı yaşında.", full("Teşekkür et, yirmi altı yaşında."))
    }
    @Test fun inflection() {
        fun f(t: String) = Lexicon.trForms(Lexicon.byId["N:$t"]!!).filter { !it.value.plural }.keys.toList()
        assertEquals(listOf("kitap", "kitabı", "kitaba", "kitapta", "kitaptan"), f("kitap"))
        assertEquals(listOf("şehir", "şehri", "şehre", "şehirde", "şehirden"), f("şehir"))
        assertEquals(listOf("kalp", "kalbi", "kalbe", "kalpte", "kalpten"), f("kalp"))
        assertEquals(listOf("renk", "rengi", "renge", "renkte", "renkten"), f("renk"))
        assertEquals("jardines", Lexicon.esPlural("jardín")); assertEquals("voces", Lexicon.esPlural("voz"))
    }

    private val story = (1..60).joinToString("") { "<p>Yağmur başladı. Adam kapıyı açtı ve eve girdi. Mutfakta bir kedi vardı. Masanın üstünde mektup duruyordu, pencere açıktı. Sonra <i>köpek</i> havladı ama kimse duymadı. Bugün hava çok güzeldi, çocuk bahçeye koştu. Bölüm $it bitti.</p>" }

    @Test fun offsetsMapBothWays() {
        val plain = TextIndex.build(Mem(listOf(story, story)))
        val b = WovenBook(Mem(listOf(story, story)), WeavePlan("tr", "es", listOf(Step(0, Pace.MEDIUM))))
        val woven = TextIndex.build(b)
        for (c in 0..1) {
            val ch = b.result.chapters[c]
            val at = plain.texts[c].indexOf("Bölüm 40 bitti")
            assertEquals(woven.texts[c].indexOf("Bölüm 40 bitti"), ch.toWoven(at)); assertEquals(at, ch.toOriginal(ch.toWoven(at)))
            for (s in ch.spots) assertTrue(ch.toOriginal(s.offset) in plain.texts[c].indices)
        }
        assertTrue(b.result.introduced.isNotEmpty())
    }
    @Test fun paceGrowsGentlyAndEases() {
        fun run(vararg s: Step) = WovenBook(Mem(listOf(story)), WeavePlan("tr", "es", s.toList())).result
        val slow = run(Step(0, Pace.SLOW)); val fast = run(Step(0, Pace.FAST))
        assertTrue("${slow.share} ${fast.share}", slow.share < fast.share)
        val eased = run(Step(0, Pace.FAST), Step(900, Pace.SLOW, true))
        assertTrue(eased.share < fast.share)
        val f = fast.chapters[0].spots.filter { fast.chapters[0].wordAt(it.offset) < 890 }.map { it.ids }; val e = eased.chapters[0].spots.filter { eased.chapters[0].wordAt(it.offset) < 890 }.map { it.ids }
        assertEquals(f, e)
        assertEquals(slow.chapters[0].html!!.size, run(Step(0, Pace.SLOW)).chapters[0].html!!.size)
    }
    @Test fun languageIsRead() {
        assertEquals("tr", Weaver.language(story, "en")); assertEquals("en", Weaver.language("The man and the dog went to the sea and it was cold", ""))
    }
    @Test fun lexiconIsSound() {
        assertEquals(Lexicon.entries.size, Lexicon.byId.size)
        for (e in Lexicon.entries) { assertTrue(e.id, e.en.isNotBlank() && e.es.isNotBlank()); if (e.kind == 'N') assertTrue(e.id, e.gender in "mfF") }
    }
}
