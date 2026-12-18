package app.okur.ui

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
        Text("Hesap ve Senkronizasyon", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 8.dp))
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
                Text("Hesabınla giriş yap; kitapların Goodreads ekranına gelir. Giriş Goodreads'in kendi sayfasında yapılır, şifreni Papyrio görmez. Kitaplar Papyrio kitaplığına kopyalanmaz.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onGoodreads, Modifier.fillMaxWidth().testTag("grLogin")) { Text("Goodreads'e giriş yap") }
            } else {
                Text("Bağlı hesap: ${conn.profileUrl.removePrefix("https://")}", style = MaterialTheme.typography.bodyMedium)
                if (conn.lastAt > 0) Text("Son senkronizasyon: ${formatDate(conn.lastAt)}", style = MaterialTheme.typography.bodySmall)
                if (conn.message.isNotBlank()) Text("Son sonuç: ${conn.message}" + if (conn.status == "ok" || conn.status == "partial") " (${conn.changed} kitap değişti)" else "", style = MaterialTheme.typography.bodySmall,
                    color = if (conn.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onGoodreads, Modifier.fillMaxWidth().testTag("grSyncNow")) { Text("Şimdi senkronize et") }
                TextButton({ scope.launch { app.goodreads.disconnect() } }) { Text("Goodreads'ten çıkış yap") }
            }
        }
    }
}
