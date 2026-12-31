package app.okur.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.okur.OkurApp
import app.okur.data.ThemeProfile
import app.okur.engine.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val tabs get() = listOf(tr("Sayfa", "Page", "Página"), tr("Yazı", "Text", "Texto"), tr("Renkler", "Colors", "Colores"), tr("Gezinme", "Navigation", "Navegación"), tr("Metin stilleri", "Text styles", "Estilos de texto"))

private fun luminance(hex: String): Double {
    val c = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0)
    fun f(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
    return 0.2126 * f(android.graphics.Color.red(c)) + 0.7152 * f(android.graphics.Color.green(c)) + 0.0722 * f(android.graphics.Color.blue(c))
}
fun contrast(a: String, b: String): Double {
    val (x, y) = luminance(a) to luminance(b)
    return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
}

/** A new background keeps the text readable: the text color changes only if contrast would be too low. */
fun Palette.withBackground(background: String): Palette {
    if (contrast(background, text) >= 4.5) return copy(background = background)
    val dark = contrast(background, "#F2F0EB") > contrast(background, "#141414")
    return copy(background = background, text = if (dark) "#F2F0EB" else "#141414", link = if (dark) Palette.NIGHT.link else Palette.DAY.link,
        visited = if (dark) Palette.NIGHT.visited else Palette.DAY.visited)
}

