package app.okur.ui

import app.okur.engine.uiLocale
import app.okur.engine.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.okur.OkurApp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Sync with the Mac app (and any other device), through the Google account or a shared folder: see data/Sync.kt. */
@Composable
fun SyncControls(app: OkurApp) {
    val context = LocalContext.current
    val info by app.sync.info.collectAsState()
    var name by remember(info.deviceName) { mutableStateOf(info.deviceName) }
    val login by app.sync.login.collectAsState()
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { app.sync.nudgeGoogleLogin(); onPauseOrDispose { } }
    val google = info.folder.startsWith("google:")
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            app.sync.setFolder(uri)
            app.scope.launch { runCatching { app.sync.run() }.onFailure { Toast.makeText(context, it.message ?: tr("Eşitleme olmadı", "Sync failed"), Toast.LENGTH_LONG).show() } }
        }
    }
    fun signIn() = app.sync.startGoogleLogin { e -> if (e != null) Toast.makeText(context, tr("Giriş yapıldı, ama eşitleme olmadı: ", "Signed in, but the sync failed: ") + (e.message ?: ""), Toast.LENGTH_LONG).show() }

    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Google hesabı · cihazlar arası eşitleme", "Google account · sync between devices"), style = MaterialTheme.typography.titleMedium)
        Text(
            tr("Okuma konumu, durum, yer imi, not, vurgu (PDF dahil), koleksiyon, tema ve okuma süreleri Mac'le eşitlenir. İki cihazda da aynı yöntemi seç.", "Reading position, status, bookmarks, notes, highlights (PDFs too), collections, theme and reading times are synced with your other devices. Choose the same method on each one."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (info.folder.isEmpty()) {
            if (login.code.isNotEmpty()) {
                val c = login.code to login.url
                Text(tr("Tarayıcıda açılan sayfaya şu kodu yaz ve Google hesabını seç:", "Enter this code on the page that opens in the browser and choose your Google account:"), style = MaterialTheme.typography.bodyMedium)
                Text(c.first, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 4.sp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(tr("Google kodu", "Google code"), c.first))
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.second)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text(tr("Kodu kopyala, sayfayı aç", "Copy the code and open the page")) }
                    OutlinedButton({ app.sync.cancelGoogleLogin() }) { Text(tr("Vazgeç", "Cancel")) }
                }
                Text(tr("Onaylayıp uygulamaya dönünce burası kendiliğinden bağlanır.", "Once you approve and come back to the app, it connects by itself."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({ signIn() }, enabled = app.sync.googleReady && !login.busy) { Text(if (login.busy) tr("Kod alınıyor…", "Getting a code…") else tr("Google ile giriş", "Sign in with Google")) }
                    OutlinedButton({ pick.launch(null) }) { Text(tr("Ortak klasör seç", "Choose a shared folder")) }
                }
                if (!app.sync.googleReady) Text(tr("Bu sürümde Google anahtarı tanımlı değil; ortak klasörü kullan.", "This version has no Google key; use a shared folder."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Text(tr("Google: veriler Drive'ında \"Papyrio Sync\" klasöründe durur; uygulama yalnızca kendi oluşturduğu dosyalara erişir. Ortak klasör: Syncthing, iCloud Drive gibi bir araç taşır; internet kullanılmaz.", "Google: your data stays in the \"Papyrio Sync\" folder of your Drive; the app can only reach files it created itself. Shared folder: a tool such as Syncthing moves the files; the app itself doesn't use the internet."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (login.error.isNotEmpty()) Text(login.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        } else {
            val shown = if (google) info.folder.removePrefix("google:") else runCatching { Uri.parse(info.folder).lastPathSegment?.substringAfter(':')?.ifEmpty { null } }.getOrNull()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (google) "Google: $shown" else tr("Klasör: $shown", "Folder: $shown"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (!google) OutlinedButton({ pick.launch(null) }) { Text(tr("Değiştir", "Change")) }
                OutlinedButton({ if (google) app.sync.googleSignOut() else app.sync.clearFolder() }) { Text(if (google) tr("Çıkış yap", "Sign out") else tr("Bağlantıyı kaldır", "Disconnect")) }
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Bu cihazın adı", "This device's name")) }, singleLine = true, keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { app.sync.setDeviceName(name) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Kitap dosyalarını da eşitle", "Sync book files too"), Modifier.weight(1f)); Switch(info.files, { app.sync.setFiles(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ app.sync.setDeviceName(name); app.scope.launch { runCatching { app.sync.run() }.onFailure { Toast.makeText(context, it.message ?: tr("Eşitleme olmadı", "Sync failed"), Toast.LENGTH_LONG).show() } } }, enabled = !info.running) {
                    Text(if (info.running) tr("Eşitleniyor…", "Syncing…") else tr("Şimdi eşitle", "Sync now"))
                }
                if (info.last > 0) Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, uiLocale).format(Date(info.last)), style = MaterialTheme.typography.bodySmall)
            }
            if (info.result.isNotEmpty()) Text(info.result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
