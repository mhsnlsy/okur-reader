package app.okur.engine.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {
    private fun said(t: String) = SpokenText.cuts(t).map { t.substring(it) }

    @Test fun `abbreviations and ordinals do not end a sentence`() {
        assertEquals(listOf("Mektubu yazan Dr. Kâmil Bey'di.", "1923 yılında, II. Abdülhamid devrinden kalma bir konakta yazmıştı."),
            said("Mektubu yazan Dr. Kâmil Bey'di. 1923 yılında, II. Abdülhamid devrinden kalma bir konakta yazmıştı."))
        assertEquals(listOf("Bkz. s. 212.", "Saat 07.45'ti... ve sustu.", "3. Selim öldü!", "M.Ö. 300 yılıydı."), said("Bkz. s. 212. Saat 07.45'ti... ve sustu. 3. Selim öldü! M.Ö. 300 yılıydı."))
        assertEquals(listOf("Yıl 1923.", "Sonra A. Hamdi geldi, no. 5 kapalıydı.", "No.", "I won't.", "Mr. Smith left."), said("Yıl 1923. Sonra A. Hamdi geldi, no. 5 kapalıydı. No. I won't. Mr. Smith left."))
    }
    @Test fun `closing quotes belong to the sentence`() =
        assertEquals(listOf("“Açarsam biter.”", "Adam güldü.", "“Açmayacak mısın?” diye sordu."), said("“Açarsam biter.” Adam güldü. “Açmayacak mısın?” diye sordu."))
    @Test fun `long text is cut at spaces and nothing is lost`() {
        val t = "kelime ".repeat(300).trim(); val l = said(t)
        assertEquals(t, l.joinToString(" ")); assertTrue(l.all { it.length <= 600 }); assertTrue(said("  ").isEmpty())
    }
    @Test fun `a divided word is one word`() = assertEquals("Kenarı kıvrılmış, Türk-İslam", SpokenText.said("Kenarı kıvrıl-\n mış,\nTürk-İslam"))
}
