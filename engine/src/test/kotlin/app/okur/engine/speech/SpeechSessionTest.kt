package app.okur.engine.speech

import org.junit.Assert.*
import org.junit.Test

private class FakeTimers : Timers {
    var t = 0L
    private val due = ArrayList<Pair<Long, () -> Unit>>()
    override fun now() = t
    override fun after(ms: Long, block: () -> Unit): () -> Unit { val e = (t + ms) to block; due += e; return { due.remove(e) } }
    fun advance(ms: Long) { t += ms; due.filter { it.first <= t }.forEach { due.remove(it); it.second() } }
}

/** A book of sections; each section is a list of sentences. [at] is the reader position (section index). */
private class FakeBook(val sections: List<List<String>>, var at: Int = 0, val failLoad: Boolean = false) : SpeechSource {
    val shown = ArrayList<Segment?>(); var restored: String? = null; var moves = 0
    override fun load(result: (Batch) -> Unit) = result(if (failLoad) Batch.Failed("js hatası") else Batch.Ok(sections[at].mapIndexed { i, s -> Segment("$at:$i", s) }))
    override fun advance(result: (Boolean) -> Unit) { if (at >= sections.size - 1) result(false) else { at++; moves++; result(true) } }
    override fun show(segment: Segment?) { shown += segment }
    override fun here() = "$at"
    override fun restore(location: String) { at = location.toInt(); restored = location }
}

private class FakeVoice(override val maxLength: Int = 4000, val accept: Boolean = true) : VoiceOutput {
    override var rate = 1f
    val spoken = ArrayList<Pair<String, String>>(); var stops = 0
    override fun speak(text: String, id: String): Boolean { if (accept) spoken += id to text; return accept }
    override fun stop() { stops++ }
}

class SpeechSessionTest {
    private val sentence = "Bu yeterince uzun bir cümle olsun."
    private fun make(book: FakeBook, voice: FakeVoice = FakeVoice(), timers: FakeTimers = FakeTimers()) = Triple(SpeechSession(book, voice, timers), voice, timers)
    /** The engine speaks every request for [ms] milliseconds. */
    private fun SpeechSession.finishCurrent(voice: FakeVoice, timers: FakeTimers, ms: Long = 0) {
        val (id, text) = voice.spoken.last(); onStart(id); timers.advance(if (ms > 0) ms else maxOf(500L, text.length * 10L)); onDone(id)
    }

    @Test fun `starts at the current location and does not move the reader`() {
        val book = FakeBook(List(10) { s -> listOf("$s a $sentence", "$s b $sentence") }, at = 3)
        val (s, v, _) = make(book)
        s.start(); s.engineReady()
        assertEquals(SpeechState.Speaking, s.state)
        assertEquals("3 a $sentence", v.spoken.single().second)
        assertEquals(3, book.at); assertEquals(0, book.moves)
    }

    @Test fun `the reported bug - sections without text do not carry the reader to the end`() {
        // 40 sections, all empty (a scanned PDF); the reader is at 12 (about 30%)
        val book = FakeBook(List(40) { emptyList<String>() }, at = 12)
        val (s, v, _) = make(book)
        s.start(); s.engineReady()
        assertEquals(SpeechState.Error, s.state)
        assertEquals(Problem.Scanned, s.problem)
        assertTrue(v.spoken.isEmpty())
        assertEquals("the reader is put back", 12, book.at)
        assertEquals("only a few sections were looked at", SpeechSession.MAX_EMPTY, book.moves)
        assertNotEquals(SpeechState.Completed, s.state)
    }

    @Test fun `a few empty sections in front are skipped and speech starts after them`() {
        val book = FakeBook(listOf(emptyList(), emptyList(), listOf(sentence), listOf(sentence)), at = 0)
        val (s, v, _) = make(book)
        s.start(); s.engineReady()
        assertEquals(SpeechState.Speaking, s.state)
        assertEquals(2, book.at)
        assertEquals(1, v.spoken.size)
    }

    @Test fun `a failing source is an error and the position is kept`() {
        val book = FakeBook(List(5) { listOf(sentence) }, at = 2, failLoad = true)
        val (s, _, _) = make(book)
        s.start(); s.engineReady()
        assertEquals(Problem.Source, s.problem); assertEquals(2, book.at); assertEquals(0, book.moves)
    }

    @Test fun `engine failure keeps the position and never completes`() {
        val book = FakeBook(List(5) { listOf(sentence) }, at = 2)
        val (s, _, _) = make(book)
        s.start(); s.engineFailed("motor yok")
        assertEquals(SpeechState.Error, s.state); assertEquals(2, book.at)
    }

