package app.okur.engine.speech

import app.okur.engine.tr

/** One piece of text to speak and where it sits in the book. */
data class Segment(val location: String, val text: String)

/** What the book could give for the current section: segments, or the reason it could not. */
sealed class Batch {
    data class Ok(val items: List<Segment>) : Batch()
    data class Failed(val reason: String) : Batch()
}

/** The reader the speech follows. Implemented by the reading engines; everything may answer asynchronously. */
interface SpeechSource {
    /** Segments from the current position to the end of the current chapter or page. */
    fun load(result: (Batch) -> Unit)
    /** Moves past the current section; false at the end of the book. */
    fun advance(result: (Boolean) -> Unit)
    /** Marks the segment being spoken (null: nothing). May scroll the reader to it. */
    fun show(segment: Segment?)
    /** The current reading location, so that a failed start can put the reader back. */
    fun here(): String?
    fun restore(location: String)
}

/** The text-to-speech engine. The callbacks come back through [SpeechSession.onStart], [SpeechSession.onDone] and [SpeechSession.onError]. */
interface VoiceOutput {
    /** Longest text the engine accepts in one request. */
    val maxLength: Int
    var rate: Float
    /** False when the engine refused the request. */
    fun speak(text: String, id: String): Boolean
    fun stop()
}

interface Timers { fun after(ms: Long, block: () -> Unit): () -> Unit; fun now(): Long }

enum class SpeechState { Idle, Initializing, Ready, Speaking, Paused, Stopped, Completed, Error }

/** Why a session ended badly; the reader's position is left (or put back) where the user started. */
enum class Problem { None, NoText, Scanned, Engine, Voice, Source }

/**
 * The speaking session: a queue of sentences with explicit states. Rules it keeps:
 *  - callbacks of an earlier utterance or session are ignored (ids carry the session and the queue index);
 *  - an empty section is never "the end": a few may be skipped, then the session ends with an error and the reader is put back;
 *  - the reader only moves along with speech that really started; stopping never changes the position;
 *  - "completed" means the last section of the book was spoken, nothing else.
 */
