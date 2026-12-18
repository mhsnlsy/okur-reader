package app.okur.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable enum class Theme { DAY, SEPIA, NIGHT, SOLID, IMAGE }
@Serializable enum class Effect { CURL, SLIDE, FADE, NONE }
@Serializable enum class Speed(val millis: Int) { SLOW(600), NORMAL(320), FAST(160) }
@Serializable enum class ScrollType { TAP, SWIPE, BOTH }
@Serializable enum class Orientation { AUTO, PORTRAIT, LANDSCAPE }
@Serializable enum class Align(val css: String) { LEFT("left"), CENTER("center"), RIGHT("right"), JUSTIFY("justify") }
@Serializable enum class FontVariant(val weight: Int, val style: String) {
    REGULAR(400, "normal"), BOLD(700, "normal"), ITALIC(400, "italic"), BOLD_ITALIC(700, "italic")
}
@Serializable enum class Indicator { PAGES, PERCENT, CHAPTERS }

/** Colors are "#RRGGBB". */
@Serializable data class Palette(
    val background: String,
    val text: String,
    val link: String,
    val visited: String,
    val search: String,
    val selection: String,
) {
    companion object {
        val DAY = Palette("#FFFFFF", "#1C1B1F", "#1A5FB4", "#7B3FA0", "#FFE066", "#B3D4FF")
        val SEPIA = Palette("#F5ECD9", "#4A3B2A", "#8A4B12", "#7A4A63", "#F2C94C", "#E3C9A0")
        val NIGHT = Palette("#121316", "#C9C7C2", "#7FB4FF", "#C39BE0", "#7A6200", "#2F4F7A")
        fun default(theme: Theme) = when (theme) { Theme.SEPIA -> SEPIA; Theme.NIGHT -> NIGHT; else -> DAY }
    }
}

@Serializable data class ReaderSettings(
    // PAGE
    val effect: Effect = Effect.SLIDE,
    val speed: Speed = Speed.NORMAL,
    val scrollType: ScrollType = ScrollType.BOTH,
    val keepScreenOn: Boolean = false,
    val volumeKeys: Boolean = false,
    val marginLeft: Int = 24,
    val marginRight: Int = 24,
    val marginTop: Int = 20,
    val marginBottom: Int = 16,
    // FONT
    val fontFamily: String = "Literata",
    val fontVariant: FontVariant = FontVariant.REGULAR,
    val fontSize: Int = 19,
    val lineSpacing: Float = 1.45f,
    val paragraphSpacing: Float = 0.35f,
    val firstLineIndent: Float = 1.4f,
    val align: Align = Align.JUSTIFY,
    val hyphenation: Boolean = true,
    // CSS
    val useBookCss: Boolean = true,
    /** true: the settings above beat the book's own style sheet. */
    val userOverridesBook: Boolean = true,
    // COLORS
    val theme: Theme = Theme.DAY,
    /** Customised palettes by theme; missing entries use the defaults. */
    val palettes: Map<Theme, Palette> = emptyMap(),
    val backgroundImage: String = "",
    // NAVIGATION BAR
    val showNavBar: Boolean = true,
    val navBarHeight: Int = 22,
    val showProgress: Boolean = true,
    val progressHeight: Int = 2,
    val progressColor: String = "#A8905F",
    /** Empty: follow the text color. */
    val navTextColor: String = "",
    val indicator: Indicator = Indicator.PAGES,
    val chapterMarks: Boolean = true,
    val showTime: Boolean = true,
    val showBattery: Boolean = true,
    val showPageNumbers: Boolean = true,
    val orientation: Orientation = Orientation.AUTO,
) {
    val palette: Palette get() = palettes[theme] ?: Palette.default(theme)
    fun withPalette(p: Palette) = copy(palettes = palettes + (theme to p))
}

@Serializable enum class StyleType(val label: String) {
    EPIGRAPH("Epigraph"), AUTHOR("Author"), POEM_TITLE("Poem Title"), STANZA("Stanza"), VERSE("Verse"), CITE("Cite"),
    LINK_INTERNAL("Internal Hyperlink"), LINK_EXTERNAL("External Hyperlink"), FOOTNOTE("Footnote"),
    ITALIC("Italic"), EMPHASIS("Emphasis"), BOLD("Bold"), STRONG("Strong"), DEFINITION("Definition"),
    DEFINITION_DESC("Definition Description"), PRE("Preformatted text"), CODE("Code"), STRIKE("StrikeThrough"),
    SUP("Superscript"), SUB("Subscript"), IMAGE("Image"), DATE("Date"), REGULAR("Regular Paragraph"),
    XHTML_P("xhtml-tag-p"), TITLE("Title"), SECTION_TITLE("Section Title"), SUBTITLE("Subtitle"),
    H1("Header 1"), H2("Header 2"), H3("Header 3"), H4("Header 4"), H5("Header 5"), H6("Header 6"),
    ANNOTATION("Annotation");

    val token: String get() = name.lowercase().replace('_', '-')
}

/** Overrides for one text type. Null means "leave as it is". */
@Serializable data class TextStyle(
    val fontFamily: String? = null,
    /** percent of the surrounding text */
    val size: Int? = null,
    val italic: Boolean? = null,
    val bold: Boolean? = null,
    val color: String? = null,
    val background: String? = null,
    val align: Align? = null,
    /** em */
    val margin: Float? = null,
    val padding: Float? = null,
    val lineSpacing: Float? = null,
) {
    val isEmpty get() = this == TextStyle()
}

@Serializable data class TextStyles(val map: Map<StyleType, TextStyle> = emptyMap()) {
    operator fun get(t: StyleType) = map[t] ?: TextStyle()
    fun with(t: StyleType, s: TextStyle) = TextStyles(if (s.isEmpty) map - t else map + (t to s))
}

/** Everything that decides how a book looks. Stored globally, per book and in theme profiles. */
@Serializable data class ReadingConfig(
    val reader: ReaderSettings = ReaderSettings(),
    val styles: TextStyles = TextStyles(),
)

val EngineJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }

fun ReadingConfig.toJson(): String = EngineJson.encodeToString(this)
fun readingConfig(json: String?): ReadingConfig? =
    json?.takeIf { it.isNotBlank() }?.let { runCatching { EngineJson.decodeFromString<ReadingConfig>(it) }.getOrNull() }?.upgraded()

/** 1.0 stored its defaults verbatim; move untouched ones to the slimmer 1.1 look. */
private fun ReadingConfig.upgraded(): ReadingConfig = copy(reader = reader.copy(
    navBarHeight = if (reader.navBarHeight == 34) 22 else reader.navBarHeight,
    progressHeight = if (reader.progressHeight == 3) 2 else reader.progressHeight,
    progressColor = if (reader.progressColor == "#6750A4") "#A8905F" else reader.progressColor,
))
