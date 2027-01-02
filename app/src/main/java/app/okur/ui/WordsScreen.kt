package app.okur.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.Word
import app.okur.engine.plural
import app.okur.engine.tr
import app.okur.engine.weave.Lexicon
import app.okur.reader.levelName
import app.okur.reader.meaning
import app.okur.reader.shown
import kotlinx.coroutines.launch

/** Right answers in a row after which a word counts as known. */
private const val ENOUGH = 3

/** Every word met while reading, and a short practice. */
@Composable
fun WordsScreen(app: OkurApp, onBack: () -> Unit) {
    val dao = app.db.dao()
    val all by remember { dao.words() }.collectAsState(initial = emptyList())
    var known by rememberSaveable { mutableStateOf(false) }
    var practice by remember { mutableStateOf<List<Word>?>(null) }
    practice?.let { Practice(app, it) { practice = null }; return }
    val list = all.filter { it.known == known && it.entry in Lexicon.byId }
    Page(tr("Kelimelerim", "My words", "Mis palabras"), onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                // how much of the list, from the most used words to the rarer ones, has come by
                val met = remember(all) { all.mapNotNull { Lexicon.byId[it.entry] }.distinct() }
                Column(Modifier.padding(bottom = 16.dp).testTag("levels"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("${Lexicon.entries.size} önemli kelimeden ${met.size} tanesi", "${met.size} of ${Lexicon.entries.size} useful words", "${met.size} de ${Lexicon.entries.size} palabras útiles"), style = MaterialTheme.typography.titleMedium)
                    for (l in 0..Lexicon.LEVELS.size) {
                        val size = remember { Lexicon.entries.count { Lexicon.level(it) == l } }; val n = met.count { Lexicon.level(it) == l }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(levelName(l), Modifier.width(92.dp), style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator({ n / size.toFloat() }, Modifier.weight(1f).height(8.dp), gapSize = 0.dp, drawStopIndicator = {})
                            Text("$n / $size", Modifier.width(84.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!known, { known = false }, { Text(tr("Öğreniyorum · ${all.count { !it.known }}", "Learning · ${all.count { !it.known }}", "Aprendiendo · ${all.count { !it.known }}")) })
                    FilterChip(known, { known = true }, { Text(tr("Biliyorum · ${all.count { it.known }}", "Known · ${all.count { it.known }}", "Aprendidas · ${all.count { it.known }}")) })
                }
                // the words touched most often, and then those met least lately, come first
                if (!known && list.isNotEmpty()) Button({ practice = list.sortedWith(compareBy<Word> { it.right }.thenByDescending { it.taps }.thenBy { it.lastAt }).take(10) }, Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp).testTag("practice")) {
                    Text(tr("${minOf(10, list.size)} kelimeyi tekrar et", "Practise ${plural(minOf(10, list.size), "word")}", "Practicar ${plural(minOf(10, list.size), "palabra")}"))
                }
                if (list.isEmpty()) Text(if (known) tr("Tekrarda bir kelimeyi üç kez üst üste bilince buraya geçer.", "A word moves here after three right answers in a row.", "Una palabra pasa aquí tras tres aciertos seguidos.")
                    else tr("Okudukça karşılaştığın kelimeler burada birikir.", "The words you meet while reading gather here.", "Aquí se reúnen las palabras que encuentras al leer."), Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(list, key = { it.id }) { w ->
                val e = Lexicon.byId.getValue(w.entry)
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.shown(w.target), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(e.meaning(w.target), style = MaterialTheme.typography.bodyMedium)
                            Text(levelName(Lexicon.level(e)) + " · " + tr("${w.seen} kez okudun", "read ${plural(w.seen, "time")}", "leída ${plural(w.seen, "vez", "veces")}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton({ app.scope.launch { dao.save(w.copy(known = !w.known, right = 0)) } }) { Text(if (known) tr("Geri al", "Undo", "Deshacer") else tr("Biliyorum", "I know it", "La sé")) }
                        IconButton({ app.voice.say(e.shown(w.target), w.target) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, tr("Dinle", "Listen", "Escuchar")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Practice(app: OkurApp, words: List<Word>, onDone: () -> Unit) {
    var i by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    var right by remember { mutableIntStateOf(0) }
    BackHandler(onBack = onDone)
    Page(if (i < words.size) "${i + 1} / ${words.size}" else tr("Bitti", "Done", "Listo"), onDone) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            if (i >= words.size) {
                Text(tr("${words.size} kelimeden $right tanesini bildin.", "You knew $right of ${words.size} words.", "Sabías $right de ${words.size} palabras."), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.weight(1f))
                Button(onDone, Modifier.fillMaxWidth().height(54.dp)) { Text(tr("Kapat", "Close", "Cerrar")) }
                return@Column
            }
            val w = words[i]; val e = Lexicon.byId.getValue(w.entry)
            fun answer(yes: Boolean) {
                val r = if (yes) w.right + 1 else 0
                app.scope.launch { app.db.dao().save(w.copy(right = r, known = r >= ENOUGH, lastAt = System.currentTimeMillis())) }
                if (yes) right++
                open = false; i++
            }
            Text(e.shown(w.target), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
            IconButton({ app.voice.say(e.shown(w.target), w.target) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, tr("Dinle", "Listen", "Escuchar")) }
            Text(if (open) e.meaning(w.target) else " ", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            if (!open) Button({ open = true }, Modifier.fillMaxWidth().height(54.dp).testTag("reveal")) { Text(tr("Anlamını göster", "Show the meaning", "Mostrar el significado")) }
            else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ answer(false) }, Modifier.weight(1f).height(54.dp)) { Text(tr("Bilemedim", "Didn't know", "No la sabía")) }
                Button({ answer(true) }, Modifier.weight(1f).height(54.dp).testTag("knew")) { Text(tr("Bildim", "Knew it", "La sabía")) }
            }
        }
    }
}
