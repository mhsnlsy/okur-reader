package app.okur.data

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import app.okur.engine.Css
import app.okur.engine.FontFamilyDef
import java.io.File

/** Bundled, system and user supplied fonts, plus user background images. */
class FontStore(private val context: Context) {
    private val fontDir = File(context.filesDir, "fonts").apply { mkdirs() }
    private val backgroundDir = File(context.filesDir, "backgrounds").apply { mkdirs() }

    private val bundled = listOf("Literata" to "Literata", "Lora" to "Lora", "Merriweather" to "Merriweather", "Source Sans" to "SourceSans", "Atkinson Hyperlegible" to "Atkinson")

    fun userFonts(): List<File> = fontDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
    fun userFamilies(): List<String> = userFonts().map { familyName(it.name) }.distinct()
    fun bundledFamilies(): List<String> = bundled.map { it.first }
    fun families(): List<String> = bundledFamilies() + Css.systemFamilies + userFamilies()

    /** "Name-BoldItalic.ttf" belongs to family "Name". */
    private fun familyName(file: String) = file.substringBeforeLast('.').replace(STYLE_SUFFIX, "").ifEmpty { file.substringBeforeLast('.') }

    fun definitions(): List<FontFamilyDef> {
        val own = bundled.map { (name, base) ->
            FontFamilyDef(name, mapOf((false to false) to "/_fonts/$base-r.ttf", (true to false) to "/_fonts/$base-b.ttf",
                (false to true) to "/_fonts/$base-i.ttf", (true to true) to "/_fonts/$base-bi.ttf"))
        }
        val user = userFonts().groupBy { familyName(it.name) }.map { (name, files) ->
            FontFamilyDef(name, files.associate { f ->
                val s = f.name.substringBeforeLast('.').lowercase()
                (("bold" in s) to ("italic" in s || "oblique" in s)) to "/_userfont/${Uri.encode(f.name)}"
            })
        }
        return own + user
    }

    fun userFontFile(name: String): File? = File(fontDir, name).takeIf { it.isFile && it.parentFile == fontDir }

    /** Returns false if the file is not a usable TTF or OTF font. */
    fun addFont(uri: Uri): Boolean {
        val name = displayName(uri)?.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_") ?: return false
        if (name.substringAfterLast('.').lowercase() !in listOf("ttf", "otf")) return false
        val target = File(fontDir, name)
        return runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
            val header = target.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
            val ok = header.contentEquals(byteArrayOf(0, 1, 0, 0)) || String(header) == "OTTO" || String(header) == "true"
            require(ok)
            Typeface.createFromFile(target)
        }.onFailure { target.delete() }.isSuccess
    }

    fun addFontFolder(tree: Uri): Int =
        DocumentFile.fromTreeUri(context, tree)?.listFiles()?.count { it.isFile && addFont(it.uri) } ?: 0

    fun removeFamily(family: String) = userFonts().filter { familyName(it.name) == family }.forEach { it.delete() }

    fun backgrounds(): List<File> = backgroundDir.listFiles()?.sortedBy { it.name }.orEmpty()
    fun backgroundFile(name: String): File? = File(backgroundDir, name).takeIf { it.isFile && it.parentFile == backgroundDir }

    fun addBackground(uri: Uri): String? {
        val name = displayName(uri)?.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_") ?: return null
        if (name.substringAfterLast('.').lowercase() !in IMAGES) return null
        return runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input -> File(backgroundDir, name).outputStream().use { input.copyTo(it) } }
            name
        }.getOrNull()
    }

    fun addBackgroundFolder(tree: Uri): Int =
        DocumentFile.fromTreeUri(context, tree)?.listFiles()?.count { it.isFile && addBackground(it.uri) != null } ?: 0

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private companion object {
        val STYLE_SUFFIX = Regex("[-_ ]?(regular|bold|italic|oblique|bolditalic|boldoblique|bold[-_ ]italic)$", RegexOption.IGNORE_CASE)
        val IMAGES = listOf("jpg", "jpeg", "png", "webp")
    }
}
