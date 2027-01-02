package app.okur.engine

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

/**
 * Turns a book chapter into the page the reader displays. The original XHTML semantics are kept;
 * every element that belongs to one of the [StyleType]s gets the type's token in `data-mr`.
 */
object HtmlProcessor {
    class Options(
        val useBookCss: Boolean = true,
        val overrideBook: Boolean = true,
        val hyphenate: Boolean = false,
        val language: String = "",
        val userCss: String = "",
        val fontCss: String = "",
        val visited: Set<String> = emptySet(),
        /** Where the reader's own reader.css and reader.js are served from. */
        val assetBase: String = "/_reader/",
    )

    fun parse(bytes: ByteArray, xhtml: Boolean): Document {
        if (xhtml) {
            val doc = Jsoup.parse(bytes.inputStream(), null, "", Parser.xmlParser())
            if (doc.getAllElements().any { it.local() == "body" }) return doc
        }
        return Jsoup.parse(bytes.inputStream(), null, "")
    }

    /** The classified body of a chapter, shared by display, search and position calculations. */
    fun body(bytes: ByteArray, xhtml: Boolean, path: String, visited: Set<String> = emptySet()): Element {
        val doc = parse(bytes, xhtml)
        val body = doc.getAllElements().firstOrNull { it.local() == "body" } ?: doc.body()
        sanitize(body)
        classify(body, path, visited)
        return body
    }

