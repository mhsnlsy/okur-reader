package app.okur.engine

import java.io.Closeable

/** A reflowable book (EPUB or MOBI). Chapters and resources are addressed by path. */
interface ReflowBook : Closeable {
    val meta: BookMeta
    /** Reading order. */
    val chapters: List<String>
    val toc: List<TocEntry>
    val coverPath: String?
    fun read(path: String): ByteArray?
    fun mime(path: String): String = Mime.of(path)
    /** True when chapter markup is well formed XHTML. */
    val xhtml: Boolean
}

data class BookMeta(
    val title: String,
    val author: String = "",
    val language: String = "",
    val publisher: String = "",
    val description: String = "",
    val date: String = "",
    val identifier: String = "",
    val subjects: List<String> = emptyList(),
    val rights: String = "",
    val format: String = "",
)

/** [href] is "path" or "path#anchor". */
data class TocEntry(val title: String, val href: String, val depth: Int = 0)

class DrmException : Exception(tr("Bu kitap DRM korumalı. Korumalı dosyalar açılamaz.", "This book is DRM-protected. Protected files can't be opened.", "Este libro está protegido con DRM. Los archivos protegidos no se pueden abrir."))
class BadBookException(message: String, cause: Throwable? = null) : Exception(message, cause)

object Mime {
    fun of(path: String): String = when (path.substringAfterLast('.').lowercase()) {
        "xhtml", "html", "htm" -> "text/html"
        "css" -> "text/css"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "js" -> "application/javascript"
        else -> "application/octet-stream"
    }
}

object Paths {
    /** Resolves [href] (relative to the file [base]) to a normalized archive path, keeping the #fragment. */
    fun resolve(base: String, href: String): String {
        val frag = href.substringAfter('#', "")
        val rel = decode(href.substringBefore('#').substringBefore('?'))
        val parts = ArrayList<String>()
        if (rel.isEmpty()) parts.addAll(base.split('/'))
        else {
            if (!rel.startsWith("/")) parts.addAll(base.split('/').dropLast(1))
            for (p in rel.split('/')) when (p) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
        }
        val path = parts.joinToString("/")
        return if (frag.isEmpty()) path else "$path#$frag"
    }

    /** Percent-decoding that leaves '+' alone. */
    fun decode(s: String): String {
        if ('%' !in s) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val hex = if (c == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) { out.write(hex); i += 3 } else {
                val cp = s.codePointAt(i)
                out.write(String(Character.toChars(cp)).toByteArray()); i += Character.charCount(cp)
            }
        }
        return out.toString("UTF-8")
    }
}
