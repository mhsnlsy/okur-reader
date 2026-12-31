package app.okur.data

import app.okur.engine.tr
import app.okur.engine.plural
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import app.okur.OkurApp
import app.okur.engine.ReadingConfig
import app.okur.engine.readingConfig
import app.okur.engine.toJson
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import app.okur.reader.PdfText
import java.util.UUID

/**
 * Keeps this phone and the Mac app in step through a folder that a sync tool (Syncthing, Google Drive, ...) shares.
 * The app itself has no network access. Every device writes only its own file `devices/<id>.json` and reads the files
 * of the others, so the sync tool never sees two writers for one file. The format and the merge rules are the same as
 * in the Mac app (desktop/src/main/sync.js):
 *   position, reading status, look : the newest change wins
 *   bookmarks, notes               : union by id (createdAt + hash of the location); deletions are kept as tombstones
 *   places of the map              : a finished search is shared; of the reader's changes the newest wins
 *   books                          : a removal wins over an older add; book files live in `books/<sha1>.<ext>`
 * Deletions are noticed by comparing with what the previous run saw, so no other code has to report them.
 */
class Sync(private val app: OkurApp) {
    data class Info(val folder: String = "", val files: Boolean = true, val deviceName: String = "", val last: Long = 0, val result: String = "", val running: Boolean = false)

    private val dao get() = app.db.dao()
    private val stateFile = File(app.filesDir, "sync-state.json")
    private val mutex = Mutex()
    private var st: JSONObject = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
    private val _info = MutableStateFlow(readInfo())
    val info: StateFlow<Info> get() = _info
    private var lastAuto = 0L

    private fun readInfo() = Info(st.optString("folder"), st.optBoolean("files", true), st.optString("deviceName", Build.MODEL ?: tr("Telefon", "Phone", "Teléfono")), st.optLong("last"), st.optString("result"), false)
    private fun save() { runCatching { stateFile.writeText(st.toString()) }; _info.value = readInfo().copy(running = _info.value.running) }

    internal val google = Google(st, ::save)
    /** State of a running Google sign-in, kept here (not in the screen) so it survives the browser trip and a recreated activity. */
    data class Login(val code: String = "", val url: String = "", val error: String = "", val busy: Boolean = false)
    private val _login = MutableStateFlow(Login())
    val login: StateFlow<Login> get() = _login
    private var loginJob: Job? = null

