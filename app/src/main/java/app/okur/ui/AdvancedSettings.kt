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

private val tabs = listOf("Sayfa", "Yazı", "Renkler", "Gezinme", "Metin stilleri")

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
                title = { Column { Text("Gelişmiş ayarlar"); Text(if (perBook == true) "Yalnız bu kitap" else "Genel varsayılanlar", style = MaterialTheme.typography.bodySmall) } },
                navigationIcon = { IconButton(onClose, Modifier.testTag("closeSettings")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } },
                actions = {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Profiller ve sıfırlama") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Tema profili olarak kaydet") }, { menu = false; saving = true })
                        profiles.forEach { p ->
                            DropdownMenuItem({ Text("Uygula: ${p.name}") }, { menu = false; readingConfig(p.config)?.let(onChange) },
                                trailingIcon = { IconButton({ app.scope.launch { app.db.dao().delete(p) } }) { Icon(Icons.Default.Delete, "${p.name} profilini sil") } })
                        }
                        if (perBook == null) DropdownMenuItem({ Text("Tüm kitaplara özel ayarları sil") }, { menu = false; app.scope.launch { app.db.dao().clearAllBookConfigs() } })
                        DropdownMenuItem({ Text("Ayarları sıfırla") }, { menu = false; resetting = true })
                    }
                },
            )
            if (perBook != null) Box(Modifier.padding(horizontal = 16.dp)) { SwitchRow("Bu kitaba özel ayarlar", perBook, onPerBook) }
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
        AlertDialog({ saving = false }, title = { Text("Tema profili") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Profil adı") }, singleLine = true) },
            confirmButton = {
                TextButton({ val n = name.trim(); saving = false; app.scope.launch { app.db.dao().insert(ThemeProfile(name = n, config = config.toJson())) } },
                    enabled = name.isNotBlank()) { Text("Kaydet") }
            }, dismissButton = { TextButton({ saving = false }) { Text("Vazgeç") } })
    }
    if (resetting) AlertDialog({ resetting = false }, title = { Text("Ayarlar sıfırlansın mı?") },
        text = { Text("Sayfa, yazı, renk, gezinme çubuğu ve metin stili ayarlarının tümü varsayılana döner.") },
        confirmButton = { TextButton({ resetting = false; onChange(ReadingConfig()) }) { Text("Sıfırla") } },
        dismissButton = { TextButton({ resetting = false }) { Text("Vazgeç") } })
}

