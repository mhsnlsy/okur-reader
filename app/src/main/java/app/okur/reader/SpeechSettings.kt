package app.okur.reader

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Speech settings: engine, reading language, voice (with a sample), speed and pitch, plus the shortcuts to install missing voice data.
 * Shown from the speech bar, and by itself when speech could not start.
 */
@Composable
fun SpeechSettingsDialog(speech: Speech, rate: Float, onRate: (Float) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = speech.prefs
    var engine by remember { mutableStateOf(prefs.engine) }
    var tick by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<VoiceCatalog?>(null) }
    // rebuilt after the engine is switched, and again after coming back from the data installer
    DisposableEffect(engine, tick) {
        val c = VoiceCatalog(context, engine) {}
        catalog = c
        onDispose { c.close(); if (catalog === c) catalog = null }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(o); onDispose { lifecycle.removeObserver(o) }
    }
    val cat = catalog
    var language by remember { mutableStateOf(speech.resolvedLanguage().orEmpty()) }
    var pitch by remember { mutableFloatStateOf(speech.pitch) }
    var rateNow by remember { mutableFloatStateOf(rate) }
    var voiceName by remember(language) { mutableStateOf(prefs.voice(language)) }
    var previewing by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    AlertDialog(onDismissRequest = { cat?.stopPreview(); onDismiss() },
        title = { Text("Sesli okuma ayarları") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("speechSettings"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                speech.message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                when {
                    cat == null || (!cat.ready && !cat.failed) -> Text("Ses motorları taranıyor…")
                    cat.failed -> Text("Bu motor başlatılamadı. Başka bir motor seç ya da telefonun metin okuma ayarlarını aç.", color = MaterialTheme.colorScheme.error)
                }
                if (cat != null && cat.ready) {
                    Text("Motor", style = MaterialTheme.typography.labelLarge)
                    val shown = cat.engines
                    if (shown.isEmpty()) Text("Yüklü ses motoru bulunamadı.")
                    shown.forEach { e ->
                        val selected = (engine.ifEmpty { cat.defaultEngine }) == e.name
                        Row(Modifier.fillMaxWidth().clickable { if (!selected) { prefs.engine = e.name; engine = e.name; speech.reconfigure() } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected, { if (!selected) { prefs.engine = e.name; engine = e.name; speech.reconfigure() } })
                            Text(e.label ?: e.name)
                        }
                    }

                    Text("Okuma dili", style = MaterialTheme.typography.labelLarge)
                    if (language.isEmpty()) Text("Kitabın dili bilinmiyor; bir dil seç. Seçimin bu kitap için hatırlanır.", style = MaterialTheme.typography.bodySmall)
                    val langs = cat.languages()
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton({ menu = true }) { Text(if (language.isEmpty()) "Dil seç" else Locale.forLanguageTag(language).getDisplayName(Locale("tr"))) }
                        DropdownMenu(menu, { menu = false }) {
                            langs.forEach { l ->
                                DropdownMenuItem({ Text(l.getDisplayName(Locale("tr"))) }, onClick = {
                                    val tag = l.toLanguageTag(); language = tag; speech.prefs.setBookLanguage(speech.bookId, tag); menu = false; speech.reconfigure()
                                })
                            }
                        }
                    }
                    if (language.isNotEmpty() && !cat.languageAvailable(language)) {
                        Text("Bu motorda ${Locale.forLanguageTag(language).getDisplayName(Locale("tr"))} sesi yüklü değil.", color = MaterialTheme.colorScheme.error)
                        TextButton({ installVoiceData(context) }) { Text("Ses verisini yükle") }
                    }

                    val forLanguage = cat.voices.filter { language.isNotEmpty() && it.locale.language == Locale.forLanguageTag(language).language }
                    Text("Ses", style = MaterialTheme.typography.labelLarge)
                    if (language.isEmpty()) Text("Önce dil seç.", style = MaterialTheme.typography.bodySmall)
                    else if (forLanguage.isEmpty()) Text("Bu dil için ses bulunamadı. Motor ayarlarından ses verisini indir.", style = MaterialTheme.typography.bodySmall)
                    ListItem({ Text("Otomatik (motorun varsayılanı)") }, Modifier.clickable { voiceName = ""; prefs.setVoice(language, ""); speech.reconfigure() }, leadingContent = { RadioButton(voiceName.isEmpty(), { voiceName = ""; prefs.setVoice(language, ""); speech.reconfigure() }) })
                    forLanguage.forEach { v ->
                        val missing = v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                        ListItem(
                            headlineContent = { Text(v.name) },
                            supportingContent = { Text(listOfNotNull(
                                v.locale.getDisplayName(Locale("tr")),
                                if (v.isNetworkConnectionRequired) "internet gerekir" else "çevrimdışı",
                                if (missing) "indirilmesi gerekir" else null).joinToString(" · ")) },
                            leadingContent = { RadioButton(voiceName == v.name, { if (!missing) { voiceName = v.name; prefs.setVoice(language, v.name); speech.reconfigure() } }, enabled = !missing) },
                            trailingContent = {
                                if (missing) TextButton({ installVoiceData(context) }) { Text("İndir") }
                                else IconButton({ previewing = cat.preview(v, v.locale, sample(v.locale), rateNow, pitch); if (!previewing) note = "Örnek çalınamadı" }) { Icon(Icons.Default.PlayArrow, "Örnek dinle") }
                            },
                            modifier = Modifier.clickable(enabled = !missing) { voiceName = v.name; prefs.setVoice(language, v.name); speech.reconfigure() },
                        )
                    }
                    if (language.isNotEmpty()) {
                        val loc = Locale.forLanguageTag(language)
                        OutlinedButton({ val v = forLanguage.firstOrNull { it.name == voiceName }; if (!cat.preview(v, loc, sample(loc), rateNow, pitch)) note = "Örnek çalınamadı" }) { Text("Seçili sesi dinle") }
                    }
                    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                    Text("Hız: ${"%.2f".format(rateNow)}x", style = MaterialTheme.typography.labelLarge)
                    Slider(rateNow, { rateNow = it }, valueRange = 0.5f..2.5f, onValueChangeFinished = { onRate(rateNow) })
                    Text("Perde: ${"%.2f".format(pitch)}", style = MaterialTheme.typography.labelLarge)
                    Slider(pitch, { pitch = it }, valueRange = 0.5f..2f, onValueChangeFinished = { speech.setPitch2(pitch); speech.reconfigure() })
                }
                TextButton({ openSystemTtsSettings(context) }) { Text("Telefonun metin okuma ayarlarını aç") }
            }
        },
        confirmButton = { TextButton({ cat?.stopPreview(); onDismiss() }) { Text("Tamam") } })
}

private fun sample(l: Locale) = when (l.language) {
    "tr" -> "Merhaba, bu sesli okuma için bir örnek cümledir."
    "en" -> "Hello, this is a sample sentence for reading aloud."
    "de" -> "Hallo, dies ist ein Beispielsatz zum Vorlesen."
    "fr" -> "Bonjour, ceci est une phrase d'exemple pour la lecture à voix haute."
    "es" -> "Hola, esta es una frase de ejemplo para la lectura en voz alta."
    else -> "1, 2, 3."
}

fun openSystemTtsSettings(context: Context) {
    val intents = listOf(Intent("com.android.settings.TTS_SETTINGS"), Intent(android.provider.Settings.ACTION_SETTINGS))
    for (i in intents) if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
}

/** Android's own "install voice data" screen; the dialog checks again when the user returns. */
fun installVoiceData(context: Context) {
    val install = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(install) }.isFailure) openSystemTtsSettings(context)
}
