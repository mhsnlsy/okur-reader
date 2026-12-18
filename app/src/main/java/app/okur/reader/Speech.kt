package app.okur.reader

import android.content.Context
import android.media.AudioAttributes
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Reads the book aloud with Android's text to speech, sentence by sentence. */
class Speech(private val context: Context, private val controller: ReaderController, private val language: String) {
    var active by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var rate = 1f

    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var queue: List<Sentence> = emptyList()
    private var at = 0
    private var session = 0
    // Guards against an engine that reports "done" without speaking (missing voice data): the book would race to its end.
    private var startedAt = 0L
    private var heard = false
    private var tooFast = 0

    fun start() {
        active = true
        paused = false
        tooFast = 0
        if (engine == null) {
            engine = TextToSpeech(context.applicationContext) { status ->
                main.post {
                    val e = engine
                    if (status != TextToSpeech.SUCCESS || e == null) { fail("Bu cihazda sesli okuma motoru yok"); return@post }
                    val locale = Locale.forLanguageTag(language.ifBlank { "tr-TR" })
                    if (e.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) message = "${locale.displayLanguage} sesi yüklü değil; varsayılan ses kullanılıyor"
                    e.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    e.setOnUtteranceProgressListener(listener)
                    load()
                }
            }
        } else load()
    }

    private fun fail(text: String) { message = text; stop() }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) { main.post { if (utteranceId == "$session:$at") heard = true } }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { main.post { fail("Seslendirme hatası") } }
        override fun onDone(utteranceId: String?) {
            main.post {
                if (utteranceId != "$session:$at" || !active || paused) return@post
                val text = queue.getOrNull(at)?.text.orEmpty()
                val took = SystemClock.elapsedRealtime() - startedAt
                // a real voice needs several milliseconds per character, even at the fastest rate
                if (text.length >= 12 && took < maxOf(150L, text.length * 6L)) tooFast++ else tooFast = 0
                if (tooFast >= 3) { fail("Ses motoru metni seslendirmedi. Telefonun Ayarlar > Metin okuma bölümünden Türkçe ses verisini indir ya da Google Metin Okuma'yı seç."); return@post }
                at++
                speak()
            }
        }
    }

    private fun load() {
        controller.sentences { list -> queue = list; at = 0; speak() }
    }

    private fun speak() {
        if (!active || paused) return
        val sentence = queue.getOrNull(at)
        if (sentence == null) {
            // end of the chapter or page: continue with the next one
            if (!controller.nextSection { if (active) load() }) stop()
            return
        }
        controller.showSpoken(sentence)
        session++
        engine?.setSpeechRate(rate)
        heard = false
        startedAt = SystemClock.elapsedRealtime()
        val id = "$session:$at"
        val code = engine?.speak(sentence.text, TextToSpeech.QUEUE_FLUSH, null, id) ?: TextToSpeech.ERROR
        if (code != TextToSpeech.SUCCESS) { fail("Ses motoru çalışmadı; telefonun metin okuma ayarlarını kontrol et"); return }
        // no sign of life from the engine: stop instead of waiting for ever
        main.postDelayed({ if (active && !paused && !heard && id == "$session:$at") fail("Ses motoru yanıt vermedi. Telefonun Ayarlar > Metin okuma bölümünden Türkçe ses verisini indir ya da Google Metin Okuma'yı seç.") }, 6000)
    }

    fun pause() { paused = true; session++; engine?.stop() }
    fun resume() { paused = false; speak() }
    fun skip(step: Int) { session++; engine?.stop(); at = (at + step).coerceAtLeast(0); if (!paused) speak() }

    fun stop() {
        active = false
        paused = false
        session++
        engine?.stop()
        controller.showSpoken(null)
    }

    fun shutdown() {
        active = false
        engine?.shutdown()
        engine = null
    }
}
