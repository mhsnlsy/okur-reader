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

private val tabs get() = listOf(tr("Sayfa", "Page"), tr("Yazı", "Text"), tr("Renkler", "Colors"), tr("Gezinme", "Navigation"), tr("Metin stilleri", "Text styles"))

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
                title = { Column { Text(tr("Gelişmiş ayarlar", "Advanced settings")); Text(if (perBook == true) tr("Yalnız bu kitap", "This book only") else tr("Genel varsayılanlar", "General defaults"), style = MaterialTheme.typography.bodySmall) } },
                navigationIcon = { IconButton(onClose, Modifier.testTag("closeSettings")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Geri", "Back")) } },
                actions = {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Profiller ve sıfırlama", "Profiles and reset")) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(tr("Tema profili olarak kaydet", "Save as theme profile")) }, { menu = false; saving = true })
                        profiles.forEach { p ->
                            DropdownMenuItem({ Text(tr("Uygula: ${p.name}", "Apply: ${p.name}")) }, { menu = false; readingConfig(p.config)?.let(onChange) },
                                trailingIcon = { IconButton({ app.scope.launch { app.db.dao().delete(p) } }) { Icon(Icons.Default.Delete, tr("${p.name} profilini sil", "Delete profile ${p.name}")) } })
                        }
                        if (perBook == null) DropdownMenuItem({ Text(tr("Tüm kitaplara özel ayarları sil", "Delete all per-book settings")) }, { menu = false; app.scope.launch { app.db.dao().clearAllBookConfigs() } })
                        DropdownMenuItem({ Text(tr("Ayarları sıfırla", "Reset settings")) }, { menu = false; resetting = true })
                    }
                },
            )
            if (perBook != null) Box(Modifier.padding(horizontal = 16.dp)) { SwitchRow(tr("Bu kitaba özel ayarlar", "Settings for this book only"), perBook, onPerBook) }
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
        AlertDialog({ saving = false }, title = { Text(tr("Tema profili", "Theme profile")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(tr("Profil adı", "Profile name")) }, singleLine = true) },
            confirmButton = {
                TextButton({ val n = name.trim(); saving = false; app.scope.launch { app.db.dao().insert(ThemeProfile(name = n, config = config.toJson())) } },
                    enabled = name.isNotBlank()) { Text(tr("Kaydet", "Save")) }
            }, dismissButton = { TextButton({ saving = false }) { Text(tr("Vazgeç", "Cancel")) } })
    }
    if (resetting) AlertDialog({ resetting = false }, title = { Text(tr("Ayarlar sıfırlansın mı?", "Reset settings?")) },
        text = { Text(tr("Sayfa, yazı, renk, gezinme çubuğu ve metin stili ayarlarının tümü varsayılana döner.", "All page, text, color, navigation bar and text style settings go back to their defaults.")) },
        confirmButton = { TextButton({ resetting = false; onChange(ReadingConfig()) }) { Text(tr("Sıfırla", "Reset")) } },
        dismissButton = { TextButton({ resetting = false }) { Text(tr("Vazgeç", "Cancel")) } })
}