/** The five Advanced Settings tabs. [perBook] is null when editing the global defaults. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedSettings(app: OkurApp, config: ReadingConfig, onChange: (ReadingConfig) -> Unit, perBook: Boolean?, onPerBook: (Boolean) -> Unit, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    val profiles by remember { app.db.dao().profiles() }.collectAsState(initial = emptyList())
    val r = config.reader
    fun set(x: ReaderSettings) = onChange(config.copy(reader = x))
    BackHandler(onBack = onClose)

    Scaffold(topBar = {
        Column {
            TopAppBar(
                title = { Column { Text(tr("Gelişmiş ayarlar", "Advanced settings", "Ajustes avanzados")); Text(if (perBook == true) tr("Yalnız bu kitap", "This book only", "Solo este libro") else tr("Genel varsayılanlar", "General defaults", "Valores generales"), style = MaterialTheme.typography.bodySmall) } },
                navigationIcon = { IconButton(onClose, Modifier.testTag("closeSettings")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back", "Atrás")) } },
                actions = {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Profiller ve sıfırlama", "Profiles and reset", "Perfiles y restablecimiento")) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(tr("Tema profili olarak kaydet", "Save as theme profile", "Guardar como perfil de tema")) }, { menu = false; saving = true })
                        profiles.forEach { p ->
                            DropdownMenuItem({ Text(tr("Uygula: ${p.name}", "Apply: ${p.name}", "Aplicar: ${p.name}")) }, { menu = false; readingConfig(p.config)?.let(onChange) },
                                trailingIcon = { IconButton({ app.scope.launch { app.db.dao().delete(p) } }) { Icon(Icons.Default.Delete, tr("${p.name} profilini sil", "Delete profile ${p.name}", "Eliminar el perfil ${p.name}")) } })
                        }
                        if (perBook == null) DropdownMenuItem({ Text(tr("Tüm kitaplara özel ayarları sil", "Delete all per-book settings", "Eliminar todos los ajustes por libro")) }, { menu = false; app.scope.launch { app.db.dao().clearAllBookConfigs() } })
                        DropdownMenuItem({ Text(tr("Ayarları sıfırla", "Reset settings", "Restablecer ajustes")) }, { menu = false; resetting = true })
                    }
                },
            )
            if (perBook != null) Box(Modifier.padding(horizontal = 16.dp)) { SwitchRow(tr("Bu kitaba özel ayarlar", "Settings for this book only", "Ajustes solo para este libro"), perBook, onPerBook) }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                items(tabs.size) { i ->
                    FilterChip(tab == i, { tab = i }, { Text(tabs[i]) }, Modifier.testTag("tab:${tabs[i]}"), shape = CircleShape)
                }
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 4) TextStylesTab(app, config, onChange)
            else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().testTag("settingsList"),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    0 -> PageTab(r, ::set)
                    1 -> FontTab(app, r, ::set)
                    2 -> ColorsTab(app, r, ::set)
                    else -> NavigationTab(r, ::set)
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (saving) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ saving = false }, title = { Text(tr("Tema profili", "Theme profile", "Perfil de tema")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(tr("Profil adı", "Profile name", "Nombre del perfil")) }, singleLine = true) },
            confirmButton = {
                TextButton({ val n = name.trim(); saving = false; app.scope.launch { app.db.dao().insert(ThemeProfile(name = n, config = config.toJson())) } },
                    enabled = name.isNotBlank()) { Text(tr("Kaydet", "Save", "Guardar")) }
            }, dismissButton = { TextButton({ saving = false }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
    }
    if (resetting) AlertDialog({ resetting = false }, title = { Text(tr("Ayarlar sıfırlansın mı?", "Reset settings?", "¿Restablecer los ajustes?")) },
        text = { Text(tr("Sayfa, yazı, renk, gezinme çubuğu ve metin stili ayarlarının tümü varsayılana döner.", "All page, text, color, navigation bar and text style settings go back to their defaults.", "Todos los ajustes de página, texto, color, barra de navegación y estilos de texto vuelven a sus valores predeterminados.")) },
        confirmButton = { TextButton({ resetting = false; onChange(ReadingConfig()) }) { Text(tr("Sıfırla", "Reset", "Restablecer")) } },
        dismissButton = { TextButton({ resetting = false }) { Text(tr("Vazgeç", "Cancel", "Cancelar")) } })
}

@Composable
private fun PageTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section(tr("Sayfa çevirme", "Page turning", "Paso de página")) {
        ChoiceRow(tr("Geçiş efekti", "Transition effect", "Efecto de transición"), Effect.entries, r.effect, { mapOf(Effect.CURL to "Curl", Effect.SLIDE to "Slide", Effect.FADE to "Fade", Effect.NONE to "None").getValue(it) }) { set(r.copy(effect = it)) }
        ChoiceRow(tr("Animasyon hızı", "Animation speed", "Velocidad de la animación"), Speed.entries, r.speed, { mapOf(Speed.SLOW to tr("Yavaş", "Slow", "Lenta"), Speed.NORMAL to "Normal", Speed.FAST to tr("Hızlı", "Fast", "Rápida")).getValue(it) }) { set(r.copy(speed = it)) }
        ChoiceRow(tr("Sayfa değiştirme yöntemi", "How to turn pages", "Cómo pasar las páginas"), ScrollType.entries, r.scrollType, { mapOf(ScrollType.TAP to tr("Dokunarak", "Tap", "Tocar"), ScrollType.SWIPE to tr("Kaydırarak", "Swipe", "Deslizar"), ScrollType.BOTH to tr("İkisi de", "Both", "Ambos")).getValue(it) }) { set(r.copy(scrollType = it)) }
    }
    Section(tr("Davranış", "Behavior", "Comportamiento")) {
        SwitchRow(tr("Ekran uykuya geçmesin", "Keep the screen on", "Mantener la pantalla encendida"), r.keepScreenOn, { set(r.copy(keepScreenOn = it)) })
        SwitchRow(tr("Ses tuşlarıyla sayfa çevir", "Turn pages with the volume keys", "Pasar páginas con las teclas de volumen"), r.volumeKeys, { set(r.copy(volumeKeys = it)) })
    }
    Section(tr("Kenar boşlukları", "Margins", "Márgenes")) {
        StepRow(tr("Sol kenar", "Left margin", "Margen izquierdo"), r.marginLeft.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginLeft = it.toInt())) }
        StepRow(tr("Sağ kenar", "Right margin", "Margen derecho"), r.marginRight.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginRight = it.toInt())) }
        StepRow(tr("Üst kenar", "Top margin", "Margen superior"), r.marginTop.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginTop = it.toInt())) }
        StepRow(tr("Alt kenar", "Bottom margin", "Margen inferior"), r.marginBottom.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginBottom = it.toInt())) }
    }
}

@Composable
private fun FontTab(app: OkurApp, r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val families = remember(version) { app.fonts.families() }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) app.scope.launch {
            val n = withContext(Dispatchers.IO) { uris.count { app.fonts.addFont(it) } }
            message = if (n > 0) tr("$n font eklendi", "${plural(n, "font")} added", "Añadidos: ${plural(n, "tipo de letra", "tipos de letra")}") else tr("Geçerli TTF veya OTF dosyası bulunamadı", "No valid TTF or OTF file found", "No se encontró ningún archivo TTF u OTF válido"); version++
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch {
            val n = withContext(Dispatchers.IO) { app.fonts.addFontFolder(uri) }
            message = if (n > 0) tr("$n font eklendi", "${plural(n, "font")} added", "Añadidos: ${plural(n, "tipo de letra", "tipos de letra")}") else tr("Klasörde TTF veya OTF bulunamadı", "No TTF or OTF file in the folder", "No hay ningún archivo TTF u OTF en la carpeta"); version++
        }
    }

    Section(tr("Font klasörü", "Font folder", "Carpeta de tipos de letra")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text(tr("Font klasörü seç", "Choose font folder", "Elegir carpeta de tipos de letra")) }
            OutlinedButton({ file.launch(arrayOf("*/*")) }) { Text(tr("Font dosyası ekle", "Add font file", "Añadir archivo de tipo de letra")) }
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        remember(version) { app.fonts.userFamilies() }.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f, Modifier.weight(1f))
                IconButton({ app.fonts.removeFamily(f); version++; if (r.fontFamily == f) set(r.copy(fontFamily = "Literata")) }) { Icon(Icons.Default.Delete, tr("$f fontunu sil", "Delete font $f", "Eliminar el tipo de letra $f")) }
            }
        }
    }
    Section(tr("Kitabın kendi stili (CSS)", "The book's own style (CSS)", "El estilo propio del libro (CSS)")) {
        SwitchRow(tr("Kitabın EPUB CSS stillerini kullan", "Use the book's EPUB CSS styles", "Usar los estilos CSS del EPUB"), r.useBookCss, { set(r.copy(useBookCss = it)) })
        if (r.useBookCss) ChoiceRow(tr("Çakışmada öncelik", "When they conflict, use", "Si hay conflicto, usar"), listOf(true, false), r.userOverridesBook, { if (it) tr("Benim ayarlarım", "My settings", "Mis ajustes") else tr("Kitabın CSS'i", "The book's CSS", "El CSS del libro") }) { set(r.copy(userOverridesBook = it)) }
    }
    Section(tr("Yazı", "Text", "Texto")) {
        DropRow(tr("Font ailesi", "Font family", "Familia tipográfica"), families, r.fontFamily, { it }) { set(r.copy(fontFamily = it)) }
        ChoiceRow(tr("Font stili", "Font style", "Estilo de letra"), FontVariant.entries, r.fontVariant, { mapOf(FontVariant.REGULAR to "Regular", FontVariant.BOLD to "Bold", FontVariant.ITALIC to "Italic", FontVariant.BOLD_ITALIC to "Bold Italic").getValue(it) }) { set(r.copy(fontVariant = it)) }
        StepRow(tr("Yazı boyutu", "Font size", "Tamaño de letra"), r.fontSize.toFloat(), 10f..48f, 1f, { "${it.toInt()}" }) { set(r.copy(fontSize = it.toInt())) }
        StepRow(tr("Satır aralığı", "Line spacing", "Interlineado"), r.lineSpacing, 1f..2.6f, 0.05f, { "%.2f".format(it) }) { set(r.copy(lineSpacing = it)) }
        StepRow(tr("Paragraf aralığı", "Paragraph spacing", "Espacio entre párrafos"), r.paragraphSpacing, 0f..2f, 0.05f, { "%.2f em".format(it) }) { set(r.copy(paragraphSpacing = it)) }
        StepRow(tr("İlk satır girintisi", "First line indent", "Sangría de primera línea"), r.firstLineIndent, 0f..4f, 0.2f, { "%.1f em".format(it) }) { set(r.copy(firstLineIndent = it)) }
        ChoiceRow(tr("Hizalama", "Alignment", "Alineación"), Align.entries, r.align, { alignName(it) }) { set(r.copy(align = it)) }
        SwitchRow(tr("Heceleme (hyphenation)", "Hyphenation", "División de palabras"), r.hyphenation, { set(r.copy(hyphenation = it)) })
    }
}

