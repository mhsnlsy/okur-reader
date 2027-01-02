package app.okur.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.Book
import app.okur.engine.tr
import app.okur.engine.weave.*
import app.okur.reader.Mixing
import app.okur.reader.ReflowController
import app.okur.reader.label
import app.okur.reader.levelName
import app.okur.reader.languageName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Asked when another language is first mixed into a book. The mixing starts at the page that is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupScreen(app: OkurApp, book: Book, controller: ReflowController, onBack: () -> Unit, onDone: (WeavePlan) -> Unit) {
    var source by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf("es") }
    var from by remember { mutableIntStateOf(0) }
    var pace by remember { mutableStateOf(Pace.SLOW) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        source = withContext(Dispatchers.Default) {
            val t = controller.bookIndex.texts; val n = t.size
            // the middle of the book: title pages and notices at the front are often in another language
            Weaver.language(t.subList(n / 3, minOf(n, n / 3 + 4)).joinToString(" "), book.language)
        }
    }
    Page(tr("Dil karıştır", "Mix a language in", "Mezclar un idioma"), onBack) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("Okudukça bazı kelimeler başka dile döner. Cümle anlaşılır kalır, kelimeyi yeri geldikçe öğrenirsin. Bir kelimeye dokununca anlamı açılır.", "As you read, some words turn into another language. The sentence stays clear and you learn the word where it stands. Touch a word to see its meaning.", "Mientras lees, algunas palabras pasan a otro idioma. La frase se entiende y aprendes la palabra en su sitio. Toca una palabra para ver su significado."), style = MaterialTheme.typography.bodyLarge)
            val s = source
            if (s == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            if (s.isEmpty()) {
                Text(tr("Bu kitabın dilini tanıyamadım. Türkçe ve İngilizce kitapların arasına kelime karıştırabiliyorum.", "I couldn't recognise the language of this book. Words can be mixed into Turkish and English books.", "No reconozco el idioma de este libro. Se pueden mezclar palabras en libros turcos e ingleses."))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("tr", "en").forEach { l -> OutlinedButton({ source = l }) { Text(languageName(l)) } } }
            } else {
                val to = if (s == "en") "es" else target
                Text(tr("Kitap ${languageName(s)}. Araya hangi dil karışsın?", "The book is in ${languageName(s)}. Which language should be mixed in?", "El libro está en ${languageName(s)}. ¿Qué idioma se mezcla?"), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (s == "en") listOf("es") else listOf("es", "en")).forEach { l -> FilterChip(to == l, { target = l }, { Text(languageName(l)) }, Modifier.testTag("to:$l")) }
                }
                Text(tr("Hangi kelimelerden başlayalım?", "Which words should we start with?", "¿Con qué palabras empezamos?"), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(0) + Lexicon.LEVELS).forEachIndexed { l, n -> FilterChip(from == n, { from = n }, { Text(levelName(l)) }, Modifier.testTag("from:$l")) }
                }
                Text(if (from == 0) tr("En çok kullanılan kelimeden başlar, gittikçe daha seyrek kullanılanlara geçer.", "Starts with the most used word and moves on to rarer ones.", "Empieza por la palabra más usada y sigue con las menos frecuentes.")
                    else tr("En çok kullanılan ilk $from kelimeyi atlar.", "Skips the $from most used words.", "Se salta las $from palabras más usadas."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("Ne kadar hızlı zorlaşsın?", "How quickly should it get harder?", "¿Con qué rapidez debe complicarse?"), style = MaterialTheme.typography.titleMedium)
                Pace.entries.forEach { p ->
                    Surface(shape = RoundedCornerShape(16.dp), color = if (p == pace) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().selectable(p == pace) { pace = p }.testTag("setup:${p.name}")) {
                        Column(Modifier.padding(16.dp, 12.dp)) {
                            Text(p.label, style = MaterialTheme.typography.titleMedium)
                            Text(when (p) {
                                Pace.SLOW -> tr("Yaklaşık her sayfada bir yeni kelime. Başlangıç için önerilen.", "About one new word a page. Best to start with.", "Más o menos una palabra nueva por página. Ideal para empezar.")
                                Pace.MEDIUM -> tr("Sayfada bir iki yeni kelime.", "One or two new words a page.", "Una o dos palabras nuevas por página.")
                                Pace.FAST -> tr("Sayfada üç yeni kelime. Dili biraz biliyorsan.", "Three new words a page. If you know some of the language.", "Tres palabras nuevas por página. Si ya sabes algo del idioma.")
                            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(tr("Karışım şu anki sayfadan başlar, öncesi olduğu gibi kalır. Dilediğinde kapatabilirsin; yer imlerin ve notların yerinde durur.", "It starts at the current page; what comes before stays as it is. You can turn it off at any time, and your bookmarks and notes stay in place.", "Empieza en la página actual; lo anterior queda igual. Puedes desactivarlo cuando quieras y tus marcadores y notas seguirán en su sitio."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button({
                    busy = true
                    scope.launch {
                        val at = controller.position?.location ?: "0:0"
                        val start = withContext(Dispatchers.IO) { app.library.openReflow(book).use { Weaver.wordAt(it, at) } }
                        onDone(WeavePlan(s, to, listOf(Step(0, pace)), Mixing.known(app, to), from = from, met = Mixing.met(app, to), start = start))
                    }
                }, Modifier.fillMaxWidth().height(54.dp).testTag("setupStart"), enabled = !busy) { Text(tr("Okumaya başla", "Start reading", "Empezar a leer")) }
            }
        }
    }
}
