package app.okur.ui

import app.okur.engine.tr
import app.okur.engine.plural
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.okur.OkurApp
import app.okur.data.GoodreadsConnection
import kotlinx.coroutines.launch

/** "Hesap ve Senkronizasyon": two independent systems, each with its own status, so one failing never shows the other as failed. */
@Composable
fun AccountSync(app: OkurApp, onGoodreads: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Hesap ve Senkronizasyon", "Account and sync", "Cuenta y sincronización"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 8.dp))
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 8.dp).testTag("googleCard")) { SyncControls(app) }
        }
        GoodreadsCard(app, onGoodreads)
    }
}

@Composable
private fun GoodreadsCard(app: OkurApp, onGoodreads: () -> Unit) {
    val conn by remember { app.prefs.goodreads }.collectAsState(initial = GoodreadsConnection(""))
    val scope = rememberCoroutineScope()
    val signedIn = conn.userId.isNotEmpty()
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp).testTag("goodreadsCard"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Goodreads", style = MaterialTheme.typography.titleMedium)
            if (!signedIn) {
                Text(tr("Hesabınla giriş yap; kitapların Goodreads ekranına gelir. Giriş Goodreads'in kendi sayfasında yapılır, şifreni Papyrio görmez. Kitaplar Papyrio kitaplığına kopyalanmaz.", "Sign in and your books appear on the Goodreads screen. You sign in on Goodreads' own page, so Papyrio never sees your password. The books aren't copied into your Papyrio library.", "Inicia sesión y tus libros aparecerán en la pantalla de Goodreads. Inicias sesión en la propia página de Goodreads, así que Papyrio nunca ve tu contraseña. Los libros no se copian a tu biblioteca de Papyrio."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onGoodreads, Modifier.fillMaxWidth().testTag("grLogin")) { Text(tr("Goodreads'e giriş yap", "Sign in to Goodreads", "Iniciar sesión en Goodreads")) }
            } else {
                Text(tr("Bağlı hesap: ${conn.profileUrl.removePrefix("https://")}", "Connected account: ${conn.profileUrl.removePrefix("https://")}", "Cuenta conectada: ${conn.profileUrl.removePrefix("https://")}"), style = MaterialTheme.typography.bodyMedium)
                if (conn.lastAt > 0) Text(tr("Son senkronizasyon: ${formatDate(conn.lastAt)}", "Last sync: ${formatDate(conn.lastAt)}", "Última sincronización: ${formatDate(conn.lastAt)}"), style = MaterialTheme.typography.bodySmall)
                if (conn.message.isNotBlank()) Text(tr("Son sonuç: ${conn.message}", "Last result: ${conn.message}", "Último resultado: ${conn.message}") + if (conn.status == "ok" || conn.status == "partial") tr(" (${conn.changed} kitap değişti)", " (${plural(conn.changed, "book")} changed)", " (cambios: ${plural(conn.changed, "libro", "libros")})") else "", style = MaterialTheme.typography.bodySmall,
                    color = if (conn.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onGoodreads, Modifier.fillMaxWidth().testTag("grSyncNow")) { Text(tr("Şimdi senkronize et", "Sync now", "Sincronizar ahora")) }
                TextButton({ scope.launch { app.goodreads.disconnect() } }) { Text(tr("Goodreads'ten çıkış yap", "Sign out of Goodreads", "Cerrar sesión en Goodreads")) }
            }
        }
    }
}