fun alignName(a: Align) = when (a) { Align.LEFT -> tr("Sol", "Left", "Izquierda"); Align.CENTER -> tr("Orta", "Center", "Centro"); Align.RIGHT -> tr("Sağ", "Right", "Derecha"); Align.JUSTIFY -> tr("İki yana", "Justify", "Justificar") }
fun themeName(t: Theme) = when (t) { Theme.DAY -> tr("Gündüz", "Day", "Día"); Theme.SEPIA -> tr("Sepya", "Sepia", "Sepia"); Theme.NIGHT -> tr("Gece", "Night", "Noche"); Theme.SOLID -> tr("Düz renk", "Solid color", "Color liso"); Theme.IMAGE -> tr("Görsel", "Image", "Imagen") }

@Composable
private fun ColorsTab(app: OkurApp, r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val images = remember(version) { app.fonts.backgrounds().map { it.name } }
    fun added(name: String?) { version++; if (name != null) set(r.copy(backgroundImage = name, theme = Theme.IMAGE)) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch { added(withContext(Dispatchers.IO) { app.fonts.addBackground(uri) }) }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch { withContext(Dispatchers.IO) { app.fonts.addBackgroundFolder(uri) }; version++ }
    }
    Section(tr("Arka plan görselleri", "Background images", "Imágenes de fondo")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text(tr("Arka plan klasörü", "Background folder", "Carpeta de fondos")) }
            OutlinedButton({ file.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }) { Text(tr("Görsel ekle", "Add image", "Añadir imagen")) }
        }
    }
    Section(tr("Arka plan", "Background", "Fondo")) {
        ChoiceRow("", Theme.entries, r.theme, ::themeName) { t ->
            set(r.copy(theme = t, backgroundImage = if (t == Theme.IMAGE && r.backgroundImage.isEmpty()) images.firstOrNull().orEmpty() else r.backgroundImage))
        }
        if (r.theme == Theme.IMAGE) {
            if (images.isEmpty()) Text(tr("Önce bir JPG, PNG veya WebP görseli ekle.", "Add a JPG, PNG or WebP image first.", "Añade primero una imagen JPG, PNG o WebP."), style = MaterialTheme.typography.bodySmall)
            else DropRow(tr("Arka plan görseli", "Background image", "Imagen de fondo"), images, r.backgroundImage.ifEmpty { images.first() }, { it }) { set(r.copy(backgroundImage = it)) }
        }
    }
    val p = r.palette
    val d = Palette.default(r.theme)
    Section(tr("Renkler · ${themeName(r.theme)}", "Colors · ${themeName(r.theme)}", "Colores · ${themeName(r.theme)}")) {
        ColorRow(tr("Arka plan rengi", "Background color", "Color de fondo"), p.background, { set(r.withPalette(p.withBackground(it))) })
        ColorRow(tr("Metin rengi", "Text color", "Color del texto"), p.text, { set(r.withPalette(p.copy(text = it))) }, { set(r.withPalette(p.copy(text = d.text))) })
        ColorRow(tr("Arama sonucu", "Search result", "Resultado de búsqueda"), p.search, { set(r.withPalette(p.copy(search = it))) }, { set(r.withPalette(p.copy(search = d.search))) })
        ColorRow(tr("Bağlantı", "Link", "Enlace"), p.link, { set(r.withPalette(p.copy(link = it))) }, { set(r.withPalette(p.copy(link = d.link))) })
        ColorRow(tr("Ziyaret edilmiş bağlantı", "Visited link", "Enlace visitado"), p.visited, { set(r.withPalette(p.copy(visited = it))) }, { set(r.withPalette(p.copy(visited = d.visited))) })
        ColorRow(tr("Seçim arka planı", "Selection background", "Fondo de la selección"), p.selection, { set(r.withPalette(p.copy(selection = it))) }, { set(r.withPalette(p.copy(selection = d.selection))) })
        if (contrast(p.background, p.text) < 3.0) Text(tr("Uyarı: metin ile arka plan arasındaki karşıtlık düşük.", "Warning: low contrast between text and background.", "Aviso: poco contraste entre el texto y el fondo."), color = MaterialTheme.colorScheme.error)
        TextButton({ set(r.copy(palettes = r.palettes - r.theme)) }) { Text(tr("Bu temanın renklerini sıfırla", "Reset this theme's colors", "Restablecer los colores de este tema")) }
    }
}

