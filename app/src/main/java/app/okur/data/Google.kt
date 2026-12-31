package app.okur.data

import app.okur.engine.tr
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Google sign-in by device code and the Drive folder "Papyrio Sync" as a [Sync.Store]. */
internal class Google(private val state: JSONObject, private val save: () -> Unit) {
    class Device(val deviceCode: String, val userCode: String, val url: String, var interval: Long, val expiresAt: Long)
    class Http(val code: Int, val body: ByteArray, val headers: Map<String, String>) {
        val text get() = String(body, Charsets.UTF_8)
        fun json() = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
    }

    private val t: JSONObject get() = state.optJSONObject("google") ?: JSONObject().also { state.put("google", it) }
    val oauth get() = state.optString("oauthBase", "https://oauth2.googleapis.com")
    val api get() = state.optString("driveBase", "https://www.googleapis.com")
    val info get() = state.optString("infoBase", "https://openidconnect.googleapis.com")
    private val clientId get() = state.optString("clientId", GoogleConfig.CLIENT_ID)
    private val clientSecret get() = state.optString("clientSecret", GoogleConfig.CLIENT_SECRET)
    val ready get() = !clientId.startsWith("BURAYA")
    val signedIn get() = t.optString("refresh").isNotEmpty()
    val email get() = t.optString("email")

