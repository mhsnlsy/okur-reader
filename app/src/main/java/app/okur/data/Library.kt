package app.okur.data

import app.okur.engine.tr
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.okur.engine.DocBook
import app.okur.engine.DocxBook
import app.okur.engine.HtmlFileBook
import app.okur.engine.RtfBook
import app.okur.engine.TxtBook
import app.okur.engine.BadBookException
import app.okur.engine.EpubBook
import app.okur.engine.MobiBook
import app.okur.engine.ReflowBook
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class ImportResult(val added: List<Long> = emptyList(), val duplicates: List<Long> = emptyList(), val errors: List<String> = emptyList()) {
    operator fun plus(o: ImportResult) = ImportResult(added + o.added, duplicates + o.duplicates, errors + o.errors)
}

class Library(private val context: Context, private val db: AppDatabase) {
    private val dao get() = db.dao()
    private val bookDir = File(context.filesDir, "books").apply { mkdirs() }
    private val coverDir = File(context.filesDir, "covers").apply { mkdirs() }

    fun file(book: Book) = File(bookDir, "${book.fingerprint}.${book.fileType.name.lowercase()}")

    fun openReflow(book: Book): ReflowBook = when (book.fileType) {
        FileType.EPUB -> EpubBook.open(file(book))
        FileType.MOBI -> MobiBook.open(file(book))
        FileType.PDF -> error(tr("PDF yeniden akışlı değil", "PDFs can't be reflowed", "Los PDF no se pueden redistribuir"))
        FileType.DOC -> DocBook.open(file(book))
        FileType.DOCX -> DocxBook.open(file(book))
        FileType.TXT -> TxtBook.open(file(book))
        FileType.RTF -> RtfBook.open(file(book))
        FileType.HTML -> HtmlFileBook.open(file(book))
    }

    suspend fun import(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        uris.fold(ImportResult()) { acc, uri -> acc + importOne(uri) }
    }