    /** Signs in to Google (device code): [onCode] shows the code, then it waits until the person has approved. */
    suspend fun googleSignIn(onCode: (String, String) -> Unit): String = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        val email = google.signIn(onCode, active = { job?.isActive != false })
        st.put("folder", "google:$email"); save()
        email
    }

    /** Starts the sign-in in the app scope; progress and errors are in [login]. The account stays connected even when the first sync fails. */
    fun startGoogleLogin(onSynced: (Throwable?) -> Unit = {}) {
        loginJob?.cancel()
        _login.value = Login(busy = true)
        loginJob = app.scope.launch {
            try {
                googleSignIn { c, u -> _login.value = Login(c, u, busy = true) }
                _login.value = Login()
                onSynced(runCatching { run() }.exceptionOrNull())
            } catch (e: CancellationException) {
                _login.value = Login(); throw e
            } catch (e: Throwable) {
                _login.value = Login(error = e.message ?: tr("Giriş olmadı", "Sign-in failed", "No se pudo iniciar sesión"))
            }
        }
    }
    fun cancelGoogleLogin() { loginJob?.cancel(); _login.value = Login() }
    /** The app is in the foreground again: ask Google right away instead of waiting out the polling interval. */
    fun nudgeGoogleLogin() { if (_login.value.busy) google.nudge = true }
    /** Tests: point Google sign-in and Drive at a local server. */
    fun debugGoogle(base: String) { st.put("oauthBase", base).put("driveBase", base).put("infoBase", base).put("clientId", "test.apps.googleusercontent.com").put("clientSecret", "s"); save() }
    fun googleSignOut() { google.signOut(); st.put("folder", ""); save() }
    val googleReady get() = google.ready
    fun setFolder(uri: Uri) { st.put("folder", uri.toString()); save() }
    fun clearFolder() { st.put("folder", ""); save() }
    fun setFiles(on: Boolean) { st.put("files", on); save() }
    fun setDeviceName(name: String) { if (name.isNotBlank()) { st.put("deviceName", name.trim()); save() } }
    val configured get() = st.optString("folder").isNotEmpty()

    /** Runs in the background when the app opens or a book is closed; stays quiet when nothing is set up. */
    fun auto(force: Boolean = false) {
        if (!configured) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAuto < 15_000) return
        lastAuto = now
        app.scope.launch { runCatching { run() } }
    }

    suspend fun run(): String = mutex.withLock {
        _info.value = _info.value.copy(running = true)
        try {
            val text = withContext(Dispatchers.IO) { doRun() }
            st.put("result", text); st.put("last", System.currentTimeMillis()); save()
            text
        } catch (e: Throwable) {
            val m = tr("Eşitleme olmadı: ${e.message ?: e.javaClass.simpleName}", "Sync failed: ${e.message ?: e.javaClass.simpleName}", "No se pudo sincronizar: ${e.message ?: e.javaClass.simpleName}")
            st.put("result", m); save()
            throw e
        } finally {
            _info.value = _info.value.copy(running = false)
        }
    }

    // ---------------------------------------------------------------- helpers
    private fun JSONObject.o(k: String): JSONObject = optJSONObject(k) ?: JSONObject().also { put(k, it) }
    private fun JSONObject.keyList(): List<String> = keys().asSequence().toList()
    private fun fnv(s: String): String {
        var h = 0x811c9dc5L
        for (c in s) { h = h xor c.code.toLong(); h = (h * 0x01000193L) and 0xFFFFFFFFL }
        return "%08x".format(h)
    }
    /** Page-relative rectangles of an older PDF highlight ("page:start:end"), so other devices can draw it. */
    private fun legacyRects(t: PdfText, location: String): String? {
        val p = location.split(':').mapNotNull { it.toIntOrNull() }
        if (p.size != 3 || p[1] < 0) return null
        val size = t.size(p[0]) ?: return null
        val r = t.page(p[0]).rects(p[1], p[2])
        if (r.isEmpty()) return null
        fun f(v: Float) = "%.4f".format(java.util.Locale.US, v.coerceIn(0f, 1f))
        return r.joinToString(";") { "${f(it.left / size.first)},${f(it.top / size.second)},${f(it.right / size.first)},${f(it.bottom / size.second)}" }
    }
    private val Book.placeAt get() = if (movedAt > 0) movedAt else lastOpenedAt
    private fun itemId(created: Long, location: String) = "$created-${fnv(location)}"
    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    internal class Entry(val id: String, val name: String, val dir: Boolean, val size: Long)

    /** Where the shared files live: a folder picked with the system file picker, or (tests) a plain directory. */
    internal interface Store {
        fun uri(id: String): Uri
        fun rootId(): String
        fun list(parent: String): List<Entry>
        fun dir(parent: String, name: String): String
        fun read(id: String): ByteArray?
        fun write(parent: String, existing: Entry?, name: String, mime: String, bytes: ByteArray)
        fun copyIn(parent: String, name: String, mime: String, src: File)
    }

    internal class FileStore(private val base: File) : Store {
        override fun uri(id: String): Uri = Uri.fromFile(File(id))
        override fun rootId(): String = base.absolutePath
        override fun list(parent: String) = (File(parent).listFiles() ?: emptyArray()).map { Entry(it.absolutePath, it.name, it.isDirectory, it.length()) }
        override fun dir(parent: String, name: String): String = File(parent, name).also { it.mkdirs() }.absolutePath
        override fun read(id: String): ByteArray? = runCatching { File(id).readBytes() }.getOrNull()
        override fun write(parent: String, existing: Entry?, name: String, mime: String, bytes: ByteArray) { File(existing?.id ?: File(parent, name).absolutePath).writeBytes(bytes) }
        override fun copyIn(parent: String, name: String, mime: String, src: File) { src.copyTo(File(parent, name), overwrite = true) }
    }

    internal class SafStore(val ctx: Context, val tree: Uri) : Store {
        override fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        override fun rootId(): String = DocumentsContract.getTreeDocumentId(tree)
        override fun list(parent: String): List<Entry> {
            val out = ArrayList<Entry>()
            val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
            ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), cols, null, null, null)?.use { c ->
                while (c.moveToNext()) out += Entry(c.getString(0), c.getString(1).orEmpty(), c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, if (c.isNull(3)) 0 else c.getLong(3))
            }
            return out
        }
        override fun dir(parent: String, name: String): String {
            list(parent).firstOrNull { it.dir && it.name == name }?.let { return it.id }
            val u = DocumentsContract.createDocument(ctx.contentResolver, uri(parent), DocumentsContract.Document.MIME_TYPE_DIR, name) ?: error(tr("Klasör oluşturulamadı: $name", "Couldn't create folder: $name", "No se pudo crear la carpeta: $name"))
            return DocumentsContract.getDocumentId(u)
        }
        override fun read(id: String): ByteArray? = runCatching { ctx.contentResolver.openInputStream(uri(id))?.use { it.readBytes() } }.getOrNull()
        override fun write(parent: String, existing: Entry?, name: String, mime: String, bytes: ByteArray) {
            val target = existing?.let { uri(it.id) } ?: DocumentsContract.createDocument(ctx.contentResolver, uri(parent), mime, name) ?: error(tr("Dosya oluşturulamadı: $name", "Couldn't create file: $name", "No se pudo crear el archivo: $name"))
            ctx.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) } ?: error(tr("Dosya yazılamadı: $name", "Couldn't write file: $name", "No se pudo escribir el archivo: $name"))
        }
        override fun copyIn(parent: String, name: String, mime: String, src: File) {
            val target = DocumentsContract.createDocument(ctx.contentResolver, uri(parent), mime, name) ?: error(tr("Dosya oluşturulamadı: $name", "Couldn't create file: $name", "No se pudo crear el archivo: $name"))
            ctx.contentResolver.openOutputStream(target, "wt")?.use { out -> src.inputStream().use { it.copyTo(out, 64 * 1024) } }
        }
    }

    private fun mimeOf(ext: String) = when (ext) {
        "epub" -> "application/epub+zip"; "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; "doc" -> "application/msword"
        "rtf" -> "application/rtf"; "txt" -> "text/plain"; "html" -> "text/html"
        else -> "application/octet-stream"
    }

    // ---------------------------------------------------------------- the run
    private suspend fun doRun(): String {
        val folder = st.optString("folder")
        require(folder.isNotEmpty()) { tr("Eşitleme klasörü seçilmemiş", "No sync folder chosen", "No se ha elegido la carpeta de sincronización") }
        val tree: Store = when {
            folder.startsWith("google:") -> { check(google.signedIn) { tr("Google hesabıyla giriş yapılmamış", "Not signed in with Google", "No has iniciado sesión con Google") }; DriveStore(google, app.cacheDir) }
            folder.startsWith("file:") -> FileStore(File(Uri.parse(folder).path!!))
            else -> SafStore(app, Uri.parse(folder))
        }
        val root = tree.rootId()
        val devId = st.optString("deviceId").ifEmpty { "android-" + UUID.randomUUID().toString().take(8) }.also { st.put("deviceId", it) }
        val devName = st.optString("deviceName").ifEmpty { Build.MODEL ?: tr("Telefon", "Phone", "Teléfono") }
        val now = System.currentTimeMillis()
        val devDirId = tree.dir(root, "devices")
        val bookDirId = tree.dir(root, "books")
        val tomb = st.o("tomb"); val tBooks = tomb.o("books"); val tMarks = tomb.o("bookmarks"); val tHl = tomb.o("highlights"); val tShelves = tomb.o("shelves")
        val base = st.o("base"); val bStatus = base.o("status"); val bShelves = base.o("shelves")
        val snap = st.o("snap")

        // ---- 1. deletions made on this phone since the last run ----
        var books = dao.books().first()
        val sBooks = snap.optJSONArray("books")
        val have = books.map { it.fingerprint }.toSet()
        if (sBooks != null) for (i in 0 until sBooks.length()) { val fp = sBooks.getString(i); if (fp !in have && !tBooks.has(fp)) tBooks.put(fp, now) }
        for (b in books) { if (tBooks.has(b.fingerprint) && b.addedAt > tBooks.getLong(b.fingerprint)) tBooks.remove(b.fingerprint) }
        val sMarks = snap.o("bookmarks"); val sHl = snap.o("highlights"); val hmod = st.o("hmod")
        for (b in books) {
            val fp = b.fingerprint
            val ids = dao.bookmarks(b.id).first().map { itemId(it.createdAt, it.location) }.toSet()
            sMarks.optJSONArray(fp)?.let { a -> for (i in 0 until a.length()) { val id = a.getString(i); if (id !in ids) tMarks.o(fp).put(id, now) } }
            val hs = dao.highlights(b.id).first()
            val prev = sHl.optJSONObject(fp)
            val cur = hs.associateBy { itemId(it.createdAt, it.location) }
            prev?.keys()?.forEach { id -> if (id !in cur) tHl.o(fp).put(id, now) }
            for ((id, h) in cur) {
                val sig = h.color + "|" + h.note
                val old = prev?.optString(id, null)
                if (old == null) { if (!hmod.o(fp).has(id)) hmod.o(fp).put(id, h.createdAt) }
                else if (old != sig) hmod.o(fp).put(id, now)
            }
        }
        val shelves0 = dao.shelves().first()
        snap.optJSONArray("shelves")?.let { a -> for (i in 0 until a.length()) { val n = a.getString(i); if (shelves0.none { it.name == n } && !tShelves.has(n)) tShelves.put(n, now) } }

        // ---- 2. read the other devices ----
        val others = ArrayList<JSONObject>()
        for (e in tree.list(devDirId)) {
            if (e.dir || !e.name.endsWith(".json") || e.name == "$devId.json") continue
            val j = tree.read(e.id)?.let { runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull() } ?: continue
            if (j.optInt("version") in 1..1 && j.has("books")) others += j
        }
        var newBooks = 0; var positions = 0; var notes = 0; var removed = 0; var corrections = 0
        val bookFiles = tree.list(bookDirId).associateBy { it.name }

        // ---- 3. books: removals and new ones ----
        val remote = HashMap<String, MutableList<JSONObject>>()
        for (o in others) { val b = o.getJSONObject("books"); for (fp in b.keyList()) remote.getOrPut(fp) { ArrayList() } += b.getJSONObject(fp) }
        for ((fp, list) in remote) {
            val removedAt = list.maxOf { it.optLong("removed") }
            val live = list.filter { it.optLong("removed") == 0L }
            val local = books.firstOrNull { it.fingerprint == fp }
            val addedAt = live.maxOfOrNull { it.optLong("added") } ?: 0L
            if (local != null) {
                if (removedAt > local.addedAt) { app.library.remove(local, false); removed++ }
            } else if (live.isNotEmpty() && removedAt <= addedAt && !(tBooks.has(fp) && tBooks.getLong(fp) >= addedAt)) {
                val e = live[0]
                val entry = bookFiles["$fp.${e.optString("type").lowercase()}"]
                if (entry != null) {
                    val r = app.library.import(listOf(tree.uri(entry.id)))
                    if (r.added.isNotEmpty()) newBooks++
                }
            }
        }
        books = dao.books().first()

        // ---- 4. position, status, bookmarks, notes ----
        for (b in books) {
            val fp = b.fingerprint
            val list = (remote[fp] ?: continue).filter { it.optLong("removed") == 0L }
            if (list.isEmpty()) continue
            val best = list.maxBy { it.optLong("posAt") }
            if (best.optLong("posAt") > b.placeAt && best.optString("location").isNotEmpty() && best.optString("location") != b.location) {
                dao.savePosition(b.id, best.getString("location"), best.optDouble("progress", 0.0).toFloat(), best.optInt("page"), best.optInt("pages", b.totalPages), best.getLong("posAt"), b.readingStatus)
                positions++
            }
            // status
            val bs = bStatus.optJSONObject(fp) ?: JSONObject().put("status", b.readingStatus.name).put("at", 0L).also { bStatus.put(fp, it) }
            if (bs.getString("status") != b.readingStatus.name) { bs.put("status", b.readingStatus.name); bs.put("at", now) }
            val bestStatus = list.maxBy { it.optLong("statusAt") }
            val rs = bestStatus.optString("status")
            if (bestStatus.optLong("statusAt") > bs.getLong("at") && rs.isNotEmpty() && rs != b.readingStatus.name) {
                ReadingStatus.entries.firstOrNull { it.name == rs }?.let { dao.setStatus(b.id, it); bs.put("status", rs); bs.put("at", bestStatus.getLong("statusAt")) }
            }
            // bookmarks
            val dead = HashSet<String>(); val marks = LinkedHashMap<String, JSONObject>()
            for (e in list) { val m = e.optJSONObject("bookmarks") ?: continue; for (id in m.keyList()) { val x = m.getJSONObject(id); if (x.has("deleted")) dead += id else marks.putIfAbsent(id, x) } }
            val mine = dao.bookmarks(b.id).first().associateBy { itemId(it.createdAt, it.location) }
            for ((id, x) in mine) if (id in dead) { dao.delete(x); notes++ }
            for ((id, m) in marks) if (id !in mine && id !in dead && !(tMarks.optJSONObject(fp)?.has(id) ?: false)) {
                dao.insert(Bookmark(bookId = b.id, location = m.getString("location"), title = m.optString("title"), createdAt = m.getLong("created"))); notes++
            }
            // notes and highlights
            val hdead = HashSet<String>(); val hl = LinkedHashMap<String, JSONObject>()
            for (e in list) {
                val m = e.optJSONObject("highlights") ?: continue
                for (id in m.keyList()) { val x = m.getJSONObject(id); if (x.has("deleted")) hdead += id else if (id !in hl || x.optLong("modified") > hl.getValue(id).optLong("modified")) hl[id] = x }
            }
            val hmine = dao.highlights(b.id).first().associateBy { itemId(it.createdAt, it.location) }
            for ((id, x) in hmine) if (id in hdead) { dao.delete(x); notes++ }
            for ((id, h) in hl) {
                if (id in hdead || (tHl.optJSONObject(fp)?.has(id) ?: false)) continue
                val x = hmine[id]
                if (x == null) {
                    dao.insert(Highlight(bookId = b.id, selectedText = h.optString("text"), location = h.getString("location"), color = h.optString("color", "#FFD54F"), note = h.optString("note"), createdAt = h.getLong("created")))
                    hmod.o(fp).put(id, h.optLong("modified")); notes++
                } else if (h.optLong("modified") > hmod.o(fp).optLong(id, 0L)) {
                    dao.update(x.copy(color = h.optString("color", x.color), note = h.optString("note")))
                    hmod.o(fp).put(id, h.optLong("modified")); notes++
                }
            }
            // the map: what was found once need not be searched for again, and the newest change of the reader wins
            corrections += app.places.merge(b, list)
        }

        // ---- reading time: sessions are only ever added, so they are merged by (book, time, length) ----
        run {
            val now2 = dao.books().first()
            val byFp = now2.associateBy { it.fingerprint }
            val idToFp = now2.associate { it.id to it.fingerprint }
            val have = dao.history().first().mapNotNull { h -> idToFp[h.bookId]?.let { "$it|${h.lastReadAt}|${h.readingTime}" } }.toHashSet()
            for (o in others) {
                val a = o.optJSONArray("history") ?: continue
                for (i in 0 until a.length()) {
                    val r = a.optJSONArray(i) ?: continue
                    val b = byFp[r.optString(0)] ?: continue
                    if (have.add("${r.optString(0)}|${r.optLong(1)}|${r.optLong(2)}")) dao.insert(ReadingHistory(bookId = b.id, lastPosition = r.optString(3), readingTime = r.optLong(2), lastReadAt = r.optLong(1)))
                }
            }
        }

        // ---- 5. collections ----
        val names = LinkedHashSet<String>(); shelves0.forEach { names += it.name }
        for (o in others) o.optJSONObject("shelves")?.keyList()?.forEach { names += it }
        for (name in names) {
            var shelf = dao.shelves().first().firstOrNull { it.name == name }
            val bk = bShelves.optJSONObject(name) ?: JSONObject().put("hash", "").put("at", 0L).also { bShelves.put(name, it) }
            val remoteShelf = others.mapNotNull { it.optJSONObject("shelves")?.optJSONObject(name) }.maxByOrNull { it.optLong("at") }
            suspend fun members(): List<String> {
                val sh = dao.shelves().first().firstOrNull { it.name == name } ?: return emptyList()
                return dao.bookShelves().first().filter { it.collectionId == sh.id }.mapNotNull { l -> books.firstOrNull { it.id == l.bookId }?.fingerprint }.sorted()
            }
            val hash = if (shelf == null) "none" else sha1(JSONArray(members()).toString())
            if (hash != bk.getString("hash")) {
                bk.put("at", if (shelf == null) (if (bk.getString("hash").isEmpty()) 0L else tShelves.optLong(name, now)) else now)
                bk.put("hash", hash)
            }
            if (remoteShelf != null && remoteShelf.optLong("at") > bk.getLong("at")) {
                if (remoteShelf.has("deleted")) {
                    shelf?.let { dao.delete(it) }; bk.put("hash", "none")
                } else {
                    if (shelf == null) { dao.insert(Shelf(name = name)); shelf = dao.shelves().first().firstOrNull { it.name == name } }
                    val want = remoteShelf.optJSONArray("books")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
                    shelf?.let { sh -> for (b in books) { val link = BookShelf(b.id, sh.id); if (b.fingerprint in want) dao.add(link) else dao.remove(link) } }
                    bk.put("hash", if (shelf == null) "none" else sha1(JSONArray(members()).toString()))
                }
                bk.put("at", remoteShelf.optLong("at"))
            }
        }

        // ---- 6. the look: theme, palettes, text styles ----
        var config = app.prefs.config.first()
        fun look(c: ReadingConfig): String {
            val j = JSONObject(c.toJson())
            return JSONObject().put("theme", j.getJSONObject("reader").optString("theme")).put("palettes", j.getJSONObject("reader").optJSONObject("palettes") ?: JSONObject())
                .put("styles", j.getJSONObject("styles").optJSONObject("map") ?: JSONObject()).toString()
        }
        val lookNow = look(config)
        if (sha1(lookNow) != base.optString("look")) {
            val untouched = base.optString("look").isEmpty() && lookNow == look(ReadingConfig())
            base.put("look", sha1(lookNow)); base.put("lookAt", if (untouched) 0L else now)
        }
        val remoteLook = others.mapNotNull { it.optJSONObject("look") }.maxByOrNull { it.optLong("at") }
        if (remoteLook != null && remoteLook.optLong("at") > base.optLong("lookAt")) {
            runCatching {
                val v = JSONObject(remoteLook.getString("value"))
                val j = JSONObject(config.toJson())
                j.getJSONObject("reader").put("theme", v.optString("theme", "DAY")).put("palettes", v.optJSONObject("palettes") ?: JSONObject())
                j.getJSONObject("styles").put("map", v.optJSONObject("styles") ?: JSONObject())
                readingConfig(j.toString())?.let { c -> app.prefs.setConfig(c); config = c; base.put("look", sha1(look(c))); base.put("lookAt", remoteLook.getLong("at")) }
            }
        }

        // ---- 7. write this device's file ----
        books = dao.books().first()
        val shelvesNow = dao.shelves().first(); val linksNow = dao.bookShelves().first()
        val out = JSONObject().put("version", 1).put("updated", now)
            .put("device", JSONObject().put("id", devId).put("name", devName).put("platform", "android"))
        val ob = JSONObject()
        for (b in books) {
            val fp = b.fingerprint
            val e = JSONObject().put("title", b.title).put("author", b.author).put("type", b.fileType.name).put("fileName", b.fileName).put("fileSize", b.fileSize).put("added", b.addedAt)
                .put("location", b.location).put("progress", b.progress.toDouble()).put("page", b.currentPage).put("pages", b.totalPages).put("posAt", b.placeAt)
                .put("status", b.readingStatus.name).put("statusAt", bStatus.optJSONObject(fp)?.optLong("at") ?: 0L).put("removed", 0L)
            val m = JSONObject()
            for (x in dao.bookmarks(b.id).first()) m.put(itemId(x.createdAt, x.location), JSONObject().put("location", x.location).put("title", x.title).put("created", x.createdAt))
            tMarks.optJSONObject(fp)?.let { t -> t.keyList().forEach { id -> m.put(id, JSONObject().put("deleted", t.getLong(id))) } }
            e.put("bookmarks", m)
            val h = JSONObject()
            run {
                val pdfText = if (b.fileType == FileType.PDF) runCatching { PdfText(app.library.file(b)) }.getOrNull() else null
                for (x in dao.highlights(b.id).first()) {
                    val id = itemId(x.createdAt, x.location)
                    val o = JSONObject().put("text", x.selectedText).put("location", x.location).put("color", x.color).put("note", x.note).put("created", x.createdAt).put("modified", hmod.optJSONObject(fp)?.optLong(id, x.createdAt) ?: x.createdAt)
                    if (pdfText != null && !x.location.contains('@')) legacyRects(pdfText, x.location)?.let { o.put("rects", it) }
                    h.put(id, o)
                }
                pdfText?.close()
                tHl.optJSONObject(fp)?.let { t -> t.keyList().forEach { id -> h.put(id, JSONObject().put("deleted", t.getLong(id))) } }
            }
            e.put("highlights", h).put("reach", b.reach)
            app.places.share(b.id)?.let { e.put("places", it) }
            ob.put(fp, e)
        }
        for (fp in tBooks.keyList()) if (!ob.has(fp)) ob.put(fp, JSONObject().put("removed", tBooks.getLong(fp)))
        out.put("books", ob)
        run {
            val idToFp = books.associate { it.id to it.fingerprint }
            val hist = JSONArray()
            for (h in dao.history().first().take(5000).reversed()) idToFp[h.bookId]?.let { hist.put(JSONArray().put(it).put(h.lastReadAt).put(h.readingTime).put(h.lastPosition)) }
            out.put("history", hist)
        }
        val os = JSONObject()
        for (s in shelvesNow) {
            val fps = linksNow.filter { it.collectionId == s.id }.mapNotNull { l -> books.firstOrNull { it.id == l.bookId }?.fingerprint }.sorted()
            os.put(s.name, JSONObject().put("books", JSONArray(fps)).put("at", bShelves.optJSONObject(s.name)?.optLong("at") ?: now))
        }
        for (n in tShelves.keyList()) if (!os.has(n)) os.put(n, JSONObject().put("deleted", tShelves.getLong(n)).put("at", tShelves.getLong(n)))
        out.put("shelves", os)
        out.put("look", JSONObject().put("value", look(config)).put("at", base.optLong("lookAt").takeIf { it > 0 } ?: now))
        val devFiles = tree.list(devDirId).associateBy { it.name }
        tree.write(devDirId, devFiles["$devId.json"], "$devId.json", "application/json", out.toString().toByteArray(Charsets.UTF_8))

        // ---- 8. book files ----
        var copied = 0
        if (st.optBoolean("files", true)) {
            val existing = tree.list(bookDirId).map { it.name }.toSet()
            for (b in books) {
                val name = "${b.fingerprint}.${b.fileType.name.lowercase()}"
                if (name !in existing) runCatching { tree.copyIn(bookDirId, name, mimeOf(b.fileType.name.lowercase()), app.library.file(b)); copied++ }
            }
        }

        // ---- 9. remember what we saw, for noticing deletions next time ----
        val nb = JSONArray(); val nm = JSONObject(); val nh = JSONObject()
        for (b in books) {
            nb.put(b.fingerprint)
            nm.put(b.fingerprint, JSONArray(dao.bookmarks(b.id).first().map { itemId(it.createdAt, it.location) }))
            val hj = JSONObject(); for (x in dao.highlights(b.id).first()) hj.put(itemId(x.createdAt, x.location), x.color + "|" + x.note)
            nh.put(b.fingerprint, hj)
        }
        snap.put("books", nb).put("bookmarks", nm).put("highlights", nh).put("shelves", JSONArray(shelvesNow.map { it.name }))

        val parts = ArrayList<String>()
        if (newBooks > 0) parts += tr("$newBooks yeni kitap", "${plural(newBooks, "new book")}", "${plural(newBooks, "libro nuevo", "libros nuevos")}")
        if (positions > 0) parts += tr("$positions konum", plural(positions, "position"), plural(positions, "posición", "posiciones"))
        if (notes > 0) parts += tr("$notes yer imi/not", plural(notes, "bookmark/note", "bookmarks/notes"), plural(notes, "marcador/nota", "marcadores/notas"))
        if (corrections > 0) parts += tr("$corrections harita düzeltmesi", plural(corrections, "map correction"), plural(corrections, "corrección del mapa", "correcciones del mapa"))
        if (removed > 0) parts += tr("$removed kitap silindi", "${plural(removed, "book")} removed", "eliminados: ${plural(removed, "libro", "libros")}")
        if (copied > 0) parts += tr("$copied kitap dosyası kopyalandı", "${plural(copied, "book file")} copied", "copiados: ${plural(copied, "archivo de libro", "archivos de libros")}")
        return (if (others.isNotEmpty()) tr("${others.size} cihazla eşitlendi", "synced with ${plural(others.size, "device")}", "sincronizado con ${plural(others.size, "dispositivo", "dispositivos")}") else tr("Başka cihaz dosyası henüz yok", "No other device has synced yet", "Ningún otro dispositivo se ha sincronizado todavía")) + if (parts.isNotEmpty()) ": " + parts.joinToString(", ") else ""
    }
}