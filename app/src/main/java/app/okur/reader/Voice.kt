package app.okur.reader

import android.content.Context
import android.speech.tts.TextToSpeech
import android.widget.Toast
import app.okur.engine.tr
import java.util.Locale

/** Says a word with the phone's own voice. */
class Voice(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false

    fun say(text: String, language: String) {
        val t = tts
        if (t != null && ready) return speak(t, text, language)
        if (t != null) return
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            val now = tts
            if (ready && now != null) speak(now, text, language) else { tts = null; miss() }
        }
    }

    private fun speak(t: TextToSpeech, text: String, language: String) {
        val locale = if (language == "es") Locale("es", "ES") else Locale.UK
        if (t.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) return miss()
        t.setSpeechRate(.85f)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "w")
    }

    private fun miss() = Toast.makeText(context, tr("Telefonda bu dil için ses yok. Telefonun metin okuma ayarlarından indirebilirsin.", "The phone has no voice for this language. You can download one in its text-to-speech settings.", "El teléfono no tiene voz para este idioma. Puedes descargarla en los ajustes de texto a voz."), Toast.LENGTH_LONG).show()
}