@Composable
private fun NavigationTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section(tr("Sayfa gezinme çubuğu", "Page navigation bar", "Barra de navegación de la página")) {
        SwitchRow(tr("Sayfa gezinme çubuğunu göster", "Show the page navigation bar", "Mostrar la barra de navegación"), r.showNavBar, { set(r.copy(showNavBar = it)) })
        StepRow(tr("Gezinme çubuğu yüksekliği", "Navigation bar height", "Altura de la barra de navegación"), r.navBarHeight.toFloat(), 20f..64f, 2f, { "${it.toInt()} dp" }) { set(r.copy(navBarHeight = it.toInt())) }
    }
    Section(tr("İlerleme çizgisi", "Progress line", "Línea de progreso")) {
        SwitchRow(tr("Okuma ilerleme çubuğunu göster", "Show the reading progress bar", "Mostrar la barra de progreso de lectura"), r.showProgress, { set(r.copy(showProgress = it)) })
        StepRow(tr("İlerleme çubuğu yüksekliği", "Progress bar height", "Altura de la barra de progreso"), r.progressHeight.toFloat(), 1f..16f, 1f, { "${it.toInt()} dp" }) { set(r.copy(progressHeight = it.toInt())) }
        ColorRow(tr("İlerleme çubuğu rengi", "Progress bar color", "Color de la barra de progreso"), r.progressColor, { set(r.copy(progressColor = it)) }, { set(r.copy(progressColor = ReaderSettings().progressColor)) })
        ColorRow(tr("Çubuk metin rengi", "Bar text color", "Color del texto de la barra"), r.navTextColor, { set(r.copy(navTextColor = it)) }, { set(r.copy(navTextColor = "")) })
        ChoiceRow(tr("Gösterge türü", "Indicator", "Indicador"), Indicator.entries, r.indicator, { mapOf(Indicator.PAGES to tr("Sayfa", "Page", "Página"), Indicator.PERCENT to tr("Yüzde", "Percent", "Porcentaje"), Indicator.CHAPTERS to tr("Bölüm", "Chapter", "Capítulo")).getValue(it) }) { set(r.copy(indicator = it)) }
        SwitchRow(tr("Bölüm işaretleri", "Chapter marks", "Marcas de capítulo"), r.chapterMarks, { set(r.copy(chapterMarks = it)) })
        SwitchRow(tr("Saat", "Clock", "Reloj"), r.showTime, { set(r.copy(showTime = it)) })
        SwitchRow(tr("Pil seviyesi", "Battery level", "Nivel de batería"), r.showBattery, { set(r.copy(showBattery = it)) })
        SwitchRow(tr("Sayfa numarası", "Page number", "Número de página"), r.showPageNumbers, { set(r.copy(showPageNumbers = it)) })
    }
}

