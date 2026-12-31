package app.okur.reader

import app.okur.engine.uiLocale
import app.okur.engine.tr
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.okur.engine.speech.*
import java.util.Locale

/** Speech settings kept in plain preferences: engine, voice per language, pitch and the language chosen for a book. */
class SpeechPrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("speech", Context.MODE_PRIVATE)
    var engine: String
        get() = p.getString("engine", "") ?: ""
        set(v) { p.edit().putString("engine", v).apply() }
    var pitch: Float
        get() = p.getFloat("pitch", 1f)
        set(v) { p.edit().putFloat("pitch", v).apply() }
    fun voice(lang: String): String = p.getString("voice.$lang", "") ?: ""
    fun setVoice(lang: String, name: String) { p.edit().putString("voice.$lang", name).apply() }
    fun bookLanguage(book: Long): String = p.getString("book.$book", "") ?: ""
    fun setBookLanguage(book: Long, tag: String) { p.edit().putString("book.$book", tag).apply() }
}

/** BCP-47 handling for book metadata: "tr", "tr_TR", "TUR", "en-us" and the like. Returns null when it names no language. */
object Languages {
    private val three: Map<String, String> by lazy { Locale.getISOLanguages().associateBy { Locale(it).isO3Language } }
    fun normalize(raw: String?): String? {
        val s = raw?.trim()?.replace('_', '-').orEmpty()
        if (s.isEmpty()) return null
        val parts = s.split('-')
        val lang = parts[0].lowercase().let { if (it.length == 3) three[it] ?: return null else it }
        if (lang.length != 2 || lang !in Locale.getISOLanguages()) return null
        val region = parts.drop(1).firstOrNull { it.length == 2 && it.all(Char::isLetter) }?.uppercase()
        return if (region != null) "$lang-$region" else lang
    }
}

/** Reads the reading engine (EPUB/MOBI page or PDF page) as sentences for the speech session. */
private class ControllerSource(private val c: ReaderController) : SpeechSource {
    override fun load(result: (Batch) -> Unit) {
        try { c.sentences { list -> result(Batch.Ok(list.map { Segment(it.location, it.text) })) } }
        catch (e: Exception) { result(Batch.Failed(tr("Metin okunamadı: ${e.javaClass.simpleName}", "The text couldn't be read: ${e.javaClass.simpleName}", "No se pudo leer el texto: ${e.javaClass.simpleName}"))) }
    }
    override fun advance(result: (Boolean) -> Unit) { if (!c.nextSection { result(true) }) result(false) }
    override fun show(segment: Segment?) = c.showSpoken(segment?.let { Sentence(it.location, it.text) })
    override fun here(): String? = c.position?.location
    override fun restore(location: String) = c.goTo(location)
}

/**
 * Reads the book aloud with Android's text to speech. The sequencing, state and position rules live in [SpeechSession]
 * (pure Kotlin, unit tested); this class connects it to the voice engine, audio focus and the notification service.
 */
