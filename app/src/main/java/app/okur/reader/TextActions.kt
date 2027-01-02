package app.okur.reader

import app.okur.engine.tr
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/** What the selection menu does with the selected text: translate, search the web, share. */
object TextActions {
    private fun launch(context: Context, intent: Intent, missing: String) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: ActivityNotFoundException) { Toast.makeText(context, missing, Toast.LENGTH_SHORT).show() }
    }

    private const val TRANSLATE_PKG = "com.google.android.apps.translate"

    /** The language a selection is translated into: the phone's own; a book already in that language goes into English, an English one into Turkish. */
    fun targetLanguage(bookLanguage: String): String {
        val own = java.util.Locale.getDefault().language
        return if (!bookLanguage.lowercase().startsWith(own)) own else if (own == "en") "tr" else "en"
    }

    /**
     * Opens Google Translate's own small popup over the book (the app's text-processing entry), with the selected text already in it.
     * Without the Translate app: any other installed text processor, then translate.google.com.
     */
    /** Google Translate's popup over the book. False when the Translate app is not installed. */
    fun translateInApp(context: Context, text: String): Boolean {
        val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text.take(1500)).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        return try { context.startActivity(Intent(process).setPackage(TRANSLATE_PKG)); true } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
    }

    fun translate(context: Context, text: String, bookLanguage: String) {
        if (translateInApp(context, text)) return
        val uri = Uri.parse("https://translate.google.com/").buildUpon()
            .appendQueryParameter("sl", "auto").appendQueryParameter("tl", targetLanguage(bookLanguage))
            .appendQueryParameter("text", text.take(1500)).appendQueryParameter("op", "translate").build()
        launch(context, Intent(Intent.ACTION_VIEW, uri), tr("Çeviri açılamadı", "Couldn't open the translation", "No se pudo abrir la traducción"))
    }

    fun webSearch(context: Context, text: String) {
        val query = text.replace(Regex("\\s+"), " ").trim().take(200)
        val uri = Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", query).build()
        launch(context, Intent(Intent.ACTION_VIEW, uri), tr("Tarayıcı bulunamadı", "No browser found", "No se encontró ningún navegador"))
    }

    fun share(context: Context, text: String, title: String, author: String) {
        val body = "“${text.trim()}”\n\n— " + listOf(title, author).filter { it.isNotBlank() }.joinToString(", ")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body)
        launch(context, Intent.createChooser(send, tr("Paylaş", "Share", "Compartir")), tr("Paylaşılacak uygulama yok", "No app to share with", "No hay ninguna app con la que compartir"))
    }
}