@Composable
private fun PageTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section(tr("Sayfa çevirme", "Page turning")) {
        ChoiceRow(tr("Geçiş efekti", "Transition effect"), Effect.entries, r.effect, { mapOf(Effect.CURL to "Curl", Effect.SLIDE to "Slide", Effect.FADE to "Fade", Effect.NONE to "None").getValue(it) }) { set(r.copy(effect = it)) }
        ChoiceRow(tr("Animasyon hızı", "Animation speed"), Speed.entries, r.speed, { mapOf(Speed.SLOW to tr("Yavaş", "Slow"), Speed.NORMAL to "Normal", Speed.FAST to tr("Hızlı", "Fast")).getValue(it) }) { set(r.copy(speed = it)) }
        ChoiceRow(tr("Sayfa değiştirme yöntemi", "How to turn pages"), ScrollType.entries, r.scrollType, { mapOf(ScrollType.TAP to tr("Dokunarak", "Tap"), ScrollType.SWIPE to tr("Kaydırarak", "Swipe"), ScrollType.BOTH to tr("İkisi de", "Both")).getValue(it) }) { set(r.copy(scrollType = it)) }
    }
    Section(tr("Davranış", "Behavior")) {
        SwitchRow(tr("Ekran uykuya geçmesin", "Keep the screen on"), r.keepScreenOn, { set(r.copy(keepScreenOn = it)) })
        SwitchRow(tr("Ses tuşlarıyla sayfa çevir", "Turn pages with the volume keys"), r.volumeKeys, { set(r.copy(volumeKeys = it)) })
    }
    Section(tr("Kenar boşlukları", "Margins")) {
        StepRow(tr("Sol kenar", "Left margin"), r.marginLeft.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginLeft = it.toInt())) }
        StepRow(tr("Sağ kenar", "Right margin"), r.marginRight.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginRight = it.toInt())) }
        StepRow(tr("Üst kenar", "Top margin"), r.marginTop.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginTop = it.toInt())) }
        StepRow(tr("Alt kenar", "Bottom margin"), r.marginBottom.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginBottom = it.toInt())) }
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
            message = if (n > 0) tr("$n font eklendi", "${plural(n, "font")} added") else tr("Geçerli TTF veya OTF dosyası bulunamadı", "No valid TTF or OTF file found"); version++
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch {
            val n = withContext(Dispatchers.IO) { app.fonts.addFontFolder(uri) }
            message = if (n > 0) tr("$n font eklendi", "${plural(n, "font")} added") else tr("Klasörde TTF veya OTF bulunamadı", "No TTF or OTF file in the folder"); version++
        }
    }

    Section(tr("Font klasörü", "Font folder")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text(tr("Font klasörü seç", "Choose font folder")) }
            OutlinedButton({ file.launch(arrayOf("*/*")) }) { Text(tr("Font dosyası ekle", "Add font file")) }
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        remember(version) { app.fonts.userFamilies() }.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f, Modifier.weight(1f))
                IconButton({ app.fonts.removeFamily(f); version++; if (r.fontFamily == f) set(r.copy(fontFamily = "Literata")) }) { Icon(Icons.Default.Delete, tr("$f fontunu sil", "Delete font $f")) }
            }
        }
    }
    Section(tr("Kitabın kendi stili (CSS)", "The book's own style (CSS)")) {
        SwitchRow(tr("Kitabın EPUB CSS stillerini kullan", "Use the book's EPUB CSS styles"), r.useBookCss, { set(r.copy(useBookCss = it)) })
        if (r.useBookCss) ChoiceRow(tr("Çakışmada öncelik", "When they conflict, use"), listOf(true, false), r.userOverridesBook, { if (it) tr("Benim ayarlarım", "My settings") else tr("Kitabın CSS'i", "The book's CSS") }) { set(r.copy(userOverridesBook = it)) }
    }
    Section(tr("Yazı", "Text")) {
        DropRow(tr("Font ailesi", "Font family"), families, r.fontFamily, { it }) { set(r.copy(fontFamily = it)) }
        ChoiceRow(tr("Font stili", "Font style"), FontVariant.entries, r.fontVariant, { mapOf(FontVariant.REGULAR to "Regular", FontVariant.BOLD to "Bold", FontVariant.ITALIC to "Italic", FontVariant.BOLD_ITALIC to "Bold Italic").getValue(it) }) { set(r.copy(fontVariant = it)) }
        StepRow(tr("Yazı boyutu", "Font size"), r.fontSize.toFloat(), 10f..48f, 1f, { "${it.toInt()}" }) { set(r.copy(fontSize = it.toInt())) }
        StepRow(tr("Satır aralığı", "Line spacing"), r.lineSpacing, 1f..2.6f, 0.05f, { "%.2f".format(it) }) { set(r.copy(lineSpacing = it)) }
        StepRow(tr("Paragraf aralığı", "Paragraph spacing"), r.paragraphSpacing, 0f..2f, 0.05f, { "%.2f em".format(it) }) { set(r.copy(paragraphSpacing = it)) }
        StepRow(tr("İlk satır girintisi", "First line indent"), r.firstLineIndent, 0f..4f, 0.2f, { "%.1f em".format(it) }) { set(r.copy(firstLineIndent = it)) }
        ChoiceRow(tr("Hizalama", "Alignment"), Align.entries, r.align, { alignName(it) }) { set(r.copy(align = it)) }
        SwitchRow(tr("Heceleme (hyphenation)", "Hyphenation"), r.hyphenation, { set(r.copy(hyphenation = it)) })
    }
}