class Speech(
    private val context: Context, private val controller: ReaderController, private val language: String,
    val bookId: Long = 0, val title: String = "",
) : VoiceOutput {
    private val main = Handler(Looper.getMainLooper())
    val prefs = SpeechPrefs(context)
    var state by mutableStateOf(SpeechState.Idle); private set
    var problem by mutableStateOf(Problem.None); private set
    var message by mutableStateOf<String?>(null)
    /** Set when the voice engine needs the user: a language to choose, or missing voice data. */
    var needsSetup by mutableStateOf(false)
    val active: Boolean get() = state == SpeechState.Initializing || state == SpeechState.Ready || state == SpeechState.Speaking || state == SpeechState.Paused
    val paused: Boolean get() = state == SpeechState.Paused
    override var rate = 1f
    var pitch: Float = prefs.pitch

    private var engine: TextToSpeech? = null
    private var enginePackage = ""
    private var engineOk = false
    private var pausedByFocus = false
    private var focus: AudioFocusRequest? = null
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val timers = object : Timers {
        override fun now() = SystemClock.elapsedRealtime()
        override fun after(ms: Long, block: () -> Unit): () -> Unit { val r = Runnable { block() }; main.postDelayed(r, ms); return { main.removeCallbacks(r) } }
    }
    private val session = SpeechSession(ControllerSource(controller), this, timers, { Log.d("OkurSpeech", it) }) { publish() }

    private fun publish() {
        state = session.state; problem = session.problem
        session.message?.let { message = it }
        if (session.state == SpeechState.Error) needsSetup = problem == Problem.Voice || problem == Problem.Engine || problem == Problem.Scanned
        when (session.state) {
            SpeechState.Speaking, SpeechState.Paused, SpeechState.Initializing, SpeechState.Ready -> SpeechService.sync(context, this)
            else -> { abandonFocus(); SpeechService.sync(context, this) }
        }
    }

    /** The language the book should be read in: the user's choice for this book, else its metadata; null when unknown. */
    fun resolvedLanguage(): String? = Languages.normalize(prefs.bookLanguage(bookId)) ?: Languages.normalize(language)

    fun start() {
        if (session.active) return
        message = null; needsSetup = false
        val lang = resolvedLanguage()
        if (lang == null) { message = tr("Kitabın dili bilinmiyor. Okuma dilini seç.", "The book's language is unknown. Choose a reading language.", "No se conoce el idioma del libro. Elige un idioma de lectura."); state = SpeechState.Error; problem = Problem.Voice; needsSetup = true; return }
        if (!requestFocus()) { message = tr("Başka bir uygulama sesi kullanıyor", "Another app is using the audio", "Otra app está usando el audio"); state = SpeechState.Error; problem = Problem.Engine; return }
        session.start()
        val wanted = prefs.engine
        if (engine != null && engineOk && enginePackage == wanted) { prepare(lang); return }
        release()
        enginePackage = wanted
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext, { status ->
            main.post {
                if (engine !== created) return@post
                if (status != TextToSpeech.SUCCESS) { engineOk = false; session.engineFailed(tr("Sesli okuma motoru başlatılamadı. Telefonun metin okuma ayarlarını kontrol et.", "The speech engine couldn't start. Check the phone's text-to-speech settings.", "No se pudo iniciar el motor de voz. Revisa los ajustes de texto a voz del teléfono.")) ; return@post }
                engineOk = true
                created?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                created?.setOnUtteranceProgressListener(listener)
                prepare(lang)
            }
        }, wanted.ifEmpty { null })
        engine = created
    }

    /** Checks that the engine has the language (and the chosen voice) before anything is spoken. */
    private fun prepare(lang: String) {
        val e = engine ?: return session.engineFailed(tr("Ses motoru yok", "No speech engine", "No hay motor de voz"))
        val locale = Locale.forLanguageTag(lang)
        val available = e.isLanguageAvailable(locale)
        if (available < TextToSpeech.LANG_AVAILABLE) {
            session.engineFailed(tr("${locale.getDisplayLanguage(uiLocale)} için ses verisi yüklü değil. Ayarlar > Metin okuma bölümünden bu dilin sesini indir ya da başka bir motor seç.", "Voice data for ${locale.getDisplayLanguage(uiLocale)} isn't installed. Download it under Settings > Text-to-speech or choose another engine.", "Los datos de voz de ${locale.getDisplayLanguage(uiLocale)} no están instalados. Descárgalos en Ajustes > Texto a voz o elige otro motor."), Problem.Voice)
            return
        }
        val saved = prefs.voice(lang)
        val chosen = if (saved.isNotEmpty()) e.voices?.firstOrNull { it.name == saved && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) } else null
        val ok = if (chosen != null) e.setVoice(chosen) == TextToSpeech.SUCCESS else e.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
        if (!ok) { session.engineFailed(tr("Ses seçilemedi (${locale.getDisplayLanguage(uiLocale)}).", "The voice couldn't be selected (${locale.getDisplayLanguage(uiLocale)}).", "No se pudo seleccionar la voz (${locale.getDisplayLanguage(uiLocale)})."), Problem.Voice); return }
        e.setPitch(pitch)
        session.engineReady()
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) { main.post { session.onStart(utteranceId) } }
        override fun onDone(utteranceId: String?) { main.post { session.onDone(utteranceId) } }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { main.post { session.onError(utteranceId) } }
        override fun onError(utteranceId: String?, errorCode: Int) { main.post { session.onError(utteranceId, errorCode) } }
    }

    // --- VoiceOutput ---
    override val maxLength: Int get() = TextToSpeech.getMaxSpeechInputLength()
    override fun speak(text: String, id: String): Boolean {
        val e = engine ?: return false
        e.setSpeechRate(rate)
        return e.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) == TextToSpeech.SUCCESS
    }
    override fun stop() { engine?.stop() }

    // --- controls ---
    fun pause() { pausedByFocus = false; session.pause() }
    fun resume() { if (requestFocus()) session.resume() }
    fun skip(step: Int) = session.skip(step)
    /** Engine, voice, language or pitch changed in the settings: a running reading restarts with them from the sentence being read. */
    fun reconfigure() {
        if (!active) return
        val wasPaused = paused
        session.stop()
        main.post { start(); if (wasPaused) main.postDelayed({ pause() }, 400) }
    }
    fun stopAll() { session.stop(); abandonFocus() }
    /** Compatibility name used by the reader's back handling. */
    fun stop2() = stopAll()
    fun setPitch2(p: Float) { pitch = p; prefs.pitch = p; engine?.setPitch(p) }

    fun shutdown() { session.stop(); abandonFocus(); release(); SpeechService.sync(context, this) }
    private fun release() { engineOk = false; val e = engine; engine = null; runCatching { e?.stop(); e?.shutdown() } }

    // --- audio focus: a call or another player pauses the reading; it resumes by itself only after a short interruption ---
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { if (session.state == SpeechState.Speaking) { pausedByFocus = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT; session.pause() } }
                AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus && session.state == SpeechState.Paused) { pausedByFocus = false; session.resume() }
            }
        }
    }
    private fun requestFocus(): Boolean {
        if (focus != null) return true
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener(focusListener, main).build()
        val ok = audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (ok) focus = req
        return ok
    }
    private fun abandonFocus() { focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null }

    companion object {
        /** The one speech session of the app, so the notification and the media buttons reach it. */
        @Volatile var current: Speech? = null
    }
    init { current = this }
}

