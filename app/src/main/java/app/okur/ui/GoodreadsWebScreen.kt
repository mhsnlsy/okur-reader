package app.okur.ui

import app.okur.engine.tr
import app.okur.engine.plural
import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.okur.OkurApp
import app.okur.engine.GoodreadsFeedException
import app.okur.engine.GoodreadsRss
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.coroutines.suspendCoroutine

private const val SIGN_IN = "https://www.goodreads.com/user/sign_in"

/** Finds the signed-in member's id: the "My Books" link of the page header points at /review/list/<id>. */
private const val FIND_ID = "(function(){if(!/(^|\\.)goodreads\\.com$/.test(location.hostname))return '';if(location.pathname.indexOf('sign_in')>=0||location.pathname.indexOf('sign_up')>=0)return '';var a=document.querySelector(\"a[href*='/review/list/']\");if(!a)return '';var m=(a.getAttribute('href')||'').match(/\\/review\\/list\\/(\\d+)/);return m?m[1]:'';})()"

/**
 * Goodreads in a visible in-app browser. Not signed in yet: the Goodreads sign-in page opens, the person signs in there (the app never sees the
 * password), the account is recognised and the shelves are read at once. Already signed in: the shelves are read with that session.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoodreadsWebScreen(app: OkurApp, onBack: () -> Unit) {
    var status by remember { mutableStateOf(tr("Goodreads açılıyor…", "Opening Goodreads…", "Abriendo Goodreads…")) }
    var finished by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Goodreads") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) } })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (!finished) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, Modifier.padding(16.dp, 10.dp), style = MaterialTheme.typography.bodyMedium)
            AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    keepScreenOn = true // the page is read while this screen is open
                    webViewClient = WebViewClient()
                    web = this
                }
            })
        }
    }

    DisposableEffect(Unit) { onDispose { web?.stopLoading(); web?.destroy() } }

    LaunchedEffect(web) {
        val wv = web ?: return@LaunchedEffect
        var conn = app.prefs.goodreads.first()

        if (conn.userId.isEmpty()) {
            status = tr("Goodreads hesabınla giriş yap. Giriş bitince kitapların otomatik okunacak.", "Sign in with your Goodreads account. Your books are read automatically once you're in.", "Inicia sesión con tu cuenta de Goodreads. Al entrar, tus libros se leen automáticamente.")
            wv.loadUrl(SIGN_IN)
            var id = ""
            val deadline = System.currentTimeMillis() + 15 * 60_000
            while (id.isEmpty() && System.currentTimeMillis() < deadline) {
                delay(1500)
                id = suspendCoroutine { k ->
                    wv.evaluateJavascript(FIND_ID) { r -> k.resumeWith(Result.success(runCatching { org.json.JSONTokener(r).nextValue() as? String ?: "" }.getOrDefault(""))) }
                }
            }
            if (id.isEmpty()) { status = tr("Giriş tamamlanmadı. Tekrar denemek için Goodreads düğmesine dokun.", "Sign-in wasn't completed. Tap the Goodreads button to try again.", "No se completó el inicio de sesión. Toca el botón de Goodreads para intentarlo de nuevo."); finished = true; return@LaunchedEffect }
            app.goodreads.connect(id)
            conn = app.prefs.goodreads.first()
            status = tr("Giriş yapıldı. Raflar okunuyor…", "Signed in. Reading your shelves…", "Sesión iniciada. Leyendo tus estanterías…")
        }

        app.goodreads.desktopSite(wv)
        val fetched = ArrayList<GoodreadsRss.Stored>(); val read = HashSet<String>(); var failure: String? = null
        for (shelf in GoodreadsRss.SHELVES) {
            var ok = true
            val got = ArrayList<GoodreadsRss.Stored>()
            for (page in 1..30) {
                status = tr("${GoodreadsRss.shelfLabel(shelf)} rafı okunuyor (sayfa $page)… Sayfa doğrulama isterse tamamla.", "Reading the “${GoodreadsRss.shelfLabel(shelf)}” shelf (page $page)… If the page asks for verification, complete it.", "Leyendo la estantería “${GoodreadsRss.shelfLabel(shelf)}” (página $page)… Si la página pide una verificación, complétala.")
                wv.loadUrl(GoodreadsRss.shelfPageUrl(conn.userId, shelf, page, 100))
                val html = app.goodreads.readyHtml(wv, "shelf=$shelf&per_page=100&page=$page&", 180_000)
                if (html == null) { failure = tr("${GoodreadsRss.shelfLabel(shelf)} rafı 3 dakikada yüklenmedi", "The “${GoodreadsRss.shelfLabel(shelf)}” shelf didn't load within 3 minutes", "La estantería “${GoodreadsRss.shelfLabel(shelf)}” no se cargó en 3 minutos"); ok = false; break }
                val items = try { GoodreadsRss.parseShelfHtml(html, shelf) } catch (e: GoodreadsFeedException) { failure = tr("${GoodreadsRss.shelfLabel(shelf)} rafı okunamadı: ${e.message}", "The “${GoodreadsRss.shelfLabel(shelf)}” shelf couldn't be read: ${e.message}", "No se pudo leer la estantería “${GoodreadsRss.shelfLabel(shelf)}”: ${e.message}"); ok = false; break }
                got += items
                status = tr("${GoodreadsRss.shelfLabel(shelf)} rafı: ${got.size} kitap okundu… (ekranı açık tut)", "“${GoodreadsRss.shelfLabel(shelf)}” shelf: ${plural(got.size, "book")} read… (keep the screen on)", "Estantería “${GoodreadsRss.shelfLabel(shelf)}”: ${plural(got.size, "libro", "libros")} leídos… (deja la pantalla encendida)")
                if (items.size < 20) break
                delay(1200)
            }
            if (ok) { fetched += got; read += shelf } else break
        }
        status = tr("Kaydediliyor…", "Saving…", "Guardando…")
        status = app.goodreads.applyWeb(fetched, read, failure)
        finished = true
        if (failure == null) { delay(1500); onBack() }
    }
}