class SpeechSession(
    private val source: SpeechSource,
    private val voice: VoiceOutput,
    private val timers: Timers,
    private val log: (String) -> Unit = {},
    private val onChange: () -> Unit = {},
) {
    var state = SpeechState.Idle
        private set
    var message: String? = null
        private set
    var problem = Problem.None
        private set
    /** Index of the sentence being spoken (or waited for) in the current section. */
    val index: Int get() = at
    val sentencesInSection: Int get() = queue.size

    private var queue: List<Segment> = emptyList()
    private var at = 0
    private var session = 0
    private var origin: String? = null
    private var spokeSomething = false
    private var emptyRun = 0
    private var heard = false
    private var startedAt = 0L
    private var tooFast = 0
    private var cancelWatch: (() -> Unit)? = null

    val active: Boolean get() = state == SpeechState.Initializing || state == SpeechState.Ready || state == SpeechState.Speaking || state == SpeechState.Paused
    val paused: Boolean get() = state == SpeechState.Paused

    private fun set(s: SpeechState, text: String? = message, p: Problem = problem) { state = s; message = text; problem = p; onChange() }

    /** The button press. A second press while a session is running does nothing: only one session exists. */
    fun start() {
        if (active) { log("start ignored: session already ${state}"); return }
        session++
        origin = source.here()
        spokeSomething = false; emptyRun = 0; tooFast = 0; queue = emptyList(); at = 0
        set(SpeechState.Initializing, null, Problem.None)
    }

    /** The voice engine is ready; speaking begins at the reader's current location. */
    fun engineReady() {
        if (state != SpeechState.Initializing) return
        set(SpeechState.Ready)
        val s = session
        loadSection(s)
    }

    /** The voice engine could not start or the language is missing; the reader stays where it is. */
    fun engineFailed(text: String, p: Problem = Problem.Engine) = fail(text, p)

    private fun loadSection(s: Int) {
        source.load { batch ->
            if (s != session || !active) return@load
            when (batch) {
                is Batch.Failed -> fail(batch.reason, Problem.Source)
                is Batch.Ok -> {
                    val items = batch.items.flatMap { split(it) }
                    if (items.isEmpty()) emptySection(s) else { queue = items; at = 0; emptyRun = 0; speakCurrent() }
                }
            }
        }
    }

    /** A section without text: skip a few (cover pages, blank pages); beyond that the document has no text to read. */
    private fun emptySection(s: Int) {
        emptyRun++
        if (emptyRun > MAX_EMPTY) {
            fail(if (spokeSomething) tr("Devamında okunacak metin yok", "Nothing left to read", "No queda nada que leer") else tr("Bu belgede okunabilir metin bulunamadı (taranmış sayfalar olabilir). Önce metne çevirmek gerekir.", "No readable text in this document (the pages may be scans). It has to be converted to text first.", "Este documento no contiene texto legible (puede que las páginas sean imágenes escaneadas). Primero hay que convertirlo a texto."),
                if (spokeSomething) Problem.NoText else Problem.Scanned)
            return
        }
        source.advance { moved ->
            if (s != session || !active) return@advance
            if (moved) loadSection(s)
            else if (spokeSomething) complete()
            else fail(tr("Bu konumdan sonra okunacak metin yok", "There's no text to read after this point", "No hay texto que leer a partir de este punto"), Problem.NoText)
        }
    }

    /** Long sentences are cut at spaces so that no request exceeds the engine's limit; nothing is dropped. */
    internal fun split(seg: Segment): List<Segment> {
        val max = voice.maxLength.coerceAtLeast(100) - 1
        if (seg.text.length <= max) return listOf(seg)
        val out = ArrayList<Segment>()
        var rest = seg.text
        while (rest.length > max) {
            var cut = rest.lastIndexOf(' ', max)
            if (cut < max / 2) cut = max
            out += Segment(seg.location, rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += Segment(seg.location, rest)
        return out.filter { it.text.isNotEmpty() }
    }

    private fun speakCurrent() {
        if (state == SpeechState.Paused) return
        val seg = queue.getOrNull(at)
        if (seg == null) { sectionDone(); return }
        session++
        heard = false
        startedAt = timers.now()
        val id = "$session:$at"
        if (!voice.speak(seg.text, id)) { fail(tr("Ses motoru isteği kabul etmedi", "The speech engine refused the request", "El motor de voz rechazó la solicitud"), Problem.Engine); return }
        set(SpeechState.Speaking, null)
        cancelWatch?.invoke()
        val s = session
        // no sign of life from the engine: end with a clear message instead of waiting for ever
        cancelWatch = timers.after(WATCHDOG_MS) { if (s == session && state == SpeechState.Speaking && !heard) fail(tr("Ses motoru yanıt vermedi (ses verisi eksik olabilir)", "The speech engine didn't respond (voice data may be missing)", "El motor de voz no respondió (puede que falten los datos de voz)"), Problem.Voice) }
    }

    private fun sectionDone() {
        val s = session
        source.advance { moved ->
            if (s != session || !active) return@advance
            if (moved) loadSection(s) else complete()
        }
    }

    private fun complete() { cancelWatch?.invoke(); source.show(null); set(SpeechState.Completed, tr("Kitabın sonuna gelindi", "End of the book", "Fin del libro")) }

    fun onStart(id: String?) {
        if (id != "$session:$at" || state != SpeechState.Speaking) return
        heard = true
        spokeSomething = true
        queue.getOrNull(at)?.let { source.show(it) }
    }

    fun onDone(id: String?) {
        if (id != "$session:$at" || state != SpeechState.Speaking) { log("stale done ignored: $id"); return }
        cancelWatch?.invoke()
        val text = queue.getOrNull(at)?.text.orEmpty()
        val took = timers.now() - startedAt
        // a real voice needs several milliseconds per character, even at the fastest rate; "done" without sound means missing voice data
        if (text.length >= 12 && took < maxOf(150L, text.length * 6L)) tooFast++ else tooFast = 0
        if (tooFast >= 3) { fail(tr("Ses motoru metni seslendirmedi. Ses verisi yüklü olmayabilir.", "The speech engine didn't speak the text. Voice data may not be installed.", "El motor de voz no leyó el texto. Puede que los datos de voz no estén instalados."), Problem.Voice); return }
        at++
        speakCurrent()
    }

    fun onError(id: String?, code: Int = 0) {
        if (id != "$session:$at" || state != SpeechState.Speaking) return
        log("engine error $code")
        fail(tr("Seslendirme hatası ($code)", "Speech error ($code)", "Error de voz ($code)"), Problem.Engine)
    }

    fun pause() {
        if (state != SpeechState.Speaking && state != SpeechState.Ready) return
        session++; cancelWatch?.invoke(); voice.stop()
        set(SpeechState.Paused)
    }

    /** Continues with the sentence that was interrupted. */
    fun resume() {
        if (state != SpeechState.Paused) return
        set(SpeechState.Ready)
        if (queue.isEmpty()) loadSection(session) else speakCurrent()
    }

    /** Next (+1) or previous (-1) sentence; going before the first one restarts it. */
    fun skip(step: Int) {
        if (!active || queue.isEmpty()) return
        session++; cancelWatch?.invoke(); voice.stop()
        val target = at + step
        if (target >= queue.size) { at = queue.size; if (state == SpeechState.Paused) { set(SpeechState.Ready) }; speakCurrentOrAdvance(); return }
        at = target.coerceAtLeast(0)
        if (state == SpeechState.Paused) { queue.getOrNull(at)?.let { source.show(it) }; return }
        speakCurrent()
    }

    private fun speakCurrentOrAdvance() { if (queue.getOrNull(at) == null) sectionDone() else speakCurrent() }

    /** Stops speaking. The reading position stays exactly where it is. */
    fun stop() {
        if (state == SpeechState.Idle || state == SpeechState.Stopped || state == SpeechState.Completed) return
        session++; cancelWatch?.invoke(); voice.stop(); source.show(null)
        set(SpeechState.Stopped, null, Problem.None)
    }

    private fun fail(text: String, p: Problem) {
        session++; cancelWatch?.invoke(); voice.stop(); source.show(null)
        // nothing was heard in this session: the reader goes back to where the press happened
        if (!spokeSomething) origin?.let { o -> if (source.here() != o) source.restore(o) }
        set(SpeechState.Error, text, p)
    }

    fun changeRate(r: Float) { voice.rate = r }

    companion object {
        const val MAX_EMPTY = 4
        const val WATCHDOG_MS = 6000L
    }
}
