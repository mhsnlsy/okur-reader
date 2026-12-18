package app.okur.reader

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Extension point for dictionaries: add an implementation and choose it here. */
fun interface DictionaryProvider {
    fun lookUp(context: Context, text: String)
}

/** Hands the text to any installed app that processes selections (dictionaries, translators). */
object SystemDictionary : DictionaryProvider {
    override fun lookUp(context: Context, text: String) {
        val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val intent = if (context.packageManager.queryIntentActivities(process, 0).isNotEmpty()) Intent.createChooser(process, "Sözlükte ara")
        else Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, "$text anlamı")
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Sözlük uygulaması bulunamadı", Toast.LENGTH_SHORT).show()
        }
    }
}
