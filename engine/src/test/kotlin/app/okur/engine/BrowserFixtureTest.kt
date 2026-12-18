package app.okur.engine

import kotlinx.serialization.json.*
import org.junit.Test
import java.io.File

/** Writes pages and style sheets that tools/reader_browser_test.py opens in Chromium. */
class BrowserFixtureTest {
    @Test fun export() {
        val out = File("build/web").apply { mkdirs() }
        EpubBook.open(File(System.getProperty("samples"), "test-epub3.epub")).use { b ->
            val index = TextIndex.build(b)
            val fonts = listOf("Literata", "Lora").map { n ->
                FontFamilyDef(n, mapOf((false to false) to "/_fonts/$n-r.ttf", (true to false) to "/_fonts/$n-b.ttf", (false to true) to "/_fonts/$n-i.ttf", (true to true) to "/_fonts/$n-bi.ttf"))
            }
            val s = ReaderSettings()
            val opts = HtmlProcessor.Options(userCss = Css.user(s, TextStyles()), fontCss = Css.fontFaces(fonts), hyphenate = true, language = "tr")
            b.chapters.forEachIndexed { i, c -> File(out, "c$i.html").writeText(HtmlProcessor.process(b.read(c)!!, true, c, opts)) }
            val sample = TextStyle(fontFamily = "monospace", size = 170, italic = true, bold = true, color = "#ff00ff", background = "#00ff00",
                align = Align.RIGHT, margin = 2f, padding = 1f, lineSpacing = 2.5f)
            val json = buildJsonObject {
                putJsonObject("types") { StyleType.entries.forEach { put(it.token, Css.user(s, TextStyles().with(it, sample))) } }
                put("base", Css.user(s, TextStyles()))
                putJsonObject("variants") {
                    put("margins", Css.user(s.copy(marginLeft = 50, marginRight = 10, marginTop = 70, marginBottom = 40), TextStyles()))
                    put("typo", Css.user(s.copy(fontFamily = "Lora", fontSize = 26, lineSpacing = 2f, paragraphSpacing = 1.5f, firstLineIndent = 3f,
                        align = Align.RIGHT, fontVariant = FontVariant.BOLD_ITALIC, hyphenation = false), TextStyles()))
                    put("center", Css.user(s.copy(align = Align.CENTER), TextStyles()))
                    put("left", Css.user(s.copy(align = Align.LEFT), TextStyles()))
                    put("sepia", Css.user(s.copy(theme = Theme.SEPIA), TextStyles()))
                    put("night", Css.user(s.copy(theme = Theme.NIGHT), TextStyles()))
                    put("colors", Css.user(s.copy(theme = Theme.SOLID, palettes = mapOf(Theme.SOLID to Palette("#102030", "#eeeeee", "#ff8800", "#00aaff", "#112233", "#445566"))), TextStyles()))
                    put("bookfirst", Css.user(s.copy(userOverridesBook = false), TextStyles()))
                }
                putJsonArray("texts") { index.texts.forEach { add(it) } }
            }
            File(out, "fixture.json").writeText(json.toString())
        }
    }
}
