package app.okur.ui

import app.okur.engine.tr
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.Book
import app.okur.data.Highlight

private val colorNames get() = linkedMapOf("#FFD54F" to tr("Sarı", "Yellow"), "#81C784" to tr("Yeşil", "Green"), "#64B5F6" to tr("Mavi", "Blue"), "#F48FB1" to tr("Pembe", "Pink"))

/** Position inside the book, for ordering ("chapter:start:end" or "page:start:end@boxes"). */
private fun order(h: Highlight): Pair<Int, Int> {
    val p = h.location.substringBefore('@').split(':').mapNotNull { it.toIntOrNull() }
    return (p.getOrNull(0) ?: 0) to (p.getOrNull(1) ?: 0)
}

/** The plain text file: highlights grouped by colour, each followed by its note. It is built on demand, so it is never stale and never a library item. */
fun highlightsText(book: Book, list: List<Highlight>): String {
    val sb = StringBuilder()
    sb.append(tr("VURGULAR VE NOTLAR\n", "HIGHLIGHTS AND NOTES\n")).append(tr("Kitap: ", "Book: ")).append(book.title).append('\n')
    if (book.author.isNotBlank()) sb.append(tr("Yazar: ", "Author: ")).append(book.author).append('\n')
    sb.append(tr("Tarih: ", "Date: ")).append(formatDate(System.currentTimeMillis())).append('\n')
    sb.append(tr("Toplam: ", "Total: ")).append(list.size).append(tr(" vurgu, ", " highlights, ")).append(list.count { it.note.isNotBlank() }).append(tr(" not\n", " notes\n"))
    if (list.isEmpty()) return sb.append(tr("\nHenüz vurgu yok.\n", "\nNo highlights yet.\n")).toString()
    val groups = list.groupBy { h -> colorNames.keys.firstOrNull { it.equals(h.color, true) } ?: "other" }
    for (key in colorNames.keys + "other") {
        val items = groups[key]?.sortedWith(compareBy({ order(it).first }, { order(it).second })) ?: continue
        sb.append("\n==============================\n").append(colorNames[key] ?: tr("Diğer renkler", "Other colors")).append(" (").append(items.size).append(")\n==============================\n")
        items.forEachIndexed { i, h ->
            sb.append('\n').append(i + 1).append(". “").append(h.selectedText.replace(Regex("\\s+"), " ").trim()).append("”\n")
            if (h.location.contains('@')) sb.append(tr("   Sayfa ", "   Page ")).append(order(h).first + 1).append('\n')
            if (h.note.isNotBlank()) sb.append(tr("   Not: ", "   Note: ")).append(h.note.trim().replace("\n", "\n        ")).append('\n')
        }
    }
    return sb.toString()
}

private fun fileName(book: Book) = (book.title.ifBlank { tr("Kitap", "Book") } + tr(" - vurgular ve notlar.txt", " - highlights and notes.txt")).replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightsTextScreen(app: OkurApp, id: Long, onBack: () -> Unit) {
    val dao = app.db.dao()
    val context = LocalContext.current
    val book by remember { dao.bookFlow(id) }.collectAsState(initial = null)
    val list by remember { dao.highlights(id) }.collectAsState(initial = emptyList())
    val b = book ?: return
    val text = remember(b, list) { highlightsText(b, list) }
    BackHandler(onBack = onBack)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } }
            .onSuccess { Toast.makeText(context, tr("Kaydedildi", "Saved"), Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(context, tr("Kaydedilemedi", "Couldn't save"), Toast.LENGTH_SHORT).show() }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("Vurgu ve notlar", "Highlights and notes")) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back")) } },
            actions = {
                IconButton({ save.launch(fileName(b)) }) { Icon(Icons.Default.Save, tr("Dosya olarak kaydet (.txt)", "Save as file (.txt)")) }
                IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, fileName(b)).putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(send, tr("Paylaş", "Share")))
                }) { Icon(Icons.Default.Share, tr("Paylaş", "Share")) }
            })
    }) { padding ->
        SelectionContainer {
            Text(text, Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp).fillMaxWidth(),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