@Composable
private fun PageTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section("Sayfa çevirme") {
        ChoiceRow("Geçiş efekti", Effect.entries, r.effect, { mapOf(Effect.CURL to "Curl", Effect.SLIDE to "Slide", Effect.FADE to "Fade", Effect.NONE to "None").getValue(it) }) { set(r.copy(effect = it)) }
        ChoiceRow("Animasyon hızı", Speed.entries, r.speed, { mapOf(Speed.SLOW to "Yavaş", Speed.NORMAL to "Normal", Speed.FAST to "Hızlı").getValue(it) }) { set(r.copy(speed = it)) }
        ChoiceRow("Sayfa değiştirme yöntemi", ScrollType.entries, r.scrollType, { mapOf(ScrollType.TAP to "Dokunarak", ScrollType.SWIPE to "Kaydırarak", ScrollType.BOTH to "İkisi de").getValue(it) }) { set(r.copy(scrollType = it)) }
    }
    Section("Davranış") {
        SwitchRow("Ekran uykuya geçmesin", r.keepScreenOn, { set(r.copy(keepScreenOn = it)) })
        SwitchRow("Ses tuşlarıyla sayfa çevir", r.volumeKeys, { set(r.copy(volumeKeys = it)) })
    }
    Section("Kenar boşlukları") {
        StepRow("Sol kenar", r.marginLeft.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginLeft = it.toInt())) }
        StepRow("Sağ kenar", r.marginRight.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginRight = it.toInt())) }
        StepRow("Üst kenar", r.marginTop.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginTop = it.toInt())) }
        StepRow("Alt kenar", r.marginBottom.toFloat(), 0f..96f, 2f, { "${it.toInt()} dp" }) { set(r.copy(marginBottom = it.toInt())) }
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
            message = if (n > 0) "$n font eklendi" else "Geçerli TTF veya OTF dosyası bulunamadı"; version++
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch {
            val n = withContext(Dispatchers.IO) { app.fonts.addFontFolder(uri) }
            message = if (n > 0) "$n font eklendi" else "Klasörde TTF veya OTF bulunamadı"; version++
        }
    }

    Section("Font klasörü") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text("Font klasörü seç") }
            OutlinedButton({ file.launch(arrayOf("*/*")) }) { Text("Font dosyası ekle") }
        }
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        remember(version) { app.fonts.userFamilies() }.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f, Modifier.weight(1f))
                IconButton({ app.fonts.removeFamily(f); version++; if (r.fontFamily == f) set(r.copy(fontFamily = "Literata")) }) { Icon(Icons.Default.Delete, "$f fontunu sil") }
            }
        }
    }
    Section("Kitabın kendi stili (CSS)") {
        SwitchRow("Kitabın EPUB CSS stillerini kullan", r.useBookCss, { set(r.copy(useBookCss = it)) })
        if (r.useBookCss) ChoiceRow("Çakışmada öncelik", listOf(true, false), r.userOverridesBook, { if (it) "Benim ayarlarım" else "Kitabın CSS'i" }) { set(r.copy(userOverridesBook = it)) }
    }
    Section("Yazı") {
        DropRow("Font ailesi", families, r.fontFamily, { it }) { set(r.copy(fontFamily = it)) }
        ChoiceRow("Font stili", FontVariant.entries, r.fontVariant, { mapOf(FontVariant.REGULAR to "Regular", FontVariant.BOLD to "Bold", FontVariant.ITALIC to "Italic", FontVariant.BOLD_ITALIC to "Bold Italic").getValue(it) }) { set(r.copy(fontVariant = it)) }
        StepRow("Yazı boyutu", r.fontSize.toFloat(), 10f..48f, 1f, { "${it.toInt()}" }) { set(r.copy(fontSize = it.toInt())) }
        StepRow("Satır aralığı", r.lineSpacing, 1f..2.6f, 0.05f, { "%.2f".format(it) }) { set(r.copy(lineSpacing = it)) }
        StepRow("Paragraf aralığı", r.paragraphSpacing, 0f..2f, 0.05f, { "%.2f em".format(it) }) { set(r.copy(paragraphSpacing = it)) }
        StepRow("İlk satır girintisi", r.firstLineIndent, 0f..4f, 0.2f, { "%.1f em".format(it) }) { set(r.copy(firstLineIndent = it)) }
        ChoiceRow("Hizalama", Align.entries, r.align, { alignName(it) }) { set(r.copy(align = it)) }
        SwitchRow("Heceleme (hyphenation)", r.hyphenation, { set(r.copy(hyphenation = it)) })
    }
}

