package app.okur.data

import app.okur.engine.tr
import app.okur.engine.plural
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.okur.OkurApp
import app.okur.engine.FeedProblem
import app.okur.engine.GoodreadsFeedException
import app.okur.engine.GoodreadsRss
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Reads the public RSS shelves of the user's Goodreads profile into their own table. The phone asks Goodreads directly (there is no backend of
 * ours, and CORS only concerns browsers). RSS is not a guaranteed API, so every failure is told apart and the stored shelves stay as they were.
 */
class Goodreads(private val app: OkurApp) {
    private val mutex = Mutex()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> get() = _running

    /** Saves a profile link / RSS link / user id. Returns an error text, or null when it was recognised. Changing the profile empties the old shelves. */
    suspend fun connect(input: String): String? {
        val p = GoodreadsRss.profile(input) ?: return tr("Profil bağlantısı tanınmadı. Örnek: goodreads.com/user/show/59856911", "Profile link not recognized. Example: goodreads.com/user/show/12345678", "No se reconoce el enlace del perfil. Ejemplo: goodreads.com/user/show/12345678")
        val now = app.prefs.goodreads.first()
        if (now.userId != p.userId) app.db.dao().clearGoodreads()
        app.prefs.setGoodreads(if (now.userId == p.userId) now.copy(key = p.key.ifEmpty { now.key }) else GoodreadsConnection(p.userId, p.key))
        return null
    }

    suspend fun disconnect() {
        withContext(Dispatchers.Main) { android.webkit.CookieManager.getInstance().removeAllCookies(null) } // the in-app browser's sign-in
        app.db.dao().clearGoodreads()
        app.prefs.setGoodreads(GoodreadsConnection(""))
    }

    /** Imports Goodreads' "Export Library" CSV (for profiles whose RSS is closed). Nothing is copied into the Papyrio library. */
    suspend fun importCsv(uri: android.net.Uri): String = mutex.withLock {
        _running.value = true
        try {
            val conn = app.prefs.goodreads.first()
            val text = try { withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.use { readLimited(it, 20_000_000).toString(Charsets.UTF_8) } } }
                catch (e: Exception) { return@withLock tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo") }
            val list = try { GoodreadsRss.parseCsv(text) } catch (e: GoodreadsFeedException) { return@withLock e.message ?: tr("Dosya okunamadı", "The file couldn't be read", "No se pudo leer el archivo") }
            if (list.isEmpty()) return@withLock tr("Dosyada okunacak kitap yok", "No books found in the file", "No se encontraron libros en el archivo")
            val dao = app.db.dao()
            val existing = dao.goodreadsNow().map { it.stored() }
            val plan = GoodreadsRss.plan(existing, list, GoodreadsRss.SHELVES.toSet())
            val now = System.currentTimeMillis()
            // the export has no cover links: keep the ones an earlier RSS sync saved
            val covers = existing.associate { it.item.bookId to it.item.cover }
            if (plan.upserts.isNotEmpty()) dao.upsertGoodreads(plan.upserts.map { it.copy(item = it.item.copy(cover = covers[it.item.bookId].orEmpty())).entity(now) })
            if (plan.removed.isNotEmpty()) dao.deleteGoodreads(plan.removed)
            val text2 = tr("CSV: ${plan.added} yeni kitap, ${plan.updated} güncellendi, ${plan.removed.size} kaldırıldı (${list.size} kitap okundu)", "CSV: ${plan.added} new, ${plan.updated} updated, ${plan.removed.size} removed (${plural(list.size, "book")} read)", "CSV: ${plan.added} nuevos, ${plan.updated} actualizados, ${plan.removed.size} quitados (${plural(list.size, "libro", "libros")} leídos)")
            app.prefs.setGoodreads(conn.copy(lastAt = now, status = "ok", message = text2, changed = plan.added + plan.updated + plan.removed.size))
            text2
        } finally { _running.value = false }
    }

    private fun explain(e: GoodreadsFeedException) = base(e) + (e.message?.let { " [$it]" } ?: "")

