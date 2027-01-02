package app.okur.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.Word
import app.okur.engine.TextIndex
import app.okur.engine.percent
import app.okur.engine.tr
import app.okur.engine.turkish
import app.okur.engine.weave.*
import app.okur.ui.Sheet
import app.okur.ui.SheetTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun languageName(code: String) = when (code) { "es" -> tr("İspanyolca", "Spanish", "español"); "en" -> tr("İngilizce", "English", "inglés"); else -> tr("Türkçe", "Turkish", "turco") }
val Pace.label get() = when (this) { Pace.SLOW -> tr("Yavaş", "Slow", "Lento"); Pace.MEDIUM -> tr("Orta", "Medium", "Medio"); Pace.FAST -> tr("Hızlı", "Fast", "Rápido") }

/** The dictionary form: "la llave", "key". */
fun Entry.shown(target: String) = if (target != "es") en.substringBefore('/') else if (kind != 'N') es.substringBefore('/') else "${if (gender == 'f') "la" else "el"} $es"
fun levelName(l: Int) = when (l) { 0 -> tr("Temel", "Basic", "Básico"); 1 -> tr("Kolay", "Easy", "Fácil"); 2 -> tr("Orta", "Intermediate", "Intermedio"); else -> tr("İleri", "Advanced", "Avanzado") }
/** What it means, in Turkish and, for Spanish, in English as well. */
fun Entry.meaning(target: String): String = if (target == "en") tr[0] else if (turkish) "${tr[0]} · ${en.replace("/", ", ")}" else en.replace("/", ", ")

object Mixing {
    fun key(target: String, entry: String) = "$target|$entry"

    /** What the reader already knows comes into a new book from its first page on. */
    suspend fun known(app: OkurApp, target: String) = app.db.dao().wordsIn(target).filter { it.known || it.seen >= 15 }.map { it.entry }

    /** Words met elsewhere that still need practice. */
    suspend fun met(app: OkurApp, target: String) = app.db.dao().wordsIn(target).filter { !it.known && it.seen < 15 }.map { it.entry }

    /** Counts the words between the old and the new end of what has been read. */
    suspend fun met(app: OkurApp, woven: WovenBook, index: TextIndex, from: String, to: String) {
        fun at(l: String) = l.split(':').mapNotNull { it.toIntOrNull() }.let { if (it.size < 2) 0 to 0 else it[0] to it[1] }
        val (c0, o0) = at(from); val (c1, o1) = at(to)
        val found = HashMap<String, Int>()
        for (c in c0..c1.coerceAtMost(woven.result.chapters.size - 1)) for (s in woven.result.chapters[c].spots)
            if ((c > c0 || s.offset >= o0) && (c < c1 || s.offset < o1)) s.ids.forEach { found.merge(it, 1, Int::plus) }
        val dao = app.db.dao(); val now = System.currentTimeMillis(); val target = woven.plan.target
        for ((id, n) in found) {
            val old = dao.word(key(target, id)) ?: Word(key(target, id), target, id, firstAt = now, lastAt = now)
            dao.save(old.copy(seen = old.seen + n, lastAt = now))
        }
    }

    /** Applies a new plan from the current place on and moves every saved place to where it now stands in the text. */
    suspend fun change(app: OkurApp, id: Long, old: WovenBook, location: String, make: (WeavePlan, Int) -> WeavePlan) = withContext(Dispatchers.IO) {
        val dao = app.db.dao()
        val book = dao.book(id) ?: return@withContext
        val p = location.split(':').map { it.toInt() }
        val plan = make(old.plan, old.result.chapters[p[0]].wordAt(p[1]))
        val fresh = app.library.openReflow(book).use { WovenBook(it, plan).result }
        fun move(l: String): String {
            val x = l.split(':').mapNotNull { it.toIntOrNull() }
            if (x.size < 2 || x[0] !in fresh.chapters.indices) return l
            return "${x[0]}:" + x.drop(1).joinToString(":") { fresh.chapters[x[0]].toWoven(old.result.chapters[x[0]].toOriginal(it)).toString() }
        }
        dao.bookmarksNow(id).forEach { dao.update(it.copy(location = move(it.location))) }
        dao.highlightsNow(id).forEach { dao.update(it.copy(location = move(it.location))) }
        dao.update(book.copy(location = move(location), reach = move(book.reach), weave = plan.toJson()))
    }

