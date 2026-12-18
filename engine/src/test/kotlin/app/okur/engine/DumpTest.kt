package app.okur.engine

import kotlinx.serialization.json.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Reference output for the JavaScript port in desktop/: tools compare it with the Mac engine. */
class DumpTest {
    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun dump() {
        val out = File("build/ref").apply { mkdirs() }
        val dir = File(System.getProperty("samples"))
        for (name in listOf("test-epub3.epub", "test-epub2.epub", "test-mobi6.mobi", "test-kf8.mobi", "test-both.mobi", "test-nocompress.mobi")) {
            val f = File(dir, name)
            val b: ReflowBook = if (name.endsWith(".epub")) EpubBook.open(f) else MobiBook.open(f)
            b.use {
                val index = TextIndex.build(it)
                val m = it.meta
                val json = buildJsonObject {
                    putJsonObject("meta") { put("title", m.title); put("author", m.author); put("language", m.language); put("format", m.format); put("publisher", m.publisher); put("identifier", m.identifier) }
                    put("chapters", JsonArray(it.chapters.map(::JsonPrimitive)))
                    put("cover", it.coverPath ?: "")
                    put("xhtml", it.xhtml)
                    putJsonArray("toc") { it.toc.forEach { e -> add(buildJsonObject { put("t", e.title); put("h", e.href); put("d", e.depth) }) } }
                    putJsonArray("lengths") { index.texts.forEach { t -> add(t.length) } }
                    putJsonArray("hashes") { index.texts.forEach { t -> add(sha(t)) } }
                    put("total", index.total)
                    putJsonArray("resolved") { it.toc.forEach { e -> val r = index.resolve(e.href); add(if (r == null) "" else "${r.first}:${r.second}") } }
                    putJsonArray("search") { index.search("istanbul", 20).forEach { h -> add("${h.chapter}:${h.start}:${h.end}") } }
                }
                File(out, "$name.json").writeText(json.toString())
            }
        }
        val s = ReaderSettings()
        File(out, "css.json").writeText(buildJsonObject {
            put("base", Css.user(s, TextStyles()))
            put("config", ReadingConfig().toJson())
        }.toString())
    }
}