fun alignName(a: Align) = when (a) { Align.LEFT -> "Sol"; Align.CENTER -> "Orta"; Align.RIGHT -> "Sağ"; Align.JUSTIFY -> "İki yana" }
fun themeName(t: Theme) = when (t) { Theme.DAY -> "Day"; Theme.SEPIA -> "Sepia"; Theme.NIGHT -> "Night"; Theme.SOLID -> "Düz renk"; Theme.IMAGE -> "Görsel" }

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
    Section("Arka plan görselleri") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text("Arka plan klasörü") }
            OutlinedButton({ file.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }) { Text("Görsel ekle") }
        }
    }
    Section("Arka plan") {
        ChoiceRow("", Theme.entries, r.theme, ::themeName) { t ->
            set(r.copy(theme = t, backgroundImage = if (t == Theme.IMAGE && r.backgroundImage.isEmpty()) images.firstOrNull().orEmpty() else r.backgroundImage))
        }
        if (r.theme == Theme.IMAGE) {
            if (images.isEmpty()) Text("Önce bir JPG, PNG veya WebP görseli ekle.", style = MaterialTheme.typography.bodySmall)
            else DropRow("Arka plan görseli", images, r.backgroundImage.ifEmpty { images.first() }, { it }) { set(r.copy(backgroundImage = it)) }
        }
    }
    val p = r.palette
    val d = Palette.default(r.theme)
    Section("Renkler · ${themeName(r.theme)}") {
        ColorRow("Arka plan rengi", p.background, { set(r.withPalette(p.withBackground(it))) })
        ColorRow("Metin rengi", p.text, { set(r.withPalette(p.copy(text = it))) }, { set(r.withPalette(p.copy(text = d.text))) })
        ColorRow("Arama sonucu", p.search, { set(r.withPalette(p.copy(search = it))) }, { set(r.withPalette(p.copy(search = d.search))) })
        ColorRow("Bağlantı", p.link, { set(r.withPalette(p.copy(link = it))) }, { set(r.withPalette(p.copy(link = d.link))) })
        ColorRow("Ziyaret edilmiş bağlantı", p.visited, { set(r.withPalette(p.copy(visited = it))) }, { set(r.withPalette(p.copy(visited = d.visited))) })
        ColorRow("Seçim arka planı", p.selection, { set(r.withPalette(p.copy(selection = it))) }, { set(r.withPalette(p.copy(selection = d.selection))) })
        if (contrast(p.background, p.text) < 3.0) Text("Uyarı: metin ile arka plan arasındaki karşıtlık düşük.", color = MaterialTheme.colorScheme.error)
        TextButton({ set(r.copy(palettes = r.palettes - r.theme)) }) { Text("Bu temanın renklerini sıfırla") }
    }
}

@Composable
private fun NavigationTab(r: ReaderSettings, set: (ReaderSettings) -> Unit) {
    Section("Sayfa gezinme çubuğu") {
        SwitchRow("Sayfa gezinme çubuğunu göster", r.showNavBar, { set(r.copy(showNavBar = it)) })
        StepRow("Gezinme çubuğu yüksekliği", r.navBarHeight.toFloat(), 20f..64f, 2f, { "${it.toInt()} dp" }) { set(r.copy(navBarHeight = it.toInt())) }
    }
    Section("İlerleme çizgisi") {
        SwitchRow("Okuma ilerleme çubuğunu göster", r.showProgress, { set(r.copy(showProgress = it)) })
        StepRow("İlerleme çubuğu yüksekliği", r.progressHeight.toFloat(), 1f..16f, 1f, { "${it.toInt()} dp" }) { set(r.copy(progressHeight = it.toInt())) }
        ColorRow("İlerleme çubuğu rengi", r.progressColor, { set(r.copy(progressColor = it)) }, { set(r.copy(progressColor = ReaderSettings().progressColor)) })
        ColorRow("Çubuk metin rengi", r.navTextColor, { set(r.copy(navTextColor = it)) }, { set(r.copy(navTextColor = "")) })
        ChoiceRow("Gösterge türü", Indicator.entries, r.indicator, { mapOf(Indicator.PAGES to "Sayfa", Indicator.PERCENT to "Yüzde", Indicator.CHAPTERS to "Bölüm").getValue(it) }) { set(r.copy(indicator = it)) }
        SwitchRow("Bölüm işaretleri", r.chapterMarks, { set(r.copy(chapterMarks = it)) })
        SwitchRow("Saat", r.showTime, { set(r.copy(showTime = it)) })
        SwitchRow("Pil seviyesi", r.showBattery, { set(r.copy(showBattery = it)) })
        SwitchRow("Sayfa numarası", r.showPageNumbers, { set(r.copy(showPageNumbers = it)) })
    }
}

