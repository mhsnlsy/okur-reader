package app.okur

import app.okur.engine.tr
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.lifecycleScope
import app.okur.data.AppSettings
import app.okur.data.UiTheme
import app.okur.reader.ReaderScreen
import app.okur.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Lets the open reader take the volume keys. */
object KeyRouter {
    /** true = volume down (next page). Returns whether the key was used. */
    var volume: ((Boolean) -> Boolean)? = null
}

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Uri?>(null)

    val app get() = application as OkurApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming.value = viewUri(intent)
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = viewUri(intent)
    }

    private fun viewUri(i: Intent?) = if (i?.action == Intent.ACTION_VIEW) i.data else null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = KeyRouter.volume
        val code = event.keyCode
        if (handler != null && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            // consume both down and up so the volume panel never appears
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (handler(code == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
            } else return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Composable
    private fun Root() {
        val settings by app.prefs.app.collectAsState(initial = null)
        val current: AppSettings = settings ?: return
        val dark = when (current.uiTheme) { UiTheme.SYSTEM -> isSystemInDarkTheme(); UiTheme.DARK -> true; UiTheme.LIGHT -> false }
        var stack by rememberSaveable { mutableStateOf(listOf("library")) }
        fun open(route: String) { stack = stack + route }
        fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

        LaunchedEffect(Unit) {
            if (savedOnce) return@LaunchedEffect
            savedOnce = true
            if (current.openLastBook && incoming.value == null && stack.size == 1) {
                app.db.dao().lastOpened()?.takeIf { it.lastOpenedAt > 0 }?.let { open("reader/${it.id}") }
            }
        }
        LaunchedEffect(stack.size) { app.sync.auto() }
        val uri = incoming.value
        LaunchedEffect(uri) {
            uri ?: return@LaunchedEffect
            incoming.value = null
            lifecycleScope.launch {
                val r = app.library.import(listOf(uri))
                val id = r.added.firstOrNull() ?: r.duplicates.firstOrNull()
                if (id != null) stack = listOf("library", "reader/$id")
                else Toast.makeText(this@MainActivity, r.errors.firstOrNull() ?: tr("Açılamadı", "Couldn't open", "No se pudo abrir"), Toast.LENGTH_LONG).show()
            }
        }

        CompositionLocalProvider(LocalWarmTint provides rememberWarmTint(current)) { OkurTheme(dark) {
            NightLight()
            BackHandler(enabled = stack.size > 1) { back() }
            val route = stack.last()
            val name = route.substringBefore('/')
            val id = route.substringAfter('/', "0").toLongOrNull() ?: 0L
            key(route) {
                when (name) {
                    "detail" -> BookDetailScreen(app, id, onBack = ::back, onRead = { open("reader/$id") })
                    "reader" -> ReaderScreen(app, id, onBack = ::back, onDetails = { open("detail/$id") })
                    "stats" -> StatsScreen(app, onBack = ::back)
                    "settings" -> GlobalSettingsScreen(app, onBack = ::back)
                    "goodreads" -> GoodreadsScreen(app, onBack = ::back, onWeb = { open("goodreadsweb") })
                    "goodreadsweb" -> GoodreadsWebScreen(app, onBack = ::back)
                    "words" -> WordsScreen(app, onBack = ::back)
                    "vocab" -> VocabScreen(app, onBack = ::back)
                    else -> LibraryScreen(app, current, onOpen = { open("reader/$it") }, onDetails = { open("detail/$it") },
                        onStats = { open("stats") }, onSettings = { open("settings") }, onGoodreads = { lifecycleScope.launch { open(if (app.prefs.goodreads.first().userId.isEmpty()) "goodreadsweb" else "goodreads") } },
                        onGoodreadsLogin = { open("goodreadsweb") }, onVocab = { open("vocab") }, onWords = { open("words") })
                }
            }
        } }
    }

    override fun onStart() { super.onStart(); app.sync.auto() }
    override fun onStop() { super.onStop(); app.sync.auto(force = true) }

    private var savedOnce = false
}