fun alignName(a: Align) = when (a) { Align.LEFT -> tr("Sol", "Left"); Align.CENTER -> tr("Orta", "Center"); Align.RIGHT -> tr("Sağ", "Right"); Align.JUSTIFY -> tr("İki yana", "Justify") }
fun themeName(t: Theme) = when (t) { Theme.DAY -> "Day"; Theme.SEPIA -> "Sepia"; Theme.NIGHT -> "Night"; Theme.SOLID -> tr("Düz renk", "Solid color"); Theme.IMAGE -> tr("Görsel", "Image") }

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
    Section(tr("Arka plan görselleri", "Background images")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text(tr("Arka plan klasörü", "Background folder")) }
            OutlinedButton({ file.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }) { Text(tr("Görsel ekle", "Add image")) }
        }
    }
    Section(tr("Arka plan", "Background")) {
        ChoiceRow("", Theme.entries, r.theme, ::themeName) { t ->
            set(r.copy(theme = t, backgroundImage = if (t == Theme.IMAGE && r.backgroundImage.isEmpty()) images.firstOrNull().orEmpty() else r.backgroundImage))
        }
        if (r.theme == Theme.IMAGE) {
            if (images.isEmpty()) Text(tr("Önce bir JPG, PNG veya WebP görseli ekle.", "Add a JPG, PNG or WebP image first."), style = MaterialTheme.typography.bodySmall)
            else DropRow(tr("Arka plan görseli", "Background image"), images, r.backgroundImage.ifEmpty { images.first() }, { it }) { set(r.copy(backgroundImage = it)) }
        }
    }
    val p = r.palette
    val d = Palette.default(r.theme)
    Section(tr("Renkler · ${themeName(r.theme)}", "Colors · ${themeName(r.theme)}")) {
        ColorRow(tr("Arka plan rengi", "Background color"), p.background, { set(r.withPalette(p.withBackground(it))) })
        ColorRow(tr("Metin rengi", "Text color"), p.text, { set(r.withPalette(p.copy(text = it))) }, { set(r.withPalette(p.copy(text = d.text))) })
        ColorRow(tr("Arama sonucu", "Search result"), p.search, { set(r.withPalette(p.copy(search = it))) }, { set(r.withPalette(p.copy(search = d.search))) })
        ColorRow(tr("Bağlantı", "Link"), p.link, { set(r.withPalette(p.copy(link = it))) }, { set(r.withPalette(p.copy(link = d.link))) })
        ColorRow(tr("Ziyaret edilmiş bağlantı", "Visited link"), p.visited, { set(r.withPalette(p.copy(visited = it))) }, { set(r.withPalette(p.copy(visited = d.visited))) })
        ColorRow(tr("Seçim arka planı", "Selection background"), p.selection, { set(r.withPalette(p.copy(selection = it))) }, { set(r.withPalette(p.copy(selection = d.selection))) })
        if (contrast(p.background, p.text) < 3.0) Text(tr("Uyarı: metin ile arka plan arasındaki karşıtlık düşük.", "Warning: low contrast between text and background."), color = MaterialTheme.colorScheme.error)
        TextButton({ set(r.copy(palettes = r.palettes - r.theme)) }) { Text(tr("Bu temanın renklerini sıfırla", "Reset this theme's colors")) }
    }
}

@Composable
private fun NavigationTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section(tr("Sayfa gezinme çubuğu", "Page navigation bar")) {
        SwitchRow(tr("Sayfa gezinme çubuğunu göster", "Show the page navigation bar"), r.showNavBar, { set(r.copy(showNavBar = it)) })
        StepRow(tr("Gezinme çubuğu yüksekliği", "Navigation bar height"), r.navBarHeight.toFloat(), 20f..64f, 2f, { "${it.toInt()} dp" }) { set(r.copy(navBarHeight = it.toInt())) }
    }
    Section(tr("İlerleme çizgisi", "Progress line")) {
        SwitchRow(tr("Okuma ilerleme çubuğunu göster", "Show the reading progress bar"), r.showProgress, { set(r.copy(showProgress = it)) })
        StepRow(tr("İlerleme çubuğu yüksekliği", "Progress bar height"), r.progressHeight.toFloat(), 1f..16f, 1f, { "${it.toInt()} dp" }) { set(r.copy(progressHeight = it.toInt())) }
        ColorRow(tr("İlerleme çubuğu rengi", "Progress bar color"), r.progressColor, { set(r.copy(progressColor = it)) }, { set(r.copy(progressColor = ReaderSettings().progressColor)) })
        ColorRow(tr("Çubuk metin rengi", "Bar text color"), r.navTextColor, { set(r.copy(navTextColor = it)) }, { set(r.copy(navTextColor = "")) })
        ChoiceRow(tr("Gösterge türü", "Indicator"), Indicator.entries, r.indicator, { mapOf(Indicator.PAGES to tr("Sayfa", "Page"), Indicator.PERCENT to tr("Yüzde", "Percent"), Indicator.CHAPTERS to tr("Bölüm", "Chapter")).getValue(it) }) { set(r.copy(indicator = it)) }
        SwitchRow(tr("Bölüm işaretleri", "Chapter marks"), r.chapterMarks, { set(r.copy(chapterMarks = it)) })
        SwitchRow(tr("Saat", "Clock"), r.showTime, { set(r.copy(showTime = it)) })
        SwitchRow(tr("Pil seviyesi", "Battery level"), r.showBattery, { set(r.copy(showBattery = it)) })
        SwitchRow(tr("Sayfa numarası", "Page number"), r.showPageNumbers, { set(r.copy(showPageNumbers = it)) })
    }
}

