package app.okur.engine

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class LangTest {
    private val before = Locale.getDefault()
    @After fun back() = Locale.setDefault(before)

    @Test fun turkishOnATurkishPhoneEnglishElsewhere() {
        for ((phone, expected) in listOf("tr-TR" to "Kitap", "en-GB" to "Book", "es-ES" to "Libro", "es-MX" to "Libro", "de-DE" to "Book", "ja-JP" to "Book")) {
            Locale.setDefault(Locale.forLanguageTag(phone)); assertEquals(phone, expected, tr("Kitap", "Book", "Libro"))
        }
        assertEquals(Locale.ENGLISH, uiLocale)
        assertEquals("1 book", plural(1, "book")); assertEquals("0 books", plural(0, "book"))
    }

    @Test fun engineMessages() {
        Locale.setDefault(Locale.ENGLISH); assertTrue(DrmException().message!!.contains("DRM-protected"))
        Locale.setDefault(Locale.forLanguageTag("tr")); assertTrue(DrmException().message!!.contains("DRM korumalı"))
    }
}
