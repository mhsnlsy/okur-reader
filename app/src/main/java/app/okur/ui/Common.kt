package app.okur.ui

import app.okur.engine.uiLocale
import app.okur.engine.tr
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.okur.data.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val covers = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

@Composable
fun Cover(book: Book, modifier: Modifier = Modifier) {
    val path = book.coverUri
    val image by produceState(initialValue = path?.let { covers.get(it) }, path) {
        if (value == null && path != null) value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(path)?.asImageBitmap()?.also { covers.put(path, it) }
        }
    }
    val shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp)
    Box(modifier.aspectRatio(2f / 3f).shadow(6.dp, shape, clip = true)) {
        val bitmap = image
        if (bitmap != null) Image(bitmap, contentDescription = book.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else {
            val cloth = cloths[book.title.hashCode().mod(cloths.size)]
            BoxWithConstraints(Modifier.fillMaxSize().background(cloth)) {
                val small = maxWidth < 80.dp
                Column(Modifier.fillMaxSize().padding(if (small) 6.dp else 12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text(book.title, color = Color(0xFFF6EEDC), textAlign = TextAlign.Center, maxLines = if (small) 3 else 4, overflow = TextOverflow.Ellipsis,
                        style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleMedium, fontSize = if (small) 9.sp else 14.sp,
                        lineHeight = if (small) 11.sp else 19.sp)
                    if (!small && book.author.isNotBlank()) {
                        Box(Modifier.padding(vertical = 8.dp).width(24.dp).height(1.dp).background(Color(0x99F6EEDC)))
                        Text(book.author, color = Color(0xCCF6EEDC), textAlign = TextAlign.Center, maxLines = 2, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
        }
        // the shade of a spine
        Box(Modifier.fillMaxHeight().width(8.dp).background(Brush.horizontalGradient(listOf(Color(0x33000000), Color.Transparent))))
    }
}

private val cloths = listOf(0xFF5B4636, 0xFF2F4A46, 0xFF6A2F35, 0xFF2E3A59, 0xFF4E5232, 0xFF52334F, 0xFF8A5A2B).map { Color(it) }

fun formatDuration(ms: Long): String {
    val minutes = ms / 60000
    return when {
        ms <= 0 -> "—"
        minutes < 1 -> tr("1 dk'dan az", "less than 1 min", "menos de 1 min")
        minutes < 60 -> tr("$minutes dk", "$minutes min", "$minutes min")
        else -> tr("${minutes / 60} sa ${minutes % 60} dk", "${minutes / 60} h ${minutes % 60} min", "${minutes / 60} h ${minutes % 60} min")
    }
}

fun formatDate(ms: Long): String = if (ms <= 0) "—" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, uiLocale).format(Date(ms))
