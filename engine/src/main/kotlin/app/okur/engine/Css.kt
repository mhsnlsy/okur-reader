package app.okur.engine

/** A font the reader can use. [files] maps (bold, italic) to a URL; empty for system families. */
data class FontFamilyDef(val name: String, val files: Map<Pair<Boolean, Boolean>, String> = emptyMap())

object Css {
    val systemFamilies = listOf("serif", "sans-serif", "monospace", "sans-serif-condensed", "sans-serif-light", "serif-monospace", "casual", "cursive")

    fun family(name: String): String = if (name in systemFamilies) name else "\"${name.replace("\"", "")}\", serif"

    fun fontFaces(fonts: List<FontFamilyDef>): String = buildString {
        for (f in fonts) for ((k, url) in f.files) {
            append("@font-face{font-family:\"${f.name.replace("\"", "")}\";src:url(\"$url\");")
            append("font-weight:${if (k.first) 700 else 400};font-style:${if (k.second) "italic" else "normal"};}\n")
        }
    }

    private fun safeColor(c: String, fallback: String = "#000000") = if (Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?").matches(c)) c else fallback

    /** Theme, typography and margins. [backgroundUrl] is used with [Theme.IMAGE]. */
    fun user(s: ReaderSettings, styles: TextStyles, backgroundUrl: String? = null): String {
        val p = s.palette
        val bg = safeColor(p.background, "#FFFFFF")
        val fg = safeColor(p.text)
        val force = s.userOverridesBook || !s.useBookCss
        val i = if (force) " !important" else ""
        // Without override the values act as defaults that the book's own rules can beat.
        val root = if (force) "#mr-view #mr-flow" else "html"
        val any = if (force) "#mr-view #mr-flow " else ":where(#mr-flow) "
        // In the untouched Day theme the book keeps its own colors.
        val recolor = s.theme != Theme.DAY || s.palette != Palette.DAY
        return buildString {
            append(":root{--mr-mt:${s.marginTop}px;--mr-mb:${s.marginBottom}px;--mr-ml:${s.marginLeft}px;--mr-mr:${s.marginRight}px;}\n")
            val image = if (s.theme == Theme.IMAGE && !backgroundUrl.isNullOrEmpty()) "background-image:url(\"$backgroundUrl\") !important;background-size:cover !important;background-position:center !important;" else ""
            append("html{background-color:$bg !important;$image}\n")
            // words of the other language: one blue for light paper, one for dark
            val light = bg.drop(1).take(6).chunked(2).map { it.toInt(16) }.let { (r, g, b) -> r * 3 + g * 6 + b > 1275 }
            append("#mr-view #mr-flow [data-pd]{color:${if (light) "#0B57B0" else "#9CCBFF"} !important;}\n")
            append("body{background:transparent !important;color:$fg !important;}\n")

            append("$root{font-family:${family(s.fontFamily)}$i;font-size:${s.fontSize}px$i;line-height:${s.lineSpacing}$i;")
            append("font-weight:${s.fontVariant.weight}$i;font-style:${s.fontVariant.style}$i;text-align:${s.align.css}$i;color:$fg !important;")
            append(if (s.hyphenation) "-webkit-hyphens:auto$i;hyphens:auto$i;" else "-webkit-hyphens:manual !important;hyphens:manual !important;")
            append("}\n")
            if (force) {
                append("$any:where(p,div,span,li,blockquote,dd,dt,td,th,section,article){font-family:inherit !important;line-height:inherit !important;}\n")
                append("$any:where(p,div,li,blockquote,dd,dt,td,th){font-size:1em !important;}\n")
                if (!s.hyphenation) append("$any*{-webkit-hyphens:manual !important;hyphens:manual !important;}\n")
            }
            append("$any:where(p){margin-top:0$i;margin-bottom:${s.paragraphSpacing}em$i;text-indent:0;}\n")
            append("$any[data-mr~=\"regular\"]{text-indent:${s.firstLineIndent}em$i;text-align:${s.align.css}$i;}\n")
            append("$any:where(li,dd){text-align:${s.align.css}$i;}\n")

            if (recolor) {
                append("#mr-view #mr-flow *{color:inherit !important;border-color:currentColor !important;}\n")
                if (s.theme != Theme.DAY) append("#mr-view #mr-flow *{background-color:transparent !important;}\n")
            }
            append("#mr-view #mr-flow a[data-mr~=\"link-internal\"],#mr-view #mr-flow a[data-mr~=\"link-external\"]{color:${safeColor(p.link)} !important;}\n")
            append("#mr-view #mr-flow a[data-mr-visited]{color:${safeColor(p.visited)} !important;}\n")
            append("::selection{background-color:${safeColor(p.selection)};}\n")
            append("#mr-view #mr-flow mr-h.mr-search{background-color:${safeColor(p.search)} !important;}\n")
            append(textStyles(styles))
        }
    }

    /**
     * One rule per configured type. All rules have the same specificity, so the order of
     * [order] decides which wins when an element belongs to more than one type.
     */
    fun textStyles(styles: TextStyles): String = buildString {
        for (t in order) {
            val st = styles[t]
            if (st.isEmpty) continue
            val d = StringBuilder()
            st.fontFamily?.let { d.append("font-family:${family(it)} !important;") }
            st.size?.let { d.append("font-size:${it / 100f}em !important;") }
            st.italic?.let { d.append("font-style:${if (it) "italic" else "normal"} !important;") }
            st.bold?.let { d.append("font-weight:${if (it) "700" else "400"} !important;") }
            st.color?.let { d.append("color:${safeColor(it)} !important;") }
            st.background?.let { d.append("background-color:${safeColor(it, "#00000000")} !important;") }
            st.align?.let {
                d.append("text-align:${it.css} !important;")
                if (it != Align.LEFT && it != Align.JUSTIFY) d.append("text-indent:0 !important;")
            }
            st.margin?.let { d.append("margin:${it}em !important;") }
            st.padding?.let { d.append("padding:${it}em !important;") }
            st.lineSpacing?.let { d.append("line-height:$it !important;") }
            val sel = "html body #mr-view #mr-flow [data-mr~=\"${t.token}\"]"
            append("$sel{$d}\n")
            if (t == StyleType.IMAGE && st.align != null) {
                val (l, r) = when (st.align) { Align.LEFT, Align.JUSTIFY -> "0" to "auto"; Align.CENTER -> "auto" to "auto"; Align.RIGHT -> "auto" to "0" }
                append("$sel{display:block !important;margin-left:$l !important;margin-right:$r !important;}\n")
            }
        }
    }

    /** From generic to specific: later rules win. */
    val order: List<StyleType> = listOf(
            StyleType.XHTML_P, StyleType.REGULAR, StyleType.STANZA, StyleType.VERSE, StyleType.EPIGRAPH, StyleType.CITE,
            StyleType.ANNOTATION, StyleType.FOOTNOTE, StyleType.DEFINITION, StyleType.DEFINITION_DESC, StyleType.AUTHOR, StyleType.DATE,
            StyleType.H1, StyleType.H2, StyleType.H3, StyleType.H4, StyleType.H5, StyleType.H6,
            StyleType.TITLE, StyleType.SECTION_TITLE, StyleType.SUBTITLE, StyleType.POEM_TITLE, StyleType.PRE, StyleType.CODE,
            StyleType.ITALIC, StyleType.EMPHASIS, StyleType.BOLD, StyleType.STRONG, StyleType.STRIKE, StyleType.SUP, StyleType.SUB,
            StyleType.LINK_INTERNAL, StyleType.LINK_EXTERNAL, StyleType.IMAGE,
    )
}
