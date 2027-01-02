package app.okur.engine.weave
import app.okur.engine.*
import org.junit.Assert.*
import org.junit.Test
/** A novel-sized book: gentle from start to end, and quick to prepare. */
class BigBook {
    private val s = listOf("Yağmur başladı ve adam kapıyı açtı.", "Mutfakta yaşlı bir kadın çay içiyordu.", "Kedi pencereden dışarı baktı.", "Sonra çocuk bahçeye koştu ama köpek gelmedi.", "Masanın üstünde eski bir kitap duruyordu.", "Kimse bir şey söylemedi, herkes sessizce bekledi.", "Dağın ardında küçük bir köy vardı.", "O gece deniz çok sakindi.", "Gemi limana yaklaşırken kaptan gülümsedi.", "Bugün hiçbir şey eskisi gibi değildi.", "Merdivenleri ağır ağır çıktı, durdu, dinledi.", "Uzaktan gelen ses giderek yaklaşıyordu.", "Mektubu cebine koydu ve yürüdü.", "Ağaç rüzgârda sallanıyordu.", "Belki yarın geri dönerdi, belki dönmezdi.", "Anlattıklarına inanmak istiyor, yine de şüphe ediyordu.")
    @Test fun novel() {
        val rnd = java.util.Random(7)
        val pages = (1..40).map { (1..75).joinToString("") { "<p>" + (1..6).joinToString(" ") { s[rnd.nextInt(s.size)] } + "</p>" } }
        val book = object : ReflowBook { override val meta = BookMeta("t"); override val toc = emptyList<TocEntry>(); override val coverPath = null; override val xhtml = true
            override val chapters = pages.indices.map { "$it" }; override fun read(path: String) = Synth.page("t", pages[path.toInt()], "tr").toByteArray(); override fun close() {} }
        for (p in Pace.entries) {
            val t = System.nanoTime()
            val r = Weaver(WeavePlan("tr", "es", listOf(Step(0, p)))).weave(book)
            val shares = r.chapters.mapIndexed { i, c -> c.spots.size * 1000 / (r.words / 40) / 10f }
            println("$p words=${r.words} share=${r.share} new=${r.introduced.size} ms=${(System.nanoTime() - t) / 1000000} by tenths=${shares.chunked(4).map { it.average().toInt() }}")
            assertTrue(shares[0] < shares[39])
        }
    }
}
