package app.okur.engine.weave
import app.okur.engine.*
import org.junit.Test
/** Prints woven samples when WEAVE_DUMP names text files; for reading them over by eye. */
class DumpWeave {
    @Test fun dump() {
        val list = System.getenv("WEAVE_DUMP") ?: return
        for (spec in list.split(',')) {
            val (file, src, dst, pace) = spec.split(':')
            val pages = java.io.File(file).readText().trim().split("\n\n\n").map { c -> c.trim().split("\n\n").joinToString("") { "<p>${Synth.esc(it)}</p>" } }
            val book = object : ReflowBook { override val meta = BookMeta("t"); override val toc = emptyList<TocEntry>(); override val coverPath = null; override val xhtml = true
                override val chapters = pages.indices.map { "$it" }; override fun read(path: String) = Synth.page("t", pages[path.toInt()], src).toByteArray(); override fun close() {} }
            val known = if (pace == "ALL") Lexicon.entries.map { it.id } else emptyList()
            val b = WovenBook(book, WeavePlan(src, dst, listOf(Step(0, if (pace == "ALL") Pace.FAST else Pace.valueOf(pace))), known))
            println("=== $spec words=${b.result.words} share=${b.result.share} new=${b.result.introduced}")
            for (c in b.chapters) println(Regex("<span data-pd[^>]*>(.*?)</span>").replace(String(b.read(c)!!).substringAfter("<body>").substringBefore("</body>"), "[$1]").replace("</p>", "\n").replace("<p>", ""))
        }
    }
}