    fun form(vararg kv: Pair<String, String>) = kv.joinToString("&") { URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8") }

    /** Stage-by-stage trace of the sign-in (no tokens, secrets or addresses); also goes to logcat as "OkurGoogle". */
    val trace = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile var logger: (String) -> Unit = { android.util.Log.i("OkurGoogle", it) }
    private fun log(m: String) { trace.add(m); if (trace.size > 200) trace.removeAt(0); runCatching { logger(m) } }

    /**
     * One HTTP call. A new connection every time ("Connection: close"): Android keeps idle sockets in a pool and kills them
     * while the app is in the background, and the next request on such a socket fails with "Software caused connection abort".
     * Calls that can safely be repeated (GET, token endpoint, media update) are retried on I/O errors; the real HTTP status and
     * body of a refused call are always kept.
     */
    fun http(method: String, url: String, body: ByteArray? = null, headers: Map<String, String> = emptyMap(), stream: File? = null, auth: Boolean = false, accept: ((Int) -> Boolean)? = null): Http {
        var attempt = 0
        val repeatable = stream == null && (method == "GET" || method == "PATCH" || url.startsWith(oauth) || url.startsWith(info))
        while (true) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = if (method == "PATCH") "POST" else method
                if (method == "PATCH") c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
                c.connectTimeout = 20000; c.readTimeout = 60000
                c.setRequestProperty("Connection", "close")
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (auth) c.setRequestProperty("Authorization", "Bearer " + token())
                if (stream != null) {
                    c.doOutput = true; c.setFixedLengthStreamingMode(stream.length())
                    stream.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o, 64 * 1024) } }
                } else if (body != null) {
                    c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) }
                }
                val code = c.responseCode
                val data = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
                val h = HashMap<String, String>(); c.headerFields.forEach { (k, v) -> if (k != null && v.isNotEmpty()) h[k.lowercase()] = v[0] }
                if (auth && code == 401 && attempt == 0) { t.put("exp", 0L); attempt++; continue }
                if ((code == 429 || code >= 500) && attempt < 3) { Thread.sleep(800L * (++attempt)); continue }
                return Http(code, data, h)
            } catch (e: IOException) {
                if (repeatable && attempt < 3) { attempt++; log("ağ hatası (${e.javaClass.simpleName}: ${e.message}), yeniden deneniyor $attempt/3"); Thread.sleep(600L * attempt); continue }
                throw e
            } finally { c.disconnect() }
        }
    }

    // ---- sign-in ----
    /** A failure with the stage in which it happened, so the screen can say what exactly did not work. */
    class SignInError(val stage: String, message: String) : IllegalStateException("$message ($stage)")

    fun begin(): Device {
        check(ready) { tr("Google anahtarı bu sürümde tanımlı değil", "This version has no Google key", "Esta versión no tiene clave de Google") }
        log("1/8 cihaz kodu isteniyor")
        val r = try { http("POST", "$oauth/device/code", form("client_id" to clientId, "scope" to GoogleConfig.SCOPE).toByteArray(), mapOf("Content-Type" to "application/x-www-form-urlencoded")) }
        catch (e: IOException) { throw SignInError(tr("kod alma", "getting the code", "obtener el código"), tr("Google'a bağlanılamadı: ${e.message}", "Couldn't connect to Google: ${e.message}", "No se pudo conectar con Google: ${e.message}")) }
        val j = r.json()
        if (r.code != 200) throw SignInError(tr("kod alma", "getting the code", "obtener el código"), j.optString("error_description").ifEmpty { j.optString("error").ifEmpty { tr("Google kod vermedi (HTTP ${r.code})", "Google didn't issue a code (HTTP ${r.code})", "Google no dio ningún código (HTTP ${r.code})") } })
        log("2/8 cihaz kodu alındı; kullanıcı onayı bekleniyor")
        return Device(j.getString("device_code"), j.getString("user_code"), j.optString("verification_url", j.optString("verification_uri", "https://www.google.com/device")), j.optLong("interval", 5) * 1000, System.currentTimeMillis() + j.optLong("expires_in", 1800) * 1000)
    }

    /** The e-mail address once approved, null while waiting. Network errors are thrown as [IOException]; [signIn] copes with them. */
    fun poll(d: Device): String? {
        check(System.currentTimeMillis() < d.expiresAt) { tr("Kodun süresi doldu, yeniden dene", "The code expired, try again", "El código ha caducado, inténtalo de nuevo") }
        val r = http("POST", "$oauth/token", form("client_id" to clientId, "client_secret" to clientSecret, "device_code" to d.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code").toByteArray(), mapOf("Content-Type" to "application/x-www-form-urlencoded"))
        val j = r.json()
        when (val err = j.optString("error")) {
            "authorization_pending" -> return null
            "slow_down" -> { d.interval += 5000; log("Google yavaşlamayı istedi; aralık ${d.interval / 1000} sn"); return null }
            "access_denied" -> throw SignInError(tr("onay", "approval", "aprobación"), tr("Giriş reddedildi", "Sign-in was denied", "Se rechazó el inicio de sesión"))
            "expired_token" -> throw SignInError(tr("onay", "approval", "aprobación"), tr("Kodun süresi doldu, yeniden dene", "The code expired, try again", "El código ha caducado, inténtalo de nuevo"))
            "invalid_grant", "invalid_request" -> throw SignInError(tr("token isteği", "token request", "solicitud de clave"), tr("Google bu kodu artık kabul etmiyor (yanıt alınamadan kod kullanılmış olabilir); yeniden dene", "Google no longer accepts this code (it may have been used before the answer arrived); try again", "Google ya no acepta este código (puede que se usara antes de llegar la respuesta); inténtalo de nuevo"))
            "" -> {}
            else -> throw SignInError(tr("token isteği", "token request", "solicitud de clave"), j.optString("error_description").ifEmpty { err })
        }
        if (r.code != 200) throw SignInError(tr("token isteği", "token request", "solicitud de clave"), tr("Google beklenmedik yanıt verdi (HTTP ${r.code})", "Unexpected response from Google (HTTP ${r.code})", "Respuesta inesperada de Google (HTTP ${r.code})"))
        log("5/8 token yanıtı alındı")
        val refresh = j.optString("refresh_token")
        val access = j.optString("access_token")
        if (access.isEmpty()) throw SignInError(tr("token isteği", "token request", "solicitud de clave"), tr("Google erişim anahtarı vermedi", "Google didn't issue an access token", "Google no dio la clave de acceso"))
        if (refresh.isEmpty()) throw SignInError(tr("token isteği", "token request", "solicitud de clave"), tr("Google yenileme anahtarı vermedi (Google hesabı izinlerinden Papyrio'yu kaldırıp yeniden dene)", "Google didn't issue a refresh token (remove Papyrio from your Google account's permissions and try again)", "Google no dio la clave de renovación (quita Papyrio de los permisos de tu cuenta de Google e inténtalo de nuevo)"))
        t.put("refresh", refresh).put("access", access).put("exp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60000)
        log("6/8 erişim ve yenileme anahtarı kaydedildi")
        var mail = ""
        // (http() already repeats on network errors and 5xx; a missing address must not hold up the sign-in)
        val u = runCatching { http("GET", "$info/v1/userinfo", headers = mapOf("Authorization" to "Bearer $access")) }.getOrNull()
        if (u != null && u.code == 200) mail = u.json().optString("email") else log("kullanıcı bilgisi alınamadı (${u?.code ?: "ağ"})")
        t.put("email", mail)
        log("7/8 kullanıcı bilgisi " + if (mail.isEmpty()) "alınamadı (giriş yine de geçerli)" else "alındı")
        save()
        log("8/8 oturum kalıcı olarak kaydedildi")
        return email.ifEmpty { tr("Google hesabı", "Google account", "Cuenta de Google") }
    }

    /** Set from outside (the app came back to the foreground): poll right away instead of waiting out the interval. */
    @Volatile var nudge = false

    /**
     * Whole sign-in: show the code, then poll until the person has approved. A dropped connection (the browser takes the
     * foreground and Android cuts the sockets of the app) is only a reason to try again, never to give up.
     */
    fun signIn(onCode: (String, String) -> Unit, active: () -> Boolean = { true }, sleep: (Long) -> Unit = { ms -> Thread.sleep(ms) }, now: () -> Long = { System.currentTimeMillis() }): String {
        val d = begin()
        onCode(d.userCode, d.url)
        var failures = 0
        while (true) {
            var waited = 0L
            val wait = d.interval
            while (waited < wait && !nudge) { if (!active()) throw java.util.concurrent.CancellationException("iptal"); val step = minOf(250L, wait - waited); sleep(step); waited += step }
            nudge = false
            if (!active()) throw java.util.concurrent.CancellationException("iptal")
            if (now() >= d.expiresAt) throw SignInError(tr("onay", "approval", "aprobación"), tr("Kodun süresi doldu, yeniden dene", "The code expired, try again", "El código ha caducado, inténtalo de nuevo"))
            log("3/8 token isteği gönderiliyor")
            try {
                val mail = poll(d)
                failures = 0
                if (mail != null) return mail
                log("4/8 onay henüz yok")
            } catch (e: IOException) {
                failures++
                log("token isteği ağ hatası ($failures): ${e.javaClass.simpleName}: ${e.message}")
                if (failures >= 60) throw SignInError(tr("token isteği", "token request", "solicitud de clave"), tr("İnternet bağlantısı kurulamadı: ${e.message}", "No internet connection: ${e.message}", "Sin conexión a internet: ${e.message}"))
            }
        }
    }

    fun signOut() { state.put("google", JSONObject()); save() }

    fun token(): String {
        check(signedIn) { tr("Google hesabıyla giriş yapılmamış", "Not signed in with Google", "No has iniciado sesión con Google") }
        if (t.optString("access").isNotEmpty() && System.currentTimeMillis() < t.optLong("exp")) return t.getString("access")
        val r = http("POST", "$oauth/token", form("client_id" to clientId, "client_secret" to clientSecret, "refresh_token" to t.getString("refresh"), "grant_type" to "refresh_token").toByteArray(), mapOf("Content-Type" to "application/x-www-form-urlencoded"))
        val j = r.json()
        if (r.code != 200) {
            if (j.optString("error") == "invalid_grant") { signOut(); error(tr("Google oturumu sona erdi; Ayarlar’dan yeniden giriş yap", "Your Google session ended; sign in again in Settings", "Tu sesión de Google ha caducado; vuelve a iniciarla en Ajustes")) }
            error(j.optString("error_description").ifEmpty { j.optString("error").ifEmpty { tr("Google belirteci yenilenemedi", "The Google token couldn't be renewed", "No se pudo renovar la clave de Google") } })
        }
        t.put("access", j.getString("access_token")).put("exp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60000)
        save()
        return t.getString("access")
    }
}

/** devices/<n> is the Drive file "devices__<n>", books/<n> is "books__<n>". */
internal class DriveStore(private val g: Google, private val cache: File) : Sync.Store {
    private class DFile(val id: String, val name: String, val size: Long)
    private var files: LinkedHashMap<String, DFile>? = null
    private val names = HashMap<String, String>()
    private var folder: String? = null

    /** The "Papyrio Sync" folder in My Drive (with the drive.file scope the app only sees files it created itself). */
    private fun folderId(): String = folder ?: run {
        val q = g.form("pageSize" to "10", "orderBy" to "createdTime", "fields" to "files(id,name)", "q" to "mimeType='application/vnd.google-apps.folder' and (name='Papyrio Sync' or name='Okur Sync') and trashed=false")
        val r = g.http("GET", "${g.api}/drive/v3/files?$q", auth = true)
        check(r.code == 200) { "Drive ${r.code}: " + r.json().optJSONObject("error")?.optString("message").orEmpty() }
        val a = r.json().optJSONArray("files")
        val found = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }
        val old = found.firstOrNull()?.getString("id")
        val id = found.firstOrNull { it.optString("name") == "Papyrio Sync" }?.getString("id") ?: if (old != null) {
            // the folder of versions before 1.19: renamed, so that everything in it stays
            val c = g.http("PATCH", "${g.api}/drive/v3/files/$old?fields=id", JSONObject().put("name", "Papyrio Sync").toString().toByteArray(), mapOf("Content-Type" to "application/json"), auth = true)
            check(c.code in 200..299) { "Drive ${c.code}: " + c.json().optJSONObject("error")?.optString("message").orEmpty() }
            old
        } else {
            val c = g.http("POST", "${g.api}/drive/v3/files?fields=id", JSONObject().put("name", "Papyrio Sync").put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray(), mapOf("Content-Type" to "application/json"), auth = true)
            check(c.code in 200..299) { tr("Drive ${c.code} (klasör oluşturma)", "Drive ${c.code} (creating folder)", "Drive ${c.code} (crear carpeta)") }
            c.json().getString("id")
        }
        folder = id; id
    }

    private fun all(): LinkedHashMap<String, DFile> = files ?: run {
        val out = LinkedHashMap<String, DFile>()
        var page = ""
        val fid = folderId()
        do {
            val q = g.form("pageSize" to "1000", "fields" to "nextPageToken,files(id,name,size)", "q" to "'$fid' in parents and trashed=false") + if (page.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(page, "UTF-8")
            val r = g.http("GET", "${g.api}/drive/v3/files?$q", auth = true)
            check(r.code == 200) { "Drive ${r.code}: " + r.json().optJSONObject("error")?.optString("message").orEmpty() }
            val j = r.json(); val a = j.optJSONArray("files")
            if (a != null) for (i in 0 until a.length()) { val f = a.getJSONObject(i); out.putIfAbsent(f.getString("name"), DFile(f.getString("id"), f.getString("name"), f.optString("size", "0").toLongOrNull() ?: 0)) }
            page = j.optString("nextPageToken")
        } while (page.isNotEmpty())
        files = out; out
    }
    private fun ok(r: Google.Http, what: String) { check(r.code in 200..299) { "Drive ${r.code} ($what)" } }

    override fun rootId() = "root"
    override fun dir(parent: String, name: String) = "dir:$name"
    override fun list(parent: String): List<Sync.Entry> {
        val prefix = parent.removePrefix("dir:") + "__"
        return all().values.filter { it.name.startsWith(prefix) }.map { f -> names[f.id] = f.name.removePrefix(prefix); Sync.Entry(f.id, f.name.removePrefix(prefix), false, f.size) }
    }
    override fun read(id: String): ByteArray? = g.http("GET", "${g.api}/drive/v3/files/$id?alt=media", auth = true).takeIf { it.code == 200 }?.body
    override fun uri(id: String): Uri {
        val r = g.http("GET", "${g.api}/drive/v3/files/$id?alt=media", auth = true)
        ok(r, tr("indirme", "download", "descarga"))
        val dir = File(cache, "drive-dl").also { it.mkdirs() }
        val f = File(dir, names[id] ?: id)
        f.writeBytes(r.body)
        return Uri.fromFile(f)
    }
    override fun write(parent: String, existing: Sync.Entry?, name: String, mime: String, bytes: ByteArray) {
        if (existing != null) {
            ok(g.http("PATCH", "${g.api}/upload/drive/v3/files/${existing.id}?uploadType=media", bytes, mapOf("Content-Type" to mime), auth = true), tr("güncelleme", "update", "actualización"))
            return
        }
        val full = parent.removePrefix("dir:") + "__" + name
        val boundary = "okur" + System.currentTimeMillis()
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + JSONObject().put("name", full).put("parents", org.json.JSONArray().put(folderId())) + "\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n"
        val body = head.toByteArray(Charsets.UTF_8) + bytes + "\r\n--$boundary--".toByteArray()
        ok(g.http("POST", "${g.api}/upload/drive/v3/files?uploadType=multipart&fields=id,name", body, mapOf("Content-Type" to "multipart/related; boundary=$boundary"), auth = true), tr("yükleme", "upload", "subida"))
    }
    override fun copyIn(parent: String, name: String, mime: String, src: File) {
        val full = parent.removePrefix("dir:") + "__" + name
        val init = g.http("POST", "${g.api}/upload/drive/v3/files?uploadType=resumable&fields=id,name", JSONObject().put("name", full).put("parents", org.json.JSONArray().put(folderId())).toString().toByteArray(),
            mapOf("Content-Type" to "application/json; charset=UTF-8", "X-Upload-Content-Type" to mime), auth = true)
        ok(init, tr("yükleme başlat", "start upload", "iniciar subida"))
        val session = init.headers["location"] ?: error(tr("Drive yükleme adresi vermedi", "Drive didn't provide an upload address", "Drive no dio una dirección de subida"))
        ok(g.http("PUT", session, headers = mapOf("Content-Type" to mime), stream = src), tr("yükleme", "upload", "subida"))
    }
}