    private fun base(e: GoodreadsFeedException) = when (e.problem) {
        FeedProblem.NETWORK -> tr("İnternet bağlantısı yok ya da Goodreads'e ulaşılamadı.", "No internet connection, or Goodreads can't be reached.", "No hay conexión a internet o no se puede acceder a Goodreads.")
        FeedProblem.DENIED -> tr("Goodreads erişimi reddetti. Profilin ve raflarının herkese açık olduğundan emin ol (Goodreads ayarları ▸ Gizlilik).", "Goodreads denied access. Make sure your profile and shelves are public (Goodreads settings ▸ Privacy).", "Goodreads denegó el acceso. Comprueba que tu perfil y tus estanterías sean públicos (ajustes de Goodreads ▸ Privacy).")
        FeedProblem.NOT_FOUND -> tr("Goodreads raflarını bulamadı (HTTP 404). Profil numarasını ve rafların herkese açık olduğunu kontrol et.", "Your Goodreads shelves weren't found (HTTP 404). Check the profile number and that the shelves are public.", "No se encontraron tus estanterías de Goodreads (HTTP 404). Comprueba el número de perfil y que las estanterías sean públicas.")
        FeedProblem.RATE_LIMIT -> tr("Goodreads çok sık istek yapıldığını bildirdi. Biraz sonra tekrar dene.", "Goodreads says there were too many requests. Try again in a little while.", "Goodreads dice que hubo demasiadas solicitudes. Inténtalo de nuevo dentro de un rato.")
        FeedProblem.SERVER -> tr("Goodreads şu an yanıt vermiyor.", "Goodreads isn't responding right now.", "Goodreads no responde en este momento.")
        FeedProblem.PARSE -> tr("Goodreads'ten beklenmeyen bir yanıt geldi (sayfa biçimi değişmiş olabilir).", "Unexpected response from Goodreads (its page layout may have changed).", "Respuesta inesperada de Goodreads (puede que haya cambiado el diseño de su página).")
        FeedProblem.EMPTY -> tr("Goodreads boş yanıt verdi.", "Goodreads sent an empty response.", "Goodreads envió una respuesta vacía.")
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 25000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Papyrio/1.8 (kisisel okuma uygulamasi)")
            c.setRequestProperty("Accept", "application/rss+xml, application/xml;q=0.9, */*;q=0.5")
            val code = c.responseCode
            when {
                code == 200 -> {}
                code == 401 || code == 403 -> throw GoodreadsFeedException(FeedProblem.DENIED, "HTTP $code")
                code == 404 -> throw GoodreadsFeedException(FeedProblem.NOT_FOUND, "HTTP 404")
                code == 429 -> throw GoodreadsFeedException(FeedProblem.RATE_LIMIT, "HTTP 429")
                else -> throw GoodreadsFeedException(FeedProblem.SERVER, "HTTP $code")
            }
            if (c.url.path.contains("sign_in")) throw GoodreadsFeedException(FeedProblem.DENIED, tr("giriş sayfasına yönlendirildi", "redirected to the sign-in page", "redirigido a la página de inicio de sesión"))
            c.inputStream.use { readLimited(it, 6_000_000).toString(Charsets.UTF_8) }
        } catch (e: IOException) {
            throw GoodreadsFeedException(FeedProblem.NETWORK, e.message ?: tr("ağ hatası", "network error", "error de red"))
        } finally { c.disconnect() }
    }

    /** RSS first; when Goodreads refuses it (404, closed, changed), the public shelf pages of the same profile are read instead. */
    private suspend fun shelf(c: GoodreadsConnection, name: String): List<GoodreadsRss.Stored> = try { shelfRss(c, name) } catch (e: GoodreadsFeedException) {
        if (e.problem == FeedProblem.NETWORK || e.problem == FeedProblem.RATE_LIMIT) throw e
        try { shelfPages(c, name) } catch (e2: GoodreadsFeedException) {
            // report both attempts, with the HTTP codes, so a failure can be understood from the screen alone
            throw GoodreadsFeedException(e2.problem, tr("RSS: ${e.message}; raf sayfası: ${e2.message}", "RSS: ${e.message}; shelf page: ${e2.message}", "RSS: ${e.message}; página de la estantería: ${e2.message}"))
        }
    }

    /**
     * Goodreads answers plain HTTP clients with a bot check (HTTP 202, no content). The shelf page is therefore opened in the system WebView — a real
     * browser engine that runs the page's own script — and its HTML is read once the list is there. Nothing is faked: the page is loaded like any visitor would.
     */
    private suspend fun shelfPages(c: GoodreadsConnection, name: String): List<GoodreadsRss.Stored> {
        val out = ArrayList<GoodreadsRss.Stored>()
        for (page in 1..30) {
            val items = GoodreadsRss.parseShelfHtml(webPage(GoodreadsRss.shelfPageUrl(c.userId, name, page, 100)), name)
            out += items
            if (items.size < 20) break // the pages hold up to 100; a short page is the last one
            delay(1200)
        }
        return out
    }

    /** The same switch as "Request desktop site" in a browser: the shelf table only exists in the desktop layout. */
    fun desktopSite(wv: android.webkit.WebView) {
        wv.settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        wv.settings.useWideViewPort = true; wv.settings.loadWithOverviewMode = true
    }

    /** Waits until the shelf page [expect] (a URL fragment) shows its book list in [wv]; returns the page HTML, or null after [timeoutMs]. Main thread. */
    suspend fun readyHtml(wv: android.webkit.WebView, expect: String, timeoutMs: Long): String? {
        val start = System.currentTimeMillis()
        val deadline = start + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(1000)
            // after 25 s a page that shows books but not the expected table is handed over anyway, so a changed layout is reported instead of waited for
            val late = System.currentTimeMillis() - start > 25_000
            val ready = "(function(){var d=document;if(location.href.indexOf('$expect')<0)return '';if(d.querySelector('tr.bookalike')||d.querySelector('#booksBody')||(d.body&&/No matching items/i.test(d.body.innerText))||location.href.indexOf('sign_in')>0||($late&&d.querySelector('a[href*=\\'/book/show/\\']')))return d.documentElement.outerHTML;return '';})()"
            val html = kotlin.coroutines.suspendCoroutine<String> { k ->
                wv.evaluateJavascript(ready) { r -> k.resumeWith(Result.success(runCatching { org.json.JSONTokener(r).nextValue() as? String ?: "" }.getOrDefault(""))) }
            }
            if (html.isNotEmpty()) return html
        }
        return null
    }

    /** Stores what the visible browser read ([fetched] from the shelves in [read]); shelves that failed keep their old data. */
    suspend fun applyWeb(fetched: List<GoodreadsRss.Stored>, read: Set<String>, failure: String?): String = mutex.withLock {
        _running.value = true
        try {
            val conn = app.prefs.goodreads.first()
            val dao = app.db.dao()
            val existing = dao.goodreadsNow().map { it.stored() }
            if (read.isEmpty() || (fetched.isEmpty() && existing.isNotEmpty())) {
                val why = failure ?: tr("Raflar boş döndü; kayıtlı veriler korundu.", "The shelves came back empty; your saved data was kept.", "Las estanterías llegaron vacías; se conservaron los datos guardados.")
                app.prefs.setGoodreads(conn.copy(status = "error", message = why, changed = 0))
                return@withLock why
            }
            val plan = GoodreadsRss.plan(existing, fetched, read)
            val now = System.currentTimeMillis()
            if (plan.upserts.isNotEmpty()) dao.upsertGoodreads(plan.upserts.map { it.entity(now) })
            if (plan.removed.isNotEmpty()) dao.deleteGoodreads(plan.removed)
            val parts = buildList {
                if (plan.added > 0) add(tr("${plan.added} yeni kitap", "${plural(plan.added, "new book")}", "${plural(plan.added, "libro nuevo", "libros nuevos")}"))
                if (plan.updated > 0) add(tr("${plan.updated} kitap güncellendi", "${plural(plan.updated, "book")} updated", "actualizados: ${plural(plan.updated, "libro", "libros")}"))
                if (plan.removed.isNotEmpty()) add(tr("${plan.removed.size} kitap raflardan çıktı", "${plural(plan.removed.size, "book")} left the shelves", "quitados de las estanterías: ${plural(plan.removed.size, "libro", "libros")}"))
            }
            var text = if (parts.isEmpty()) tr("Değişiklik yok", "No changes", "Sin cambios") else parts.joinToString(", ")
            if (failure != null) text += ". $failure"
            app.prefs.setGoodreads(conn.copy(lastAt = now, status = if (failure != null) "partial" else "ok", message = text, changed = plan.added + plan.updated + plan.removed.size))
            text
        } finally { _running.value = false }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private suspend fun webPage(url: String): String = withContext(Dispatchers.Main) {
        val wv = android.webkit.WebView(app)
        try {
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            desktopSite(wv)
            wv.loadUrl(url)
            val ready = "(function(){var d=document;if(d.querySelector('tr.bookalike')||d.querySelector('#booksBody')||(d.body&&/No matching items/i.test(d.body.innerText))||location.href.indexOf('sign_in')>0)return d.documentElement.outerHTML;return '';})()"
            val deadline = System.currentTimeMillis() + 35_000
            var last = ""
            while (System.currentTimeMillis() < deadline) {
                delay(1000)
                val html = kotlin.coroutines.suspendCoroutine<String> { k ->
                    wv.evaluateJavascript(ready) { r -> k.resumeWith(Result.success(runCatching { org.json.JSONTokener(r).nextValue() as? String ?: "" }.getOrDefault(""))) }
                }
                if (html.isNotEmpty()) return@withContext html
                last = tr("sayfa yüklenmedi", "the page didn't load", "la página no se cargó")
            }
            throw GoodreadsFeedException(FeedProblem.DENIED, tr("Goodreads'in doğrulaması geçilemedi ($last, zaman aşımı)", "Goodreads' verification wasn't passed ($last, timed out)", "No se superó la verificación de Goodreads ($last, se agotó el tiempo)"))
        } finally {
            wv.stopLoading(); wv.destroy()
        }
    }

    private suspend fun shelfRss(c: GoodreadsConnection, name: String): List<GoodreadsRss.Stored> {
        val out = ArrayList<GoodreadsRss.Stored>()
        var paged = true
        for (page in 1..25) {
            val items = if (paged) try {
                GoodreadsRss.parse(get(GoodreadsRss.feedUrl(c.userId, name, page, PER_PAGE, c.key)))
            } catch (e: GoodreadsFeedException) {
                // some profiles answer 404 to the paging parameters: ask the plain feed instead (it holds the newest books)
                if (page == 1 && (e.problem == FeedProblem.NOT_FOUND || e.problem == FeedProblem.DENIED)) {
                    paged = false
                    GoodreadsRss.parse(get(GoodreadsRss.plainFeedUrl(c.userId, name, c.key)))
                } else throw e
            } else break
            items.forEach { out += GoodreadsRss.Stored(it, name) }
            if (!paged || items.size < PER_PAGE) break
            delay(1000) // be gentle with Goodreads
        }
        return out
    }

    /** Fetches the three shelves and updates the stored books. Returns the result line; a failure never removes what was stored. */
    suspend fun sync(): String = mutex.withLock {
        _running.value = true
        try {
            val conn = app.prefs.goodreads.first()
            if (conn.userId.isEmpty()) return@withLock tr("Goodreads profili bağlı değil", "No Goodreads profile connected", "No hay ningún perfil de Goodreads conectado").also { app.prefs.setGoodreads(conn.copy(status = "error", message = it)) }
            val dao = app.db.dao()
            val fetched = ArrayList<GoodreadsRss.Stored>()
            val read = HashSet<String>()
            val failed = ArrayList<Pair<String, GoodreadsFeedException>>()
            for ((i, name) in GoodreadsRss.SHELVES.withIndex()) {
                if (i > 0) delay(1500)
                try { fetched += shelf(conn, name); read += name } catch (e: GoodreadsFeedException) {
                    failed += name to e
                    if (e.problem == FeedProblem.RATE_LIMIT || e.problem == FeedProblem.DENIED || e.problem == FeedProblem.NOT_FOUND) break // the other shelves would fail the same way
                }
            }
            val existing = dao.goodreadsNow().map { it.stored() }
            val failure = failed.firstOrNull()?.second
            if (read.isEmpty() || (fetched.isEmpty() && existing.isNotEmpty())) {
                // nothing usable arrived: keep every stored shelf and say why
                val why = failure?.let { explain(it) } ?: tr("Raflar boş döndü; kayıtlı veriler korundu.", "The shelves came back empty; your saved data was kept.", "Las estanterías llegaron vacías; se conservaron los datos guardados.")
                app.prefs.setGoodreads(conn.copy(status = "error", message = why, changed = 0))
                return@withLock why
            }
            val plan = GoodreadsRss.plan(existing, fetched, read)
            val now = System.currentTimeMillis()
            if (plan.upserts.isNotEmpty()) dao.upsertGoodreads(plan.upserts.map { it.entity(now) })
            if (plan.removed.isNotEmpty()) dao.deleteGoodreads(plan.removed)
            val changed = plan.added + plan.updated + plan.removed.size
            val parts = buildList {
                if (plan.added > 0) add(tr("${plan.added} yeni kitap", "${plural(plan.added, "new book")}", "${plural(plan.added, "libro nuevo", "libros nuevos")}"))
                if (plan.updated > 0) add(tr("${plan.updated} kitap güncellendi", "${plural(plan.updated, "book")} updated", "actualizados: ${plural(plan.updated, "libro", "libros")}"))
                if (plan.removed.isNotEmpty()) add(tr("${plan.removed.size} kitap raflardan çıktı", "${plural(plan.removed.size, "book")} left the shelves", "quitados de las estanterías: ${plural(plan.removed.size, "libro", "libros")}"))
            }
            var text = if (parts.isEmpty()) tr("Değişiklik yok", "No changes", "Sin cambios") else parts.joinToString(", ")
            val partial = failed.isNotEmpty()
            if (partial) text += tr(". Alınamayan raf: ", ". Shelf not received: ", ". Estantería no recibida: ") + failed.joinToString { GoodreadsRss.shelfLabel(it.first) } + " (" + explain(failure!!) + ")"
            app.prefs.setGoodreads(conn.copy(lastAt = now, status = if (partial) "partial" else "ok", message = text, changed = changed))
            text
        } finally { _running.value = false }
    }

    companion object { const val PER_PAGE = 100 }
}

/** Reads at most [limit] bytes (InputStream.readNBytes needs Android 13). */
private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16384)
    while (out.size() < limit) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}

/** Book covers from Goodreads, cached on disk; shown when the phone is offline too, once they were seen. */
object RemoteCover {
    private val memory = LruCache<String, Bitmap>(40)

    suspend fun load(context: Context, url: String): Bitmap? {
        if (!url.startsWith("https://")) return null
        memory.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "goodreads").apply { mkdirs() }
            val file = File(dir, MessageDigest.getInstance("MD5").digest(url.toByteArray()).joinToString("") { "%02x".format(it) })
            if (!file.exists()) {
                runCatching {
                    val c = URL(url).openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 10000; c.readTimeout = 15000
                        c.setRequestProperty("User-Agent", "Papyrio/1.8 (kisisel okuma uygulamasi)")
                        if (c.responseCode == 200) c.inputStream.use { file.writeBytes(readLimited(it, 2_000_000)) }
                    } finally { c.disconnect() }
                }
            }
            BitmapFactory.decodeFile(file.path)?.also { memory.put(url, it) } ?: run { file.delete(); null }
        }
    }
}