@Composable
private fun TextStylesTab(app: OkurApp, config: ReadingConfig, onChange: (ReadingConfig) -> Unit) {
    var editing by remember { mutableStateOf<StyleType?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("styleList")) {
        item {
            Text("Her metin türü ayrı ayrı biçimlendirilir. Ayarlanmayan özellikler kitabın ve genel yazı ayarlarının değerini korur.",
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
    s.fontFamily, s.size?.let { "%$it" }, s.italic?.let { if (it) "italik" else "dik" }, s.bold?.let { if (it) "kalın" else "normal" },
    s.color, s.background?.let { "zemin $it" }, s.align?.let { alignName(it) }, s.margin?.let { "kenar $it" }, s.padding?.let { "iç boşluk $it" }, s.lineSpacing?.let { "satır $it" },
).joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StyleEditor(app: OkurApp, type: StyleType, s: TextStyle, set: (TextStyle) -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        NightLight()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ set(TextStyle()) }, Modifier.testTag("styleReset")) { Text("Sıfırla") }
                TextButton(close, Modifier.testTag("styleDone")) { Text("Tamam") }
            }
            Surface(color = s.background?.let { hexColor(it) } ?: MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Örnek metin: çğıİöşü ${type.label}", Modifier.padding(((s.padding ?: 0.5f) * 14).dp),
                    color = s.color?.let { hexColor(it) } ?: MaterialTheme.colorScheme.onSurface,
                    fontSize = (16 * (s.size ?: 100) / 100f).sp,
                    fontStyle = if (s.italic == true) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (s.bold == true) FontWeight.Bold else FontWeight.Normal)
            }
            DropRow("Font ailesi", listOf("") + app.fonts.families(), s.fontFamily.orEmpty(), { it.ifEmpty { "Varsayılan" } }) { set(s.copy(fontFamily = it.ifEmpty { null })) }
            Optional("Yazı boyutu", s.size != null, { set(s.copy(size = if (it) 100 else null)) }) {
                StepRow("Boyut (%)", (s.size ?: 100).toFloat(), 50f..250f, 5f, { "%${it.toInt()}" }) { set(s.copy(size = it.toInt())) }
            }
            ChoiceRow("Font stili", listOf(null, false, true), s.italic, { when (it) { null -> "Varsayılan"; false -> "Dik"; else -> "İtalik" } }) { set(s.copy(italic = it)) }
            ChoiceRow("Font kalınlığı", listOf(null, false, true), s.bold, { when (it) { null -> "Varsayılan"; false -> "Normal"; else -> "Kalın" } }) { set(s.copy(bold = it)) }
            ColorRow("Yazı rengi", s.color.orEmpty(), { set(s.copy(color = it)) }, { set(s.copy(color = null)) })
            ColorRow("Arka plan", s.background.orEmpty(), { set(s.copy(background = it)) }, { set(s.copy(background = null)) })
            ChoiceRow("Hizalama", listOf(null) + Align.entries, s.align, { it?.let(::alignName) ?: "Varsayılan" }) { set(s.copy(align = it)) }
            Optional("Dış boşluk (margin)", s.margin != null, { set(s.copy(margin = if (it) 0.5f else null)) }) {
                StepRow("Margin", s.margin ?: 0f, 0f..4f, 0.25f, { "$it em" }) { set(s.copy(margin = it)) }
            }
            Optional("İç boşluk (padding)", s.padding != null, { set(s.copy(padding = if (it) 0.25f else null)) }) {
                StepRow("Padding", s.padding ?: 0f, 0f..3f, 0.25f, { "$it em" }) { set(s.copy(padding = it)) }
            }
            Optional("Satır aralığı", s.lineSpacing != null, { set(s.copy(lineSpacing = if (it) 1.5f else null)) }) {
                StepRow("Aralık", s.lineSpacing ?: 1.5f, 1f..3f, 0.1f, { "%.1f".format(it) }) { set(s.copy(lineSpacing = it)) }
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