    @Test fun `a refused speak request is an error and not completion`() {
        val book = FakeBook(List(5) { listOf(sentence) }, at = 2)
        val (s, _, _) = make(book, FakeVoice(accept = false))
        s.start(); s.engineReady()
        assertEquals(SpeechState.Error, s.state); assertEquals(Problem.Engine, s.problem); assertEquals(2, book.at)
    }

    @Test fun `engine that says done without sound is caught after three sentences`() {
        val book = FakeBook(listOf(List(30) { sentence }), at = 0)
        val (s, v, t) = make(book)
        s.start(); s.engineReady()
        repeat(10) { if (s.state == SpeechState.Speaking) { val id = v.spoken.last().first; s.onStart(id); t.advance(5); s.onDone(id) } }
        assertEquals(Problem.Voice, s.problem)
        assertTrue(v.spoken.size <= 4)
    }

    @Test fun `engine that never answers times out with a clear error`() {
        val book = FakeBook(listOf(listOf(sentence)), at = 0)
        val (s, _, t) = make(book)
        s.start(); s.engineReady(); t.advance(SpeechSession.WATCHDOG_MS + 1)
        assertEquals(Problem.Voice, s.problem)
    }

    @Test fun `stale callbacks are ignored`() {
        val book = FakeBook(listOf(listOf(sentence + "1", sentence + "2", sentence + "3")), at = 0)
        val (s, v, t) = make(book)
        s.start(); s.engineReady()
        val first = v.spoken.last().first
        s.skip(1)                       // utterance 1 is replaced
        val second = v.spoken.last().first
        s.onStart(first); s.onDone(first); s.onError(first, 3)   // late callbacks of the first one
        assertEquals(SpeechState.Speaking, s.state); assertEquals(1, s.index)
        s.onStart(second); t.advance(800); s.onDone(second)
        assertEquals(2, s.index)
    }

    @Test fun `pressing start repeatedly keeps one session`() {
        val book = FakeBook(listOf(listOf(sentence, sentence)), at = 0)
        val (s, v, _) = make(book)
        s.start(); s.start(); s.engineReady(); s.start(); s.start()
        assertEquals(1, v.spoken.size)
    }

    @Test fun `stop keeps the reading position`() {
        val book = FakeBook(List(10) { listOf(sentence, sentence) }, at = 4)
        val (s, v, t) = make(book)
        s.start(); s.engineReady(); s.finishCurrent(v, t)
        s.stop()
        assertEquals(SpeechState.Stopped, s.state); assertEquals(4, book.at); assertNull(book.restored)
    }

    @Test fun `pause and resume speak the same sentence again`() {
        val book = FakeBook(listOf(listOf(sentence + "A", sentence + "B")), at = 0)
        val (s, v, t) = make(book)
        s.start(); s.engineReady(); s.finishCurrent(v, t)    // B is now being spoken
        s.pause(); assertEquals(SpeechState.Paused, s.state)
        s.resume()
        assertEquals(sentence + "B", v.spoken.last().second); assertEquals(SpeechState.Speaking, s.state)
    }

    @Test fun `previous at the first sentence restarts it and rapid skips stay in range`() {
        val book = FakeBook(listOf(List(3) { sentence + it }), at = 0)
        val (s, v, _) = make(book)
        s.start(); s.engineReady()
        repeat(5) { s.skip(-1) }
        assertEquals(0, s.index)
        repeat(2) { s.skip(1) }
        assertEquals(2, s.index)
        assertEquals(SpeechState.Speaking, s.state)
    }

    @Test fun `reading through all sections ends in Completed only at the real end`() {
        val book = FakeBook(List(3) { listOf(sentence + it) }, at = 0)
        val (s, v, t) = make(book)
        s.start(); s.engineReady()
        repeat(3) { assertEquals(SpeechState.Speaking, s.state); s.finishCurrent(v, t) }
        assertEquals(SpeechState.Completed, s.state); assertEquals(3, v.spoken.size)
    }

    @Test fun `the reader moves with speech that started, not before`() {
        val book = FakeBook(listOf(listOf(sentence)), at = 0)
        val (s, v, _) = make(book)
        s.start(); s.engineReady()
        assertTrue(book.shown.isEmpty())
        s.onStart(v.spoken.last().first)
        assertEquals(1, book.shown.size)
    }

    @Test fun `long sentences are split without losing text`() {
        val long = (1..400).joinToString(" ") { "kelime$it" }
        val book = FakeBook(listOf(listOf(long)), at = 0)
        val voice = FakeVoice(maxLength = 500)
        val (s, v, t) = make(book, voice)
        s.start(); s.engineReady()
        val parts = ArrayList<String>()
        while (s.state == SpeechState.Speaking) { parts += v.spoken.last().second; s.finishCurrent(v, t) }
        assertTrue(parts.size > 3); assertTrue(parts.all { it.length < 500 })
        assertEquals(long, parts.joinToString(" "))
    }
}