@Composable
private fun TextStylesTab(app: OkurApp, config: ReadingConfig, onChange: (ReadingConfig) -> Unit) {
    var editing by remember { mutableStateOf<StyleType?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("styleList")) {
        item {
            Text(tr("Her metin türü ayrı ayrı biçimlendirilir. Ayarlanmayan özellikler kitabın ve genel yazı ayarlarının değerini korur.", "Each kind of text is formatted separately. Anything you don't set keeps the value from the book and the general text settings.", "Cada tipo de texto tiene su propio formato. Lo que no definas conserva el valor del libro y de los ajustes generales de texto."),
                Modifier.padding(20.dp, 10.dp), style = MaterialTheme.typography.bodySmall)
        }
        items(StyleType.entries, key = { it.name }) { type ->
            val s = config.styles[type]
            ListItem(
                headlineContent = { Text(type.label) },
                supportingContent = { if (!s.isEmpty) Text(describe(s)) },
                trailingContent = { if (!s.isEmpty) Box(Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).background(s.color?.let { hexColor(it) } ?: MaterialTheme.colorScheme.primary)) },
                modifier = Modifier.clickable { editing = type }.testTag("style:${type.token}"),
            )
        }
    }
    editing?.let { type ->
        StyleEditor(app, type, config.styles[type], { onChange(config.copy(styles = config.styles.with(type, it))) }) { editing = null }
    }
}