@Composable
private fun TextStylesTab(app: OkurApp, config: ReadingConfig, onChange: (ReadingConfig) -> Unit) {
    var editing by remember { mutableStateOf<StyleType?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("styleList")) {
        item {
            Text(tr("Her metin türü ayrı ayrı biçimlendirilir. Ayarlanmayan özellikler kitabın ve genel yazı ayarlarının değerini korur.", "Each kind of text is formatted separately. Anything you don't set keeps the value from the book and the general text settings."),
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
    s.fontFamily, s.size?.let { tr("%$it", "$it%") }, s.italic?.let { if (it) tr("italik", "italic") else tr("dik", "upright") }, s.bold?.let { if (it) tr("kalın", "bold") else "normal" },
    s.color, s.background?.let { tr("zemin $it", "background $it") }, s.align?.let { alignName(it) }, s.margin?.let { tr("kenar $it", "margin $it") }, s.padding?.let { tr("iç boşluk $it", "padding $it") }, s.lineSpacing?.let { tr("satır $it", "line $it") },
).joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StyleEditor(app: OkurApp, type: StyleType, s: TextStyle, set: (TextStyle) -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NightLight()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ set(TextStyle()) }, Modifier.testTag("styleReset")) { Text(tr("Sıfırla", "Reset")) }
                TextButton(close, Modifier.testTag("styleDone")) { Text(tr("Tamam", "OK")) }
            }
            Surface(color = s.background?.let { hexColor(it) } ?: MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(tr("Örnek metin: çğıİöşü ${type.label}", "Sample text: ${type.label}"), Modifier.padding(((s.padding ?: 0.5f) * 14).dp),
                    color = s.color?.let { hexColor(it) } ?: MaterialTheme.colorScheme.onSurface,
                    fontSize = (16 * (s.size ?: 100) / 100f).sp,
                    fontStyle = if (s.italic == true) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (s.bold == true) FontWeight.Bold else FontWeight.Normal)
            }
            DropRow(tr("Font ailesi", "Font family"), listOf("") + app.fonts.families(), s.fontFamily.orEmpty(), { it.ifEmpty { tr("Varsayılan", "Default") } }) { set(s.copy(fontFamily = it.ifEmpty { null })) }
            Optional(tr("Yazı boyutu", "Font size"), s.size != null, { set(s.copy(size = if (it) 100 else null)) }) {
                StepRow(tr("Boyut (%)", "Size (%)"), (s.size ?: 100).toFloat(), 50f..250f, 5f, { tr("%${it.toInt()}", "${it.toInt()}%") }) { set(s.copy(size = it.toInt())) }
            }
            ChoiceRow(tr("Font stili", "Font style"), listOf(null, false, true), s.italic, { when (it) { null -> tr("Varsayılan", "Default"); false -> tr("Dik", "Upright"); else -> tr("İtalik", "Italic") } }) { set(s.copy(italic = it)) }
            ChoiceRow(tr("Font kalınlığı", "Font weight"), listOf(null, false, true), s.bold, { when (it) { null -> tr("Varsayılan", "Default"); false -> "Normal"; else -> tr("Kalın", "Bold") } }) { set(s.copy(bold = it)) }
            ColorRow(tr("Yazı rengi", "Text color"), s.color.orEmpty(), { set(s.copy(color = it)) }, { set(s.copy(color = null)) })
            ColorRow(tr("Arka plan", "Background"), s.background.orEmpty(), { set(s.copy(background = it)) }, { set(s.copy(background = null)) })
            ChoiceRow(tr("Hizalama", "Alignment"), listOf(null) + Align.entries, s.align, { it?.let(::alignName) ?: tr("Varsayılan", "Default") }) { set(s.copy(align = it)) }
            Optional(tr("Dış boşluk (margin)", "Margin"), s.margin != null, { set(s.copy(margin = if (it) 0.5f else null)) }) {
                StepRow("Margin", s.margin ?: 0f, 0f..4f, 0.25f, { "$it em" }) { set(s.copy(margin = it)) }
            }
            Optional(tr("İç boşluk (padding)", "Padding"), s.padding != null, { set(s.copy(padding = if (it) 0.25f else null)) }) {
                StepRow("Padding", s.padding ?: 0f, 0f..3f, 0.25f, { "$it em" }) { set(s.copy(padding = it)) }
            }
            Optional(tr("Satır aralığı", "Line spacing"), s.lineSpacing != null, { set(s.copy(lineSpacing = if (it) 1.5f else null)) }) {
                StepRow(tr("Aralık", "Spacing"), s.lineSpacing ?: 1.5f, 1f..3f, 0.1f, { "%.1f".format(it) }) { set(s.copy(lineSpacing = it)) }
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