    private fun steps(p: WeavePlan, word: Int, s: Step) = p.copy(steps = p.steps.filter { it.word < word || it.word == 0 && word > 0 } + s)
    fun pace(pace: Pace) = { p: WeavePlan, word: Int -> steps(p, word, Step(word, pace)) }
    fun easier(now: Pace) = { p: WeavePlan, word: Int -> steps(p, word, Step(word, Pace.entries[(now.ordinal - 1).coerceAtLeast(0)], ease = true)) }
}

/** The word that was touched, at the foot of the page. */
@Composable
fun WordCard(app: OkurApp, word: ReaderController.TappedWord?, woven: WovenBook?, modifier: Modifier, onHide: (List<String>) -> Unit, onClose: () -> Unit) {
    var last by remember { mutableStateOf(word) }
    if (word != null) last = word
    val target = woven?.plan?.target ?: return
    LaunchedEffect(word) {
        if (word != null) for (id in word.ids) { val now = System.currentTimeMillis(); val k = Mixing.key(target, id)
            val old = app.db.dao().word(k) ?: Word(k, target, id, firstAt = now, lastAt = now)
            app.db.dao().save(old.copy(taps = old.taps + 1, right = 0, known = false, lastAt = now)) }
    }
    AnimatedVisibility(word != null, modifier, fadeIn() + slideInVertically { it / 2 }, fadeOut() + slideOutVertically { it / 2 }) {
        val w = last ?: return@AnimatedVisibility
        Surface(Modifier.padding(12.dp).padding(bottom = 16.dp).widthIn(max = 560.dp).fillMaxWidth().testTag("wordCard"), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
            Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.text, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text(w.original, Modifier.testTag("wordOriginal"), style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton({ app.voice.say(w.text, target) }, Modifier.testTag("wordSay")) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, tr("Dinle", "Listen", "Escuchar")) }
                    IconButton(onClose) { Icon(Icons.Default.Close, tr("Kapat", "Close", "Cerrar")) }
                }
                w.ids.mapNotNull { Lexicon.byId[it] }.forEach { e ->
                    Text("${e.shown(target)}  =  ${e.meaning(target)}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ onHide(w.ids.takeLast(1)) }, Modifier.offset(x = (-12).dp)) { Text(tr("Bu kelimeyi kitapta çevirme", "Don't mix this word in", "No mezclar esta palabra")) }
            }
        }
    }
}

/** How strongly the languages are mixed, changeable from the current page on. */
@Composable
fun MixPanel(app: OkurApp, woven: WovenBook, position: Position?, onChange: ((WeavePlan, Int) -> WeavePlan) -> Unit, close: () -> Unit) {
    val r = woven.result
    val here = position?.location?.split(':')?.map { it.toInt() }
    val word = here?.let { r.chapters[it[0]].wordAt(it[1]) } ?: 0
    val pace = woven.plan.steps.sortedBy { it.word }.lastOrNull { it.word <= word }?.pace ?: woven.plan.steps.first().pace
    val met = remember(position) { if (here == null) 0 else r.chapters.flatMapIndexed { c, ch -> ch.spots.filter { c < here[0] || c == here[0] && it.offset <= here[1] }.flatMap { it.ids } }.toSet().size }
    Sheet(close) {
        SheetTitle(tr("Karışım", "Mixture", "Mezcla"))
        Column(Modifier.padding(horizontal = 24.dp).testTag("mixPanel"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val share = percent((r.share * 100).toInt())
            Text(tr("Kitabın $share kadarı ${languageName(woven.plan.target)}. Şimdiye kadar $met kelimeyle karşılaştın.", "$share of the book is ${languageName(woven.plan.target)}. You have met $met words so far.", "El $share del libro está en ${languageName(woven.plan.target)}. Hasta ahora has visto $met palabras."))
            Button({ onChange(Mixing.easier(pace)) }, Modifier.fillMaxWidth().height(52.dp).testTag("easier")) { Text(tr("Zor geldi, kolaylaştır", "Too hard, make it easier", "Muy difícil, hazlo más fácil")) }
            Text(tr("Son öğrendiğin kelimelerin bir kısmı geri çekilir, yenileri daha seyrek gelir.", "Some of the latest words step back, and new ones come more rarely.", "Algunas de las últimas palabras se retiran y las nuevas llegan más despacio."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("Yeni kelimelerin hızı", "Pace of new words", "Ritmo de palabras nuevas"), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pace.entries.forEach { p -> FilterChip(p == pace, { if (p != pace) onChange(Mixing.pace(p)) }, { Text(p.label) }, Modifier.testTag("pace:${p.name}")) } }
            Text(tr("Değişiklik bulunduğun sayfadan sonrası için geçerli.", "Changes apply from this page on.", "Los cambios se aplican desde esta página."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