private fun describe(s: TextStyle) = listOfNotNull(
    s.fontFamily, s.size?.let { tr("%$it", "$it%", "$it %") }, s.italic?.let { if (it) tr("italik", "italic", "cursiva") else tr("dik", "upright", "redonda") }, s.bold?.let { if (it) tr("kalın", "bold", "negrita") else "normal" },
    s.color, s.background?.let { tr("zemin $it", "background $it", "fondo $it") }, s.align?.let { alignName(it) }, s.margin?.let { tr("kenar $it", "margin $it", "margen $it") }, s.padding?.let { tr("iç boşluk $it", "padding $it", "relleno $it") }, s.lineSpacing?.let { tr("satır $it", "line $it", "línea $it") },
).joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StyleEditor(app: OkurApp, type: StyleType, s: TextStyle, set: (TextStyle) -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NightLight()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ set(TextStyle()) }, Modifier.testTag("styleReset")) { Text(tr("Sıfırla", "Reset", "Restablecer")) }
                TextButton(close, Modifier.testTag("styleDone")) { Text(tr("Tamam", "OK", "Aceptar")) }
            }
            Surface(color = s.background?.let { hexColor(it) } ?: MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(tr("Örnek metin: çğıİöşü ${type.label}", "Sample text: ${type.label}", "Texto de ejemplo: ${type.label}"), Modifier.padding(((s.padding ?: 0.5f) * 14).dp),
                    color = s.color?.let { hexColor(it) } ?: MaterialTheme.colorScheme.onSurface,
                    fontSize = (16 * (s.size ?: 100) / 100f).sp,
                    fontStyle = if (s.italic == true) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (s.bold == true) FontWeight.Bold else FontWeight.Normal)
            }
            DropRow(tr("Font ailesi", "Font family", "Familia tipográfica"), listOf("") + app.fonts.families(), s.fontFamily.orEmpty(), { it.ifEmpty { tr("Varsayılan", "Default", "Predeterminado") } }) { set(s.copy(fontFamily = it.ifEmpty { null })) }
            Optional(tr("Yazı boyutu", "Font size", "Tamaño de letra"), s.size != null, { set(s.copy(size = if (it) 100 else null)) }) {
                StepRow(tr("Boyut (%)", "Size (%)", "Tamaño (%)"), (s.size ?: 100).toFloat(), 50f..250f, 5f, { tr("%${it.toInt()}", "${it.toInt()}%", "${it.toInt()} %") }) { set(s.copy(size = it.toInt())) }
            }
            ChoiceRow(tr("Font stili", "Font style", "Estilo de letra"), listOf(null, false, true), s.italic, { when (it) { null -> tr("Varsayılan", "Default", "Predeterminado"); false -> tr("Dik", "Upright", "Redonda"); else -> tr("İtalik", "Italic", "Cursiva") } }) { set(s.copy(italic = it)) }
            ChoiceRow(tr("Font kalınlığı", "Font weight", "Grosor de letra"), listOf(null, false, true), s.bold, { when (it) { null -> tr("Varsayılan", "Default", "Predeterminado"); false -> "Normal"; else -> tr("Kalın", "Bold", "Negrita") } }) { set(s.copy(bold = it)) }
            ColorRow(tr("Yazı rengi", "Text color", "Color del texto"), s.color.orEmpty(), { set(s.copy(color = it)) }, { set(s.copy(color = null)) })
            ColorRow(tr("Arka plan", "Background", "Fondo"), s.background.orEmpty(), { set(s.copy(background = it)) }, { set(s.copy(background = null)) })
            ChoiceRow(tr("Hizalama", "Alignment", "Alineación"), listOf(null) + Align.entries, s.align, { it?.let(::alignName) ?: tr("Varsayılan", "Default", "Predeterminado") }) { set(s.copy(align = it)) }
            Optional(tr("Dış boşluk (margin)", "Margin", "Margen"), s.margin != null, { set(s.copy(margin = if (it) 0.5f else null)) }) {
                StepRow("Margin", s.margin ?: 0f, 0f..4f, 0.25f, { "$it em" }) { set(s.copy(margin = it)) }
            }
            Optional(tr("İç boşluk (padding)", "Padding", "Relleno"), s.padding != null, { set(s.copy(padding = if (it) 0.25f else null)) }) {
                StepRow("Padding", s.padding ?: 0f, 0f..3f, 0.25f, { "$it em" }) { set(s.copy(padding = it)) }
            }
            Optional(tr("Satır aralığı", "Line spacing", "Interlineado"), s.lineSpacing != null, { set(s.copy(lineSpacing = if (it) 1.5f else null)) }) {
                StepRow(tr("Aralık", "Spacing", "Espaciado"), s.lineSpacing ?: 1.5f, 1f..3f, 0.1f, { "%.1f".format(it) }) { set(s.copy(lineSpacing = it)) }
            }
        }
    }
}

@Composable
private fun Optional(label: String, enabled: Boolean, onToggle: (Boolean) -> Unit, content: @Composable () -> Unit) {
    SwitchRow(label, enabled, onToggle)
    if (enabled) content()
}

/** Global defaults, reached from the library. */
@Composable
fun GlobalSettingsScreen(app: OkurApp, onBack: () -> Unit) {
    var config by remember { mutableStateOf<ReadingConfig?>(null) }
    LaunchedEffect(Unit) { config = app.prefs.config.first() }
    val current = config ?: return
    AdvancedSettings(app, current, { config = it; app.scope.launch { app.prefs.setConfig(it) } }, perBook = null, onPerBook = {}, onClose = onBack)
}
