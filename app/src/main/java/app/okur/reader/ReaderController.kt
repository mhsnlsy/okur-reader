package app.okur.reader

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.okur.data.Highlight
import app.okur.engine.ReadingConfig
import app.okur.engine.ScrollType

data class Position(
    val location: String, val progress: Float, val page: Int, val pages: Int,
    /** true while the total page count is still an estimate */
    val approximate: Boolean, val chapter: String, val chapterIndex: Int, val chapterCount: Int,
    /** Where the visible page ends. */
    val end: String = "",
) {
    /** Is a place in the book on this page? */
    fun shows(l: String): Boolean = l == location || end.isNotEmpty() && order(l) >= order(location) && order(l) < order(end)
    private fun order(l: String) = l.split(':').let { (it[0].toLongOrNull() ?: 0L) * 10_000_000_000L + (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
}
data class TocItem(val title: String, val depth: Int, val location: String)
data class SearchItem(val location: String, val before: String, val match: String, val after: String, val label: String)
data class Selection(val text: String, val location: String, val top: Float, val bottom: Float)
data class Sentence(val location: String, val text: String)

/**
 * What the reader screen needs from a reading engine. EPUB/MOBI ([ReflowController]) and PDF
 * ([PdfController]) each render in their own way behind this.
 */
abstract class ReaderController(context: Context) {
    val turner = PageTurnView(context)
    val root = FrameLayout(context)

    var position by mutableStateOf<Position?>(null)
        protected set
    var selection by mutableStateOf<Selection?>(null)
    var toc by mutableStateOf<List<TocItem>>(emptyList())
        protected set
    var chapterMarks by mutableStateOf<List<Float>>(emptyList())
        protected set
    /** A note shown over the page; [go] leads to its place in the book. */
    class Footnote(val text: String, val go: (() -> Unit)?)
    var footnote by mutableStateOf<Footnote?>(null)
    /** A mixed-in word that was touched: its entries in the word list, as it stands on the page, and what the author wrote. */
    class TappedWord(val ids: List<String>, val text: String, val original: String)
    var tappedWord by mutableStateOf<TappedWord?>(null)
    /** Places on the page and the same places in the book itself; they differ only while another language is mixed in. */
    open fun toBook(location: String) = location
    open fun toPage(location: String) = location
    var externalLink by mutableStateOf<String?>(null)
    var tappedHighlight by mutableStateOf<Long?>(null)
    /** A place the reader jumped away from. */
    data class Origin(val location: String, val page: Int)
    private val history = mutableStateListOf<Origin>()
    /** Pages turned since the last jump. */
    var turnsSinceJump by mutableStateOf(0)
        private set
    /** Where "back" leads, or null when there is nothing to go back to. */
    val returnTo: Origin? get() = history.lastOrNull { it.location != position?.location }
    var error by mutableStateOf<String?>(null)
        protected set

    var onCenterTap: () -> Unit = {}
    var onPosition: (Position) -> Unit = {}

    var config = ReadingConfig()
        protected set

    protected fun attach(content: View) {
        root.addView(content, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(turner, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
    }

    /** x is the horizontal position of the tap as a fraction of the reading area. */
    /** [x] and [y] are fractions of the page. The top fifth never turns the page: it belongs to the menu, over its whole width. */
    open fun tap(x: Float, y: Float) {
        // a touch beside the note only closes it
        if (footnote != null) { footnote = null; return }
        if (tappedWord != null) { tappedWord = null; return }
        if (selection != null) { clearSelection(); return }
        val tapTurns = config.reader.scrollType != ScrollType.SWIPE
        when {
            y < 0.2f -> onCenterTap()
            tapTurns && x < 0.3f -> turn(false)
            tapTurns && x > 0.7f -> turn(true)
            else -> onCenterTap()
        }
    }

    fun swipe(direction: Int) {
        if (config.reader.scrollType != ScrollType.TAP) turn(direction > 0)
    }

    /** Another page was reached by scrolling. */
    protected fun pageScrolled() { footnote = null; turnsSinceJump++ }

    private var turning = false

    /** Turns one page with the configured effect. */
    open fun turn(forward: Boolean) {
        if (turning) return
        turning = true
        footnote = null
        tappedWord = null
        turner.turn(root, forward, config.reader.effect, config.reader.speed.millis, config.reader.palette.background,
            perform = { ready -> move(forward) { moved -> if (moved) turnsSinceJump++; ready(moved) } }, finished = { turning = false })
    }

    /** Moves one page; [done] is called with whether anything changed once the new page is drawn. */
    protected abstract fun move(forward: Boolean, done: (Boolean) -> Unit)

    abstract fun apply(config: ReadingConfig)
    abstract fun goTo(location: String)
    abstract fun seek(fraction: Float)
    // Jumps the reader asks for. Several in a row, without reading in between, share one way back.
    fun jumpTo(location: String) { markOrigin(); goTo(location) }
    fun jumpSeek(fraction: Float) { markOrigin(); seek(fraction) }
    fun jumpToResult(item: SearchItem) { markOrigin(); showSearchResult(item) }

    protected fun markOrigin() {
        val here = position ?: return
        if (history.isEmpty() || turnsSinceJump > 0) history.add(Origin(here.location, here.page))
        turnsSinceJump = 0
    }

    fun goBack() {
        val target = returnTo ?: return
        while (history.isNotEmpty() && history.removeAt(history.lastIndex) != target) Unit
        // the next jump starts a way back of its own
        turnsSinceJump = 1
        goTo(target.location)
    }

    fun forgetOrigin() = history.clear()

    abstract fun setHighlights(list: List<Highlight>)
    abstract fun clearSelection()
    abstract suspend fun search(query: String): List<SearchItem>
    abstract fun showSearchResult(item: SearchItem)
    abstract fun clearSearchResult()
    /** Sentences from the current position to the end of the chapter or page. */
    abstract fun sentences(result: (List<Sentence>) -> Unit)
    abstract fun showSpoken(sentence: Sentence?)
    /** Moves past the current chapter or page for text to speech; false at the end of the book. */
    abstract fun nextSection(done: () -> Unit): Boolean
    /** A short text naming the current place, used for bookmarks. */
    abstract fun excerpt(result: (String) -> Unit)
    open fun close() {}
}