    suspend fun importFolder(tree: Uri): ImportResult = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val found = ArrayList<Uri>()
        walk(tree, DocumentsContract.getTreeDocumentId(tree), found, 0)
        if (found.isEmpty()) ImportResult(errors = listOf(tr("Klasörde desteklenen kitap bulunamadı", "No supported books in the folder", "No hay libros compatibles en la carpeta")))
        else import(found)
    }

    private fun walk(tree: Uri, parent: String, out: MutableList<Uri>, depth: Int) {
        if (depth > 8 || out.size >= 2000) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        runCatching {
            context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    if (c.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR) walk(tree, id, out, depth + 1)
                    else if (c.getString(2).orEmpty().substringAfterLast('.').lowercase() in EXTENSIONS)
                        out += DocumentsContract.buildDocumentUriUsingTree(tree, id)
                }
            }
        }
    }

    private suspend fun importOne(uri: Uri): ImportResult {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: tr("kitap", "book", "libro")
        val temp = File(context.cacheDir, "import-${System.nanoTime()}")
        try {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) name = it.getString(0)
                }
            }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val digest = MessageDigest.getInstance("SHA-1")
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n); out.write(buffer, 0, n)
                    }
                }
            } ?: return ImportResult(errors = listOf(tr("$name: dosya açılamadı", "$name: the file couldn't be opened", "$name: no se pudo abrir el archivo")))

            val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }
            dao.byFingerprint(fingerprint)?.let { return ImportResult(duplicates = listOf(it.id)) }
            val type = detect(temp, name) ?: return ImportResult(errors = listOf(tr("$name: desteklenmeyen dosya türü", "$name: unsupported file type", "$name: tipo de archivo no compatible")))
            var book = Book(title = name.substringBeforeLast('.'), author = "", fileUri = uri.toString(), fileType = type,
                addedAt = System.currentTimeMillis(), fingerprint = fingerprint, fileSize = temp.length(), fileName = name)
            val target = file(book)
            if (!temp.renameTo(target)) temp.copyTo(target, overwrite = true)
            book = try { describe(book, target) } catch (e: Throwable) { target.delete(); throw e }
            return ImportResult(added = listOf(dao.insert(book)))
        } catch (e: OutOfMemoryError) {
            return ImportResult(errors = listOf(tr("$name: dosya bellek için çok büyük", "$name: the file is too large for the memory", "$name: el archivo es demasiado grande para la memoria")))
        } catch (e: Exception) {
            return ImportResult(errors = listOf("$name: ${e.message ?: tr("okunamadı", "couldn't be read", "no se pudo leer")}"))
        } finally {
            temp.delete()
        }
    }

    private fun detect(f: File, name: String): FileType? {
        val head = ByteArray(4096)
        val n = f.inputStream().use { it.read(head) }.coerceAtLeast(0)
        val text = String(head, 0, n, Charsets.ISO_8859_1)
        val ext = name.substringAfterLast('.', "").lowercase()
        fun u(i: Int) = head[i].toInt() and 0xFF
        return when {
            text.startsWith("PK") -> runCatching {
                java.util.zip.ZipFile(f).use { z ->
                    when {
                        z.getEntry("META-INF/container.xml") != null -> FileType.EPUB
                        z.getEntry("word/document.xml") != null -> FileType.DOCX
                        else -> null
                    }
                }
            }.getOrNull()
            n >= 8 && u(0) == 0xD0 && u(1) == 0xCF && u(2) == 0x11 && u(3) == 0xE0 && u(4) == 0xA1 && u(5) == 0xB1 && u(6) == 0x1A && u(7) == 0xE1 ->
                FileType.DOC.takeIf { runCatching { DocBook.Cfb(f.readBytes()).stream("WordDocument") != null }.getOrDefault(false) }
            text.length > 68 && (text.substring(60, 68) == "BOOKMOBI" || text.substring(60, 68) == "TEXtREAd") -> FileType.MOBI
            "%PDF-" in text -> FileType.PDF
            Regex("^\\s*\\{\\\\rtf").containsMatchIn(text) -> FileType.RTF
            ext == "htm" || ext == "html" || ext == "xhtml" -> FileType.HTML
            ext == "txt" || ext == "text" -> FileType.TXT
            Regex("^\\s*(<!doctype html|<html)", RegexOption.IGNORE_CASE).containsMatchIn(text.removePrefix("\u00EF\u00BB\u00BF")) -> FileType.HTML
            else -> null
        }
    }

    /** Reads metadata and the cover. Throws if the file cannot be opened at all. */
    private fun describe(book: Book, file: File): Book = when (book.fileType) {
        FileType.PDF -> describePdf(book, file)
        else -> openReflow(book).use { r ->
            val m = r.meta
            book.copy(
                title = m.title.ifBlank { book.title }, author = m.author, description = m.description, publisher = m.publisher,
                language = m.language, format = m.format, publishDate = m.date, identifier = m.identifier,
                coverUri = r.coverPath?.let { r.read(it) }?.let { saveCover(book.fingerprint, decode(it)) },
            )
        }
    }

    private fun describePdf(book: Book, file: File): Book {
        var pages = 0
        var cover: String? = null
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    pages = renderer.pageCount
                    renderer.openPage(0).use { page ->
                        val width = 480
                        val bitmap = Bitmap.createBitmap(width, (width.toFloat() * page.height / page.width).toInt().coerceIn(1, 1600), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        cover = saveCover(book.fingerprint, bitmap)
                    }
                }
            }
        } catch (e: SecurityException) {
            throw BadBookException(tr("Parola korumalı PDF açılamıyor", "Password-protected PDFs can't be opened", "No se pueden abrir PDF protegidos con contraseña"))
        } catch (e: Exception) {
            throw BadBookException(tr("PDF bozuk veya okunamıyor", "The PDF is damaged or can't be read", "El PDF está dañado o no se puede leer"))
        }
        var title = ""
        var author = ""
        runCatching {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use {
                title = it.documentInformation.title.orEmpty(); author = it.documentInformation.author.orEmpty()
            }
        }
        return book.copy(title = title.ifBlank { book.title }, author = author, coverUri = cover, totalPages = pages, format = "PDF")
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= 480) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun saveCover(fingerprint: String, bitmap: Bitmap?): String? {
        bitmap ?: return null
        val f = File(coverDir, "$fingerprint.jpg")
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it) }
        return f.absolutePath
    }

    /** Removes the book from the library; [deleteOriginal] also deletes the file the user picked. */
    suspend fun remove(book: Book, deleteOriginal: Boolean): Boolean = withContext(Dispatchers.IO) {
        var originalGone = true
        if (deleteOriginal) originalGone = runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(book.fileUri)) }.getOrDefault(false)
        dao.delete(book.id)
        file(book).delete()
        book.coverUri?.let { File(it).delete() }
        originalGone
    }

    companion object {
        val EXTENSIONS = setOf("epub", "mobi", "azw", "azw3", "prc", "pdf", "doc", "docx", "txt", "rtf", "htm", "html")
    }
}