    fun process(bytes: ByteArray, xhtml: Boolean, path: String, o: Options): String {
        val doc = parse(bytes, xhtml)
        val all = doc.getAllElements()
        val head = all.firstOrNull { it.local() == "head" }
        val body = all.firstOrNull { it.local() == "body" } ?: doc.body()
        val htmlEl = all.firstOrNull { it.local() == "html" }
        val lang = htmlEl?.attr("lang")?.ifEmpty { htmlEl.attr("xml:lang") }?.ifEmpty { null } ?: o.language

        val bookCss = StringBuilder()
        if (o.useBookCss) head?.children()?.forEach { el ->
            when {
                el.local() == "link" && el.attr("rel").contains("stylesheet", true) ->
                    bookCss.append("<link rel=\"stylesheet\" href=\"${escape(el.attr("href"))}\">")
                el.local() == "style" -> bookCss.append("<style>").append(el.data().ifEmpty { el.wholeText() }.replace("</", "<\\/")).append("</style>")
            }
        }
        sanitize(body)
        if (!o.useBookCss) body.getAllElements().forEach { it.removeAttr("style"); if (it.local() == "style" || it.local() == "link") it.remove() }
        classify(body, path, o.visited)
        if (o.hyphenate && (lang.startsWith("tr", true) || (lang.isEmpty() && looksTurkish(body)))) hyphenate(body)

        val bodyAttrs = buildString {
            for (a in body.attributes()) if (a.key == "class" || a.key == "dir" || a.key == "data-mr" || (a.key == "style" && o.useBookCss))
                append(" ${a.key}=\"${escape(a.value)}\"")
        }
        val inner = StringBuilder()
        for (n in body.childNodes()) serialize(n, inner)

        val user = "<style id=\"mr-user\">${o.userCss}</style>"
        return buildString {
            append("<!DOCTYPE html><html lang=\"${escape(lang)}\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no\">")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'self'; object-src 'none'; frame-src 'none'\">")
            append("<link rel=\"stylesheet\" href=\"${o.assetBase}reader.css\">")
            append("<style id=\"mr-fonts\">${o.fontCss}</style>")
            if (o.overrideBook) { append(bookCss); append(user) } else { append(user); append(bookCss) }
            append("</head><body$bodyAttrs><div id=\"mr-view\"><div id=\"mr-flow\">")
            append(inner)
            append("</div></div><script src=\"${o.assetBase}reader.js\"></script></body></html>")
        }
    }

    private val VOID = setOf("area", "br", "col", "embed", "hr", "img", "input", "meta", "source", "track", "wbr", "link")

    /** HTML serialisation that is safe for trees built by the XML parser. */
    private fun serialize(n: Node, out: StringBuilder) {
        when (n) {
            is TextNode -> out.append(escapeText(n.wholeText))
            is Element -> {
                val name = n.tagName().let { if (it.startsWith("svg:") || it.startsWith("xhtml:") || it.startsWith("html:")) it.substringAfter(':') else it }
                out.append('<').append(name)
                for (a in n.attributes()) out.append(' ').append(a.key).append("=\"").append(escape(a.value)).append('"')
                out.append('>')
                if (name.lowercase() !in VOID) {
                    n.childNodes().forEach { serialize(it, out) }
                    out.append("</").append(name).append('>')
                }
            }
            else -> {}
        }
    }

    private fun escapeText(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace(" ", "&nbsp;")
    private fun escape(s: String) = escapeText(s).replace("\"", "&quot;")

    /** Book scripts and active content never run inside the reader. */
    private fun sanitize(body: Element) {
        body.getAllElements().toList().forEach { el ->
            val tag = el.local()
            if (el !== body && (tag == "script" || tag == "iframe" || tag == "object" || tag == "embed" || tag == "form" || tag == "base" || tag == "meta")) {
                el.remove()
                return@forEach
            }
            el.attributes().map { it.key }.filter { it.lowercase().startsWith("on") }.forEach { el.removeAttr(it) }
            for (k in listOf("href", "src", "xlink:href")) if (el.attr(k).trim().lowercase().startsWith("javascript:")) el.removeAttr(k)
        }
    }

    private val BLOCK = setOf("p", "div", "ul", "ol", "li", "table", "blockquote", "section", "article", "aside", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "dl", "figure", "header", "footer", "nav", "hr")

    private fun words(el: Element): List<String> =
        (el.attr("class") + " " + el.attr("epub:type") + " " + el.attr("role")).lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun classify(body: Element, path: String, visited: Set<String>) {
        val tokens = HashMap<Element, MutableSet<StyleType>>()
        val elements = body.getAllElements()
        // containers whose paragraphs are not "regular"
        val special = setOf(StyleType.EPIGRAPH, StyleType.STANZA, StyleType.VERSE, StyleType.FOOTNOTE, StyleType.ANNOTATION, StyleType.CITE, StyleType.AUTHOR, StyleType.DATE, StyleType.SUBTITLE, StyleType.TITLE)
        val poems = HashSet<Element>()

        for (el in elements) {
            val t = LinkedHashSet<StyleType>()
            val tag = el.local()
            val w = words(el)
            fun has(vararg names: String) = w.any { word ->
                val bare = word.substringAfter(':').removePrefix("doc-")
                names.any { bare == it || bare.startsWith("$it-") || bare.startsWith("${it}_") || bare.endsWith("-$it") || bare.endsWith("_$it") }
            }
            val isPoem = has("poem", "poetry", "siir")
            if (isPoem) poems.add(el)
            val inPoem = isPoem || el.parents().any { it in poems }
            val heading = tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6'

            if (has("epigraph", "epigraf")) t += StyleType.EPIGRAPH
            if (has("author", "text-author", "byline", "yazar", "attribution", "signature")) t += StyleType.AUTHOR
            if (has("stanza", "z3998:stanza") || (inPoem && !isPoem && tag == "div")) t += StyleType.STANZA
            if (has("verse", "line", "z3998:verse", "v") || (inPoem && !isPoem && tag == "p")) t += StyleType.VERSE
            if (tag == "cite" || tag == "blockquote" || has("cite", "citation", "quote")) t += StyleType.CITE
            if (has("footnote", "footnotes", "endnote", "endnotes", "rearnote", "fn", "note", "dipnot") && tag != "a") t += StyleType.FOOTNOTE
            if (has("annotation", "abstract", "annotationtext")) t += StyleType.ANNOTATION
            if (tag == "time" || has("date", "tarih", "dateline")) t += StyleType.DATE
            if (has("subtitle", "sub-title")) t += StyleType.SUBTITLE
            if (inPoem && !isPoem && (heading || has("title", "poem-title"))) t += StyleType.POEM_TITLE
            else if (has("poem-title", "poemtitle")) t += StyleType.POEM_TITLE
            else if (has("title", "booktitle", "fulltitle") && !has("subtitle", "sub-title") && !has("section-title") &&
                (heading || tag == "p" || tag == "div")) t += StyleType.TITLE
            if (has("section-title", "sectiontitle", "chapter-title", "chaptertitle")) t += StyleType.SECTION_TITLE
            if (heading && StyleType.POEM_TITLE !in t && StyleType.TITLE !in t && StyleType.SUBTITLE !in t && isFirstHeadingOfSection(el, body)) t += StyleType.SECTION_TITLE
            if (heading) t += StyleType.valueOf("H" + tag[1])
            when (tag) {
                "i" -> t += StyleType.ITALIC
                "em" -> t += StyleType.EMPHASIS
                "b" -> t += StyleType.BOLD
                "strong" -> t += StyleType.STRONG
                "dfn", "dt" -> t += StyleType.DEFINITION
                "dd" -> t += StyleType.DEFINITION_DESC
                "pre" -> t += StyleType.PRE
                "code", "kbd", "samp", "tt" -> t += StyleType.CODE
                "s", "strike", "del" -> t += StyleType.STRIKE
                "sup" -> t += StyleType.SUP
                "sub" -> t += StyleType.SUB
                "img", "svg" -> t += StyleType.IMAGE
                "p" -> t += StyleType.XHTML_P
            }
            if (tag == "a") {
                val href = el.attr("href").ifEmpty { el.attr("xlink:href") }
                if (href.isNotEmpty()) {
                    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(href)) {
                        t += StyleType.LINK_EXTERNAL
                        if (href in visited) el.attr("data-mr-visited", "1")
                    } else {
                        t += StyleType.LINK_INTERNAL
                        if (Paths.resolve(path, href) in visited) el.attr("data-mr-visited", "1")
                    }
                }
            }
            if (t.isNotEmpty()) tokens[el] = t
        }

        for (el in elements) {
            val tag = el.local()
            val textual = tag == "p" || (tag == "div" && el.childNodes().any { it is TextNode && !it.isBlank } &&
                el.children().none { it.local() in BLOCK })
            if (!textual) continue
            if (el !== body && tokens[el]?.any { it in special || it == StyleType.POEM_TITLE || it == StyleType.SECTION_TITLE } == true) continue
            if (el.parents().any { p -> tokens[p]?.any { it in special } == true }) continue
            tokens.getOrPut(el) { LinkedHashSet() }.add(StyleType.REGULAR)
        }
        tokens.forEach { (el, t) -> el.attr("data-mr", t.joinToString(" ") { it.token }) }
    }

    /** The heading that names a chapter: the first heading in the body or in its section. */
    private fun isFirstHeadingOfSection(h: Element, body: Element): Boolean {
        val container = h.parents().firstOrNull { it === body || it.local() == "section" || it.local() == "body" } ?: body
        val first = container.getAllElements().firstOrNull { e -> e.local().let { it.length == 2 && it[0] == 'h' && it[1] in '1'..'6' } }
        return first === h
    }

    private fun looksTurkish(body: Element): Boolean {
        val sample = body.text().take(2000)
        return sample.count { it in "ğışİĞŞ" } > sample.length / 100
    }

    private fun hyphenate(body: Element) {
        fun walk(n: Node) {
            if (n is TextNode) {
                val t = n.wholeText
                val h = Hyphenator.text(t)
                if (h !== t) n.text(h)
            } else if (n is Element && n.local() !in setOf("pre", "code", "style", "h1", "h2", "h3", "h4", "h5", "h6", "svg", "a") && !n.hasAttr("data-pd")) {
                n.childNodes().toList().forEach(::walk)
            }
        }
        walk(body)
    }
}
