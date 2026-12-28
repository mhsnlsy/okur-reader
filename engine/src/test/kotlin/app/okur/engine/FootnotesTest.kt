package app.okur.engine

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Every link of notes.epub with what reader.js measured on it (written by ios/core/test/notes_test.py). */
class FootnotesTest {
    @Test fun notesOpenAndLinksAreFollowed() {
        val epub = File("../app/src/androidTest/assets/notes.epub")
        val cases = Json.parseToJsonElement(javaClass.getResource("/notes.json")!!.readText()).jsonArray
        assertTrue(cases.size > 15)
        EpubBook.open(epub).use { book ->
            for (c in cases.map { it.jsonObject }) {
                val h = c["hint"]!!.jsonObject
                fun flag(n: String) = h[n]!!.jsonPrimitive.boolean
                val hint = Footnotes.Hint(flag("ref"), flag("sup"), h["label"]!!.jsonPrimitive.content, flag("leading"), flag("inNote"))
                val note = Footnotes.find(book, c["from"]!!.jsonPrimitive.content, c["href"]!!.jsonPrimitive.content, hint)
                assertEquals(c["id"].toString(), c["note"]!!.jsonPrimitive.contentOrNull, note)
            }
        }
    }
}