/** Engines, voices and the checks the settings screen shows. Needs its own engine instance to ask these questions. */
class VoiceCatalog(private val context: Context, private val enginePackage: String, private val onReady: () -> Unit) {
    private var tts: TextToSpeech? = null
    var ready by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var engines by mutableStateOf<List<TextToSpeech.EngineInfo>>(emptyList()); private set
    var voices by mutableStateOf<List<Voice>>(emptyList()); private set
    var defaultEngine by mutableStateOf(""); private set

    init {
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext, { status ->
            Handler(Looper.getMainLooper()).post {
                val t = created ?: return@post
                if (status != TextToSpeech.SUCCESS) { failed = true; return@post }
                engines = t.engines.orEmpty(); defaultEngine = t.defaultEngine.orEmpty()
                voices = runCatching { t.voices.orEmpty().toList() }.getOrDefault(emptyList()).sortedWith(compareBy({ it.locale.getDisplayLanguage(uiLocale) }, { it.name }))
                ready = true; onReady()
            }
        }, enginePackage.ifEmpty { null })
        tts = created
    }

    fun languageAvailable(tag: String): Boolean = (tts?.isLanguageAvailable(Locale.forLanguageTag(tag)) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
    fun languages(): List<Locale> = voices.map { Locale(it.locale.language, it.locale.country) }.distinct().sortedBy { it.getDisplayName(uiLocale) }
    fun preview(voice: Voice?, locale: Locale, text: String, rate: Float, pitch: Float): Boolean {
        val t = tts ?: return false
        if (voice != null) t.setVoice(voice) else t.setLanguage(locale)
        t.setSpeechRate(rate); t.setPitch(pitch)
        return t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "preview") == TextToSpeech.SUCCESS
    }
    fun stopPreview() { tts?.stop() }
    fun close() { runCatching { tts?.stop(); tts?.shutdown() }; tts = null }
}
