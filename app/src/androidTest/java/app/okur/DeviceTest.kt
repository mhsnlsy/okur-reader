package app.okur

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import app.okur.data.BookPlace
import app.okur.data.PdfSettings
import app.okur.data.ReadingStatus
import app.okur.engine.weave.WeavePlan
import app.okur.engine.weave.WovenBook
import app.okur.engine.places.PlaceNames
import app.okur.engine.*
import app.okur.reader.PdfColors
import app.okur.reader.PdfPageView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
private val app get() = instrumentation.targetContext.applicationContext as OkurApp
private val device get() = UiDevice.getInstance(instrumentation)
/** The emulator may run without hardware acceleration. */
private const val LONG = 120_000L

private fun importSample(name: String): Long = runBlocking {
    val f = File(app.cacheDir, name)
    instrumentation.context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
    val r = app.library.import(listOf(Uri.fromFile(f)))
    assertTrue("$name: ${r.errors}", r.errors.isEmpty())
    (r.added + r.duplicates).first()
}

private fun reset() = runBlocking {
    app.db.clearAllTables()
    app.prefs.setConfig(ReadingConfig())
    app.filesDir.resolve("books").listFiles()?.forEach { it.delete() }
}

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeviceTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() { device.wakeUp(); device.executeShellCommand("wm dismiss-keyguard"); reset() }
    }).around(compose)

    // ---------- helpers ----------

    private fun waitFor(what: String, millis: Long = LONG, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + millis
        while (SystemClock.elapsedRealtime() < end) {
            compose.waitForIdle()
            if (runCatching(condition).getOrDefault(false)) return
            SystemClock.sleep(300)
        }
        fail("zaman aşımı: $what | " + diagnose())
    }

    private fun diagnose(): String {
        runCatching { device.takeScreenshot(File(app.getExternalFilesDir(null), "failure.png")) }
        return runCatching {
            val webs = views().filterIsInstance<WebView>().joinToString { "alpha=${it.alpha} ${it.width}x${it.height} url=${onMain { it.url }} progress=${onMain { it.progress }}" }
            val page = if (web() == null) "-" else js("JSON.stringify([document.readyState, typeof window.MR, document.body&&document.body.className, document.body&&document.body.innerHTML.length, window.__errors])")
            "webs=[$webs] page=$page"
        }.getOrElse { "tanı alınamadı: $it" }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }

    private fun views(): List<View> = onMain {
        val out = ArrayList<View>()
        fun walk(v: View) { out.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
        walk(compose.activity.window.decorView)
        out
    }

    /** The visible page (the other WebView only counts pages). */
    private fun web(): WebView? = views().filterIsInstance<WebView>().firstOrNull { it.alpha == 1f }

    private fun js(script: String): String {
        val view = web() ?: error("WebView yok")
        val latch = CountDownLatch(1)
        var value = "null"
        instrumentation.runOnMainSync { view.evaluateJavascript(script) { value = it; latch.countDown() } }
        assertTrue("JavaScript yanıt vermedi", latch.await(60, TimeUnit.SECONDS))
        return value
    }

    private fun text(script: String) = JSONTokener(js(script)).nextValue().toString()
    private fun computed(selector: String, property: String) = text("(function(){var e=document.querySelector(${org.json.JSONObject.quote(selector)});return e?getComputedStyle(e)['$property']:'yok'})()")
    private fun state(key: String) = text("MR.state().$key").toInt()

    private fun openBook(title: String) {
        waitFor("kitaplıkta $title") { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(title).onLast().performClick()
    }

    private fun openReflow(sample: String = "test-epub3.epub", title: String = TITLE) {
        importSample(sample)
        openBook(title)
        waitReady()
    }

    private fun waitReady() = waitFor("sayfa hazır") { web() != null && js("window.MR && document.body.classList.contains('mr-on')") == "true" }

    private fun setConfig(change: (ReadingConfig) -> ReadingConfig) = runBlocking { app.prefs.setConfig(change(app.prefs.config.first())) }

    private fun showToolbar() {
        compose.waitForIdle()
        onView(0.5f)
        waitFor("araç çubuğu") { compose.onAllNodesWithTag("back").fetchSemanticsNodes().isNotEmpty() }
    }

    /** A real touch on the reading area, at a fraction of its width. */
    private fun pageUrl(): String { val w = web()!!; return onMain { w.url }.orEmpty() }

    private fun onView(x: Float, y: Float = 0.5f) {
        val view = web() ?: views().filterIsInstance<PdfPageView>().first()
        val at = IntArray(2)
        onMain { view.getLocationOnScreen(at) }
        device.click(at[0] + (view.width * x).toInt(), at[1] + (view.height * y).toInt())
    }

    private fun tag(t: String) = compose.onNodeWithTag(t)
    private fun exists(t: String) = compose.onAllNodesWithTag(t).fetchSemanticsNodes().isNotEmpty()

    private fun screenshot(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(1500)
        device.takeScreenshot(File(app.getExternalFilesDir(null), "$name.png"))
    }

    private fun goToChapter(title: String) {
        showToolbar()
        tag("toc").performClick()
        waitFor("içindekiler") { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(title).onLast().performClick()
        waitReady()
        waitFor(title) { js("MR.text()").contains(title) }
    }

    // ---------- the 20 required checks ----------

    @Test fun t01_epubOpens() {
        openReflow()
        assertTrue(views().filterIsInstance<WebView>().isNotEmpty())
        screenshot("01-epub-kapak")
        goToChapter("Birinci Bölüm")
        screenshot("01-epub-bolum")
    }

    @Test fun t02_mobiOpens() {
        for (sample in listOf("test-mobi6.mobi", "test-kf8.mobi", "test-both.mobi")) {
            reset()
            openReflow(sample)
            goToChapter("Birinci Bölüm")
            assertTrue(sample, text("MR.text()").contains("Birinci Bölüm"))
            screenshot("02-" + sample.substringBefore('.'))
            showToolbar()
            tag("back").performClick()
        }
    }

    private fun pdfView() = views().filterIsInstance<PdfPageView>().first()
    private fun snapshot(view: View): Bitmap = onMain { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) } }
    private fun colorCount(b: Bitmap, match: (Int) -> Boolean): Int {
        var n = 0
        for (x in 0 until b.width step 4) for (y in 0 until b.height step 4) if (match(b.getPixel(x, y))) n++
        return n
    }

    @Test fun t03_pdfOpensThemesAndZooms() {
        importSample("test.pdf")
        openBook("PDF Deneme Belgesi")
        waitFor("PDF sayfası çizildi") { colorCount(snapshot(pdfView())) { Color.red(it) < 90 && Color.blue(it) < 90 && Color.green(it) < 90 } > 50 }
        val red = { c: Int -> Color.red(c) > 150 && Color.green(c) < 100 && Color.blue(c) < 100 }
        assertTrue("kırmızı daire görünmeli", colorCount(snapshot(pdfView()), red) > 5)
        screenshot("03-pdf-day")
        fun inkBounds(): List<Int> {
            val b = snapshot(pdfView())
            val paper = b.getPixel(b.width / 2, b.height / 2 - 0)
            var top = b.height; var left = b.width
            for (x in 0 until b.width step 3) for (y in 0 until b.height step 3) {
                val c = b.getPixel(x, y)
                if (Color.red(c) > 150 && Color.green(c) < 110 && Color.blue(c) < 110) { top = minOf(top, y); left = minOf(left, x) }
            }
            return listOf(left, top).also { paper.hashCode() }
        }
        val dayBounds = inkBounds()
        showToolbar()
        tag("quick").performClick()
        waitFor("panel") { exists("theme:NIGHT") }
        tag("theme:NIGHT").performClick()
        compose.waitForIdle()
        device.pressBack()
        waitFor("gece filtresi") { colorCount(snapshot(pdfView())) { Color.red(it) < 40 && Color.green(it) < 40 && Color.blue(it) < 45 } > 2000 }
        screenshot("03-pdf-night")
        // same layout: the red circle stays where it was (its hue survives the night filter)
        val nightBounds = inkBounds()
        assertTrue("düzen değişmemeli $dayBounds $nightBounds", kotlin.math.abs(dayBounds[0] - nightBounds[0]) <= 9 && kotlin.math.abs(dayBounds[1] - nightBounds[1]) <= 9)
        onView(0.9f)
        waitFor("sayfa 2") { runBlocking { app.db.dao().lastOpened()!!.currentPage == 2 } }
        onMain { pdfView().zoomBy(2.5f); pdfView().render() }
        assertEquals(2.5f, pdfView().zoomLevel, 0.01f)
        screenshot("03-pdf-zoom")
    }

    private fun themeCheck(chip: String, background: String, foreground: String) {
        openReflow()
        goToChapter("Birinci Bölüm")
        showToolbar()
        tag("quick").performClick()
        waitFor("panel") { exists("chip:$chip") }
        tag("chip:$chip").performClick()
        device.pressBack()
        waitFor("$chip arka planı") { computed("html", "backgroundColor") == background }
        assertEquals(foreground, computed("#mr-flow [data-mr~=regular]", "color"))
        screenshot("theme-$chip")
    }

    @Test fun t04_dayMode() = themeCheck("Day", "rgb(255, 255, 255)", "rgb(28, 27, 31)")
    @Test fun t05_sepiaMode() = themeCheck("Sepia", "rgb(245, 236, 217)", "rgb(74, 59, 42)")
    @Test fun t06_nightMode() = themeCheck("Night", "rgb(18, 19, 22)", "rgb(201, 199, 194)")

    private val paragraph = "#mr-flow [data-mr~=regular]"

    @Test fun t07_fontChange() {
        openReflow()
        goToChapter("Birinci Bölüm")
        assertTrue(computed(paragraph, "fontFamily").contains("Literata"))
        showToolbar()
        tag("quick").performClick()
        waitFor("panel") { exists("drop:Font") }
        tag("drop:Font").performClick()
        compose.onNodeWithText("Lora").performClick()
        waitFor("Lora uygulanmalı") { computed(paragraph, "fontFamily").contains("Lora") }
        waitFor("Lora yüklenmeli") { js("[...document.fonts].some(f=>f.family.includes('Lora')&&f.status==='loaded')") == "true" }
    }

    @Test fun t08_fontSize() {
        openReflow()
        goToChapter("Birinci Bölüm")
        assertEquals("19px", computed(paragraph, "fontSize"))
        showToolbar()
        tag("quick").performClick()
        waitFor("panel") { exists("plus:Yazı boyutu") }
        repeat(3) { tag("plus:Yazı boyutu").performClick() }
        waitFor("22px") { computed(paragraph, "fontSize") == "22px" }
        screenshot("08-panel")
    }

    @Test fun t09_fourMargins() {
        setConfig { it.copy(reader = it.reader.copy(marginLeft = 60, marginRight = 12, marginTop = 70, marginBottom = 44)) }
        openReflow()
        goToChapter("İkinci Bölüm")
        assertEquals("60px", computed("#mr-flow", "marginLeft"))
        assertEquals("70px", computed("#mr-view", "top"))
        assertEquals("44px", computed("#mr-view", "bottom"))
        val right = text("(innerWidth - document.querySelector('#mr-flow').getBoundingClientRect().right)").toFloat()
        assertEquals(12f, right, 1.5f)
    }

    @Test fun t10_11_12_lineParagraphSpacingAndAlignment() {
        setConfig { it.copy(reader = it.reader.copy(fontSize = 20, lineSpacing = 2f, paragraphSpacing = 1.5f, firstLineIndent = 3f, align = Align.RIGHT)) }
        openReflow()
        goToChapter("Birinci Bölüm")
        assertEquals("40px", computed(paragraph, "lineHeight"))
        assertEquals("30px", computed(paragraph, "marginBottom"))
        assertEquals("60px", computed(paragraph, "textIndent"))
        assertEquals("right", computed(paragraph, "textAlign"))
    }

    @Test fun t13_colors() {
        setConfig {
            it.copy(reader = it.reader.copy(theme = Theme.SOLID, palettes = mapOf(Theme.SOLID to Palette("#102030", "#EEEEEE", "#FF8800", "#00AAFF", "#112233", "#445566"))))
        }
        openReflow()
        goToChapter("Metin Türleri")
        assertEquals("rgb(16, 32, 48)", computed("html", "backgroundColor"))
        assertEquals("rgb(238, 238, 238)", computed("#duz", "color"))
        assertEquals("rgb(255, 136, 0)", computed("#dis", "color"))
        js("document.querySelector('#nr').click()")
        waitFor("dipnot penceresi") { compose.onAllNodesWithText("Birinci dipnotun metni.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun t14_progressBar() {
        setConfig { it.copy(reader = it.reader.copy(progressHeight = 9, navBarHeight = 48)) }
        openReflow()
        waitFor("alt çubuk") { exists("progress") && exists("indicator") && exists("clock") && exists("battery") }
        tag("navBar").assertHeightIsEqualTo(androidx.compose.ui.unit.Dp(48f))
        val before = runBlocking { app.db.dao().lastOpened()!!.progress }
        tag("progress").performTouchInput { click(percentOffset(0.7f, 0.5f)) }
        waitFor("ilerleme çubuğuna dokunma") { runBlocking { app.db.dao().lastOpened()!!.progress > before + 0.4f } }
        screenshot("14-ilerleme")
    }

    @Test fun t15_chapterNavigation() {
        openReflow()
        goToChapter("Üçüncü Bölüm")
        assertTrue(text("MR.text()").trimStart().startsWith("Üçüncü Bölüm"))
        goToChapter("Süleymaniye")
        waitFor("alt başlık bağlantısı") { js("(function(){var r=document.getElementById('hedef').getClientRects()[0];return r.left>=0&&r.left<innerWidth})()") == "true" }
    }

    @Test fun t16_bookmarksSaved() {
        openReflow()
        goToChapter("İkinci Bölüm")
        showToolbar()
        tag("bookmark").performClick()
        val id = runBlocking { app.db.dao().lastOpened()!!.id }
        waitFor("yer imi kaydı") { runBlocking { app.db.dao().bookmarks(id).first().isNotEmpty() } }
        val mark = runBlocking { app.db.dao().bookmarks(id).first().single() }
        assertTrue(mark.location, mark.location.startsWith("3:"))
        assertTrue(mark.title, mark.title.contains("İkinci Bölüm"))
    }

    @Test fun t17_lastPositionKept() {
        openReflow()
        goToChapter("İkinci Bölüm")
        repeat(3) { val p = state("page"); onView(0.9f); waitFor("sayfa ilerlemeli") { state("page") == p + 1 } }
        val offset = state("offset")
        val page = state("page")
        showToolbar()
        tag("back").performClick()
        openBook(TITLE)
        waitReady()
        assertEquals(page, state("page"))
        assertEquals(offset, state("offset"))
        // rotation keeps the place too
        device.setOrientationLeft()
        waitFor("yatay") { web()!!.width > web()!!.height }
        SystemClock.sleep(4000)
        assertEquals(offset, state("offset"))
        screenshot("17-yatay")
        device.setOrientationNatural()
    }

    @Test fun t19_volumeKeys() {
        setConfig { it.copy(reader = it.reader.copy(volumeKeys = true)) }
        openReflow()
        goToChapter("İkinci Bölüm")
        val start = state("page")
        device.pressKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN)
        waitFor("ses kısma ileri") { state("page") == start + 1 }
        device.pressKeyCode(KeyEvent.KEYCODE_VOLUME_UP)
        waitFor("ses açma geri") { state("page") == start }
    }

    @Test fun t20_keepScreenOn() {
        openReflow()
        assertFalse(views().any { it.keepScreenOn })
        showToolbar()
        tag("quick").performClick()
        waitFor("panel") { exists("advanced") }
        tag("advanced").performScrollTo().performClick()
        waitFor("gelişmiş ayarlar") { exists("switch:Ekran uykuya geçmesin") }
        screenshot("20-ayarlar-page")
        tag("switch:Ekran uykuya geçmesin").performClick()
        waitFor("keepScreenOn") { views().any { it.keepScreenOn } }
        for (name in listOf("Yazı", "Renkler", "Gezinme", "Metin stilleri")) {
            tag("tab:$name").performScrollTo().performClick()
            screenshot("20-ayarlar-" + name.substringBefore(' ').lowercase())
        }
    }

    @Test fun t21_everyTextStyleOnDevice() {
        openReflow()
        val sample = TextStyle(color = "#FF00FF", background = "#00FF00", italic = true, bold = true, fontFamily = "monospace", align = Align.RIGHT)
        val found = LinkedHashSet<String>()
        for (chapter in listOf("Kapak", "Metin Türleri", "Birinci Bölüm")) {
            goToChapter(chapter)
            for (type in StyleType.entries) {
                val css = Css.user(ReaderSettings(), TextStyles().with(type, sample))
                js("MR.setStyle(${org.json.JSONObject.quote(css)})")
                val rows = JSONArray(text("""JSON.stringify([...document.querySelectorAll('#mr-flow [data-mr~="${type.token}"]')].map(e=>{var s=getComputedStyle(e);
                    return [s.color,s.backgroundColor,s.fontStyle,s.fontWeight,s.textAlign,s.fontFamily]}))"""))
                for (i in 0 until rows.length()) {
                    val v = rows.getJSONArray(i)
                    val got = (0 until v.length()).map { v.getString(it) }
                    assertEquals(type.label, listOf("rgb(255, 0, 255)", "rgb(0, 255, 0)", "italic", "700", "right", "monospace"), got)
                    found += type.token
                }
                // nothing outside the type (or its children) picks up the style
                val leaked = text("""[...document.querySelectorAll('#mr-flow *')].filter(e=>!e.closest('[data-mr~="${type.token}"]') && getComputedStyle(e).color==='rgb(255, 0, 255)').length""")
                assertEquals("${type.label} sızdı", "0", leaked)
            }
        }
        assertEquals(StyleType.entries.map { it.token }.toSet(), found)
    }

    @Test fun t22_searchHighlightsAndNotes() {
        openReflow()
        showToolbar()
        tag("search").performClick()
        tag("searchField").performTextInput("süleymaniye")
        tag("runSearch").performClick()
        waitFor("sonuç") { exists("hit") }
        compose.onAllNodesWithTag("hit").onFirst().performClick()
        waitFor("arama sonucu işaretli") { js("document.querySelectorAll('mr-h.mr-search').length") != "0" }
        screenshot("22-arama")
        // select a word as a long press would, then highlight it
        js("(function(){var e=document.getElementById('hedef').querySelector('[data-mr~=bold]');var r=document.createRange();r.selectNodeContents(e);var s=getSelection();s.removeAllRanges();s.addRange(r)})()")
        waitFor("seçim çubuğu") { exists("selectionBar") }
        tag("highlight:#FFD54F").performClick()
        waitFor("vurgu çizildi") { js("document.querySelectorAll('mr-h.mr-hl').length") != "0" }
        val id = runBlocking { app.db.dao().lastOpened()!!.id }
        assertEquals("Süleymaniye", runBlocking { app.db.dao().highlights(id).first().single().selectedText })
        screenshot("22-vurgu")
    }

    @Test fun t23_errorsAndStats() {
        runBlocking {
            for (name in listOf("broken.epub", "broken.pdf", "drm.mobi")) {
                val f = File(app.cacheDir, name)
                instrumentation.context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
                val r = app.library.import(listOf(Uri.fromFile(f)))
                assertTrue("$name kontrollü hata vermeli", r.added.isEmpty() && r.errors.size == 1)
            }
        }
        openReflow("test-epub2.epub", "Eski Biçim Kitabı")
        SystemClock.sleep(4000)
        showToolbar()
        tag("back").performClick()
        waitFor("okuma süresi kaydı") { runBlocking { app.db.dao().history().first().isNotEmpty() } }
        screenshot("23-kitaplik")
    }

    @Test fun t24_curlEffect() {
        setConfig { it.copy(reader = it.reader.copy(effect = Effect.CURL, speed = Speed.SLOW)) }
        openReflow()
        goToChapter("İkinci Bölüm")
        for (effect in 0..1) { val p = state("page"); onView(0.9f); waitFor("curl sayfa çevirme") { state("page") == p + 1 } }
    }

    /** A note opens over the page and the book stays where it is; real touches, as with a finger. */
    @Test fun t25_notesOpenOverThePage() {
        openReflow("notes.epub", "Dipnot Denemesi")
        SystemClock.sleep(2500)
        val url = pageUrl()
        fun touch(id: String) {
            val p = JSONArray(text("(function(){var r=document.getElementById('$id').getBoundingClientRect();return JSON.stringify([r.left+r.width/2,r.top+r.height/2])})()"))
            val view = web()!!
            val at = IntArray(2).also { a -> onMain { view.getLocationOnScreen(a) } }
            val d = view.resources.displayMetrics.density
            device.click((at[0] + p.getDouble(0) * d).toInt(), (at[1] + p.getDouble(1) * d).toInt())
        }
        fun open() = compose.onAllNodesWithTag("footnoteText").fetchSemanticsNodes().isNotEmpty()
        val notes = mapOf("a1" to "Evliya Çelebi, Seyahatnâme, c. 1.", "a2" to "Bu notun iki paragrafı var.\nİkinci paragrafı da görünmeli.", "a5" to "Köşeli ayraçlı not.",
            "a8" to "Paragraflar arasındaki çapa.", "a10" to "Tablodaki not.", "a12" to "Okuma sırasında olmayan dosyadaki not.")
        for ((id, note) in notes) {
            touch(id)
            waitFor("not $id") { open() }
            tag("footnoteText").assertTextEquals(note)
            assertEquals("not sayfayı değiştirdi", url, pageUrl())
            assertEquals(0, state("page"))
            if (id == "a2") screenshot("25-dipnot")
            tag("footnoteClose").performClick()
            waitFor("kapanma $id") { !open() }
        }
        // a touch on the page and the back key only close the note
        touch("a3"); waitFor("not a3") { open() }
        onView(0.9f); waitFor("dokununca kapanma") { !open() }
        assertEquals(0, state("page"))
        touch("a3"); waitFor("not a3") { open() }
        device.pressBack(); waitFor("geri tuşuyla kapanma") { !open() }
        assertEquals(url, pageUrl())
        // the note's own place, and ordinary links, still move the book
        touch("a2"); waitFor("not a2") { open() }
        tag("footnoteGo").performClick()
        waitFor("notun yeri") { pageUrl().contains("notlar.xhtml") && js("window.MR && document.body.classList.contains('mr-on')") == "true" }
        assertFalse(open())
        waitFor("geri dön düğmesi") { exists("return") }
        waitFor("sayfa göstergesi") { runBlocking { app.db.dao().lastOpened()!!.location.startsWith("2:") } }
        screenshot("25-notun-yeri")
        device.pressBack()
        waitFor("okuduğu yere dönüş") { pageUrl().contains("bir.xhtml") }
    }

    /** The whole upper part of the page opens the menu, also at its edges, in books and PDFs; below it the edges still turn the page. */
    @Test fun t26_topOpensTheMenu() {
        val pdf = importSample("test.pdf")
        openReflow()
        SystemClock.sleep(2500)
        val first = pageUrl() + state("page")
        onView(0.95f); waitFor("sayfa çevirme") { pageUrl() + state("page") != first }
        waitReady(); SystemClock.sleep(1500)
        fun check(name: String, page: () -> Any?) {
            val before = page()
            for (y in listOf(0.004f, 0.08f, 0.17f)) for (x in listOf(0.05f, 0.5f, 0.95f)) {
                onView(x, y); waitFor("$name menü $x,$y") { exists("toc") }
                assertEquals("$name sayfa değişti $x,$y", before, page())
                onView(0.5f); waitFor("$name kapanma") { !exists("toc") }
                SystemClock.sleep(400)
            }
            device.click(60, 8); waitFor("$name en üst") { exists("toc") }
            assertEquals(before, page())
        }
        check("epub") { pageUrl() + state("page") }
        screenshot("26-ust-menu")
        device.pressBack(); waitFor("kitaplık") { web() == null }
        val title = runBlocking { app.db.dao().book(pdf)!!.title }
        openBook(title)
        waitFor("pdf") { views().any { it is PdfPageView } }
        SystemClock.sleep(3000)
        check("pdf") { runBlocking { app.db.dao().book(pdf)!!.currentPage } }
    }

    /** Everything the screen says, for people and for screen readers. */
    private fun said(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
            val c = n.config
            c.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.forEach { out += it.text }
            c.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.let { out += it }
            n.children.forEach(::walk)
        }
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().forEach(::walk)
        return out
    }

    private fun importStore() = (1..4).forEach { i ->
        val f = File(app.cacheDir, "store-$i.epub")
        instrumentation.context.assets.open("store/${tr("tr", "en", "es")}/$i.epub").use { input -> f.outputStream().use { input.copyTo(it) } }
        runBlocking { assertTrue(app.library.import(listOf(Uri.fromFile(f))).errors.isEmpty()); SystemClock.sleep(50) }
    }

    /** The language follows the phone: walks through the screens and looks for words of the other language. Run once per language. */
    @Test fun t27_languageOfThePhone() {
        importStore()
        val title = tr("Karataş Feneri", "The Lamp at Harrow Point", "El faro de Peñalba")
        waitFor("kitaplık dili") { said().contains(tr("Kitaplığım", "My Library", "Mi biblioteca")) }
        val foreign = if (turkish) Regex("\\b(Settings|Library|Books|Reading|Font size|Close|Page|Search|Notes)\\b") else if (spanish) Regex("[çğışÇĞİŞ]|\\b(Kitap|Yazar|Sayfa|Kapat|Renkler|Settings|Library|Books|Reading|Font size|Close|Page|Search|Notes)\\b") else Regex("[çğıöşüÇĞİÖŞÜ]|\\b(Kitap|Yazar|Sayfa|Kapat|Geri|Ara|Renkler|Ses|Sil|Not|Ekle|Durum)\\b")
        fun check(where: String) {
            compose.waitForIdle(); SystemClock.sleep(600)
            val wrong = said().filter { foreign.containsMatchIn(it) && it != title }
            assertTrue("$where: $wrong", wrong.isEmpty())
        }
        fun described(turkishText: String, english: String, spanish: String) = compose.onAllNodesWithContentDescription(tr(turkishText, english, spanish)).onFirst()
        fun entry(turkishText: String, english: String, spanish: String) = compose.onAllNodesWithText(tr(turkishText, english, spanish)).onFirst()
        check("kitaplık")
        entry("Son okunan", "Recently read", "Leídos recientemente").performClick(); check("sıralama"); device.pressBack(); compose.waitForIdle()
        described("Okuma istatistikleri", "Reading statistics", "Estadísticas de lectura").performClick(); check("istatistik"); device.pressBack(); compose.waitForIdle()
        described("Ayarlar", "Settings", "Ajustes").performClick(); check("ayarlar"); screenshot("27-ayarlar")
        entry("Sözcük defteri", "Vocabulary notebook", "Cuaderno de vocabulario").performClick(); check("defter"); device.pressBack(); compose.waitForIdle()
        described("Ayarlar", "Settings", "Ajustes").performClick(); compose.waitForIdle()
        entry("Okuma ayarları", "Reading settings", "Ajustes de lectura").performClick(); compose.waitForIdle()
        for ((t, e, s) in listOf(Triple("Sayfa", "Page", "Página"), Triple("Yazı", "Text", "Texto"), Triple("Renkler", "Colors", "Colores"), Triple("Gezinme", "Navigation", "Navegación"), Triple("Metin stilleri", "Text styles", "Estilos de texto"))) {
            tag("tab:${tr(t, e, s)}").performScrollTo().performClick(); check("ayar sekmesi $t")
        }
        device.pressBack(); compose.waitForIdle()
        openBook(title); waitReady(); showToolbar(); check("okuyucu")
        tag("toc").performClick(); check("içindekiler"); device.pressBack(); compose.waitForIdle()
        if (!exists("quick")) showToolbar()
        tag("quick").performClick(); waitFor("panel") { exists("quickPanel") }; check("görünüm")
    }

    /** The pictures of the store page, in the language of the phone, with the invented books of tools/make_store_books.py. */
    @Test fun t28_storePictures() {
        importStore()
        val title = tr("Karataş Feneri", "The Lamp at Harrow Point", "El faro de Peñalba")
        runBlocking {
            val dao = app.db.dao()
            dao.books().first().forEach { b ->
                val p = when { b.title == title -> 0.42f; b.title.contains("en") && b.title.contains("Tr") -> 0.76f; else -> 0f }
                if (p > 0) dao.update(b.copy(progress = p, lastOpenedAt = System.currentTimeMillis() - (p * 100000).toLong(), readingStatus = ReadingStatus.READING))
            }
        }
        waitFor("kitaplık") { said().any { it.contains(title) } }
        screenshot("store-1")
        openBook(title); waitReady(); goToChapter(tr("Son Vapur", "The Last Boat", "El último barco"))
        SystemClock.sleep(2500)
        // the page alone: without the menu and the way back
        compose.onAllNodesWithContentDescription(tr("Kapat", "Close", "Cerrar")).fetchSemanticsNodes().let { if (it.isNotEmpty()) compose.onAllNodesWithContentDescription(tr("Kapat", "Close", "Cerrar")).onFirst().performClick() }
        fun menu(open: Boolean) { if (exists("toc") != open) { onView(0.5f, 0.55f); waitFor("menü $open") { exists("toc") == open } }; SystemClock.sleep(600) }
        menu(false); screenshot("store-2")
        js("document.querySelector('#r1').click()"); waitFor("not") { exists("footnoteText") }; screenshot("store-3"); tag("footnoteClose").performClick()
        waitFor("kapanma") { !exists("footnoteText") }
        menu(true); tag("quick").performClick(); waitFor("panel") { exists("theme:NIGHT") }; tag("theme:NIGHT").performClick(); screenshot("store-4"); device.pressBack()
        SystemClock.sleep(1000)
        // a word and its meaning: an English book, read with the dictionary of the phone's language
        if (turkish || spanish) {
            menu(true); tag("back").performClick(); waitFor("kitaplık") { web() == null }
            val f = File(app.cacheDir, "store-en.epub")
            instrumentation.context.assets.open("store/en/1.epub").use { input -> f.outputStream().use { input.copyTo(it) } }
            runBlocking { app.library.import(listOf(Uri.fromFile(f))) }
            openBook("The Lamp at Harrow Point"); waitReady(); goToChapter("The Last Boat"); SystemClock.sleep(2500)
            compose.onAllNodesWithContentDescription(tr("Kapat", "Close", "Cerrar")).onFirst().performClick()
        }
        menu(false)
        val at = JSONArray(text("""(function(){var w=document.createTreeWalker(document.body,4),n;while(n=w.nextNode()){var i=n.data.replace(/\u00ad/g,'').indexOf('lantern');if(i>=0){i=n.data.search(/l\u00ad?an\u00ad?tern/);var r=document.createRange();r.setStart(n,i+1);r.setEnd(n,i+3);var b=r.getBoundingClientRect();return JSON.stringify([b.left+b.width/2,b.top+b.height/2])}}return '[200,300]'})()"""))
        val view = web()!!; val place = IntArray(2).also { a -> onMain { view.getLocationOnScreen(a) } }; val d = view.resources.displayMetrics.density
        val x = (place[0] + at.getDouble(0) * d).toInt(); val y = (place[1] + at.getDouble(1) * d).toInt()
        device.swipe(x, y, x, y, 120)
        waitFor("anlam") { exists("quickTranslation") }; screenshot("store-5")
    }

    /** The map of a book, against the real services: what is read shows, the rest waits, corrections stay. */
    /** One page, two pages side by side, all pages below each other. */
    @Test fun t31_pdfPageModes() {
        val id = importSample("test.pdf"); openBook(runBlocking { app.db.dao().book(id)!!.title })
        waitFor("pdf") { views().any { it is PdfPageView } }
        fun page() = runBlocking { app.db.dao().book(id)!!.currentPage }
        fun shown(): List<Int> { val v = pdfView(); return onMain { v.shown } }
        fun ink(from: Float, to: Float): Int { val b = snapshot(pdfView()); var n = 0
            for (x in (b.width * from).toInt() until (b.width * to).toInt() step 2) for (y in 0 until b.height step 2) if (Color.red(b.getPixel(x, y)) < 90 && Color.green(b.getPixel(x, y)) < 90) n++
            return n }
        fun mode(name: String) { showToolbar(); tag("quick").performClick(); waitFor("panel") { exists("chip:$name") }; tag("chip:$name").performScrollTo().performClick(); compose.waitForIdle(); device.pressBack(); waitFor("panel kapandı") { !exists("chip:$name") }; SystemClock.sleep(1200) }
        val w = device.displayWidth; val h = device.displayHeight
        try {
            waitFor("tek sayfa çizildi") { ink(0f, 1f) > 50 }; assertEquals(listOf(0), shown())
            mode("İki sayfa"); waitFor("iki sayfa") { shown() == listOf(0, 1) }
            waitFor("ikisi de çizildi") { ink(0f, .48f) > 20 && ink(.52f, 1f) > 20 }; screenshot("31-pdf-iki")
            onView(0.9f); waitFor("ileri") { shown() == listOf(2, 3) && page() == 3 }
            // text of the right page is selected on the right page
            SystemClock.sleep(1000); val v = pdfView(); val at = IntArray(2); onMain { v.getLocationOnScreen(at) }
            val word = onMain { v.inView(3, android.graphics.RectF(60f, 100f, 360f, 500f))!! }; assertTrue("sağ sayfa sağda", word.left > v.width / 2)
            onView(0.1f); waitFor("geri") { shown() == listOf(0, 1) && page() == 1 }
            mode("Sürekli kaydırma"); waitFor("sürekli çizildi") { ink(0f, 1f) > 50 }; screenshot("31-pdf-surekli")
            repeat(3) { device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 12); SystemClock.sleep(900) }
            waitFor("kaydırınca sayfa ilerler") { page() >= 2 }; waitFor("kayan sayfa çizildi") { ink(0f, 1f) > 50 }; screenshot("31-pdf-kaydi")
            val before = page(); onView(0.95f); SystemClock.sleep(900); assertEquals("kenara dokunmak sayfa çevirmez", before, page())
            onView(0.5f); SystemClock.sleep(500)
            repeat(14) { device.swipe(w / 2, h * 4 / 5, w / 2, h / 5, 5); SystemClock.sleep(350) }
            waitFor("sona varır") { runBlocking { app.db.dao().book(id)!! }.let { it.currentPage == it.totalPages && it.progress == 1f } }; SystemClock.sleep(1200); assertTrue(ink(0f, 1f) > 20); screenshot("31-pdf-son")
            pdfView().let { v -> onMain { v.zoomBy(2.5f); v.render() } }; SystemClock.sleep(1200); screenshot("31-pdf-yakin")
            pdfView().let { v -> onMain { v.zoomTo(1f) } }
            mode("Tek sayfa"); waitFor("tek sayfa") { shown().size == 1 }; assertEquals(shown()[0] + 1, page())
            // the zoom stays when the page changes, unless that is switched off
            val zoomed = pdfView(); val last = page()
            onMain { zoomed.zoomBy(2f, zoomed.width.toFloat(), 0f); zoomed.render() }; onView(0.05f, 0.6f); waitFor("önceki sayfa") { page() == last - 1 }; SystemClock.sleep(900)
            assertEquals(2f, onMain { zoomed.zoomLevel }, 0.01f); screenshot("31-pdf-zoom-korundu")
            runBlocking { app.prefs.setPdf(app.prefs.pdf.first().copy(keepZoom = false)) }; SystemClock.sleep(600)
            onView(0.05f, 0.6f); waitFor("bir önceki") { page() == last - 2 }; waitFor("sığdırıldı") { onMain { zoomed.zoomLevel } == 1f }
        } finally { runBlocking { app.prefs.setPdf(PdfSettings()) } }
    }

    /** Spanish mixed into a Turkish book: what is stored stays a place in the book itself, and turning it off gives the book back. */
    @Test fun t32_anotherLanguage() {
        val id = importSample("mavi-kapi.epub")
        val dao = app.db.dao()
        fun book() = runBlocking { dao.book(id)!! }
        fun plan() = WeavePlan.parse(book().weave)
        openBook(book().title); waitReady()
        fun mixMenu() { showToolbar(); tag("more").performClick(); waitFor("menü") { exists("mix") }; tag("mix").performClick() }
        fun onPage() = js("document.querySelectorAll('[data-pd]').length").toInt()
        assertEquals(0, onPage())
        mixMenu(); waitFor("hazırlık") { exists("setupStart") }; screenshot("32-hazirla")
        tag("setupStart").performScrollTo().performClick()
        waitFor("karışık sayfa") { plan() != null && web() != null && js("window.MR && document.body.classList.contains('mr-on')") == "true" && onPage() > 0 }
        screenshot("32-karisik")
        // a word, touched like with a finger
        val at = text("(function(){var l=[].slice.call(document.querySelectorAll('[data-pd]')).filter(function(e){var r=e.getClientRects()[0];return r.left>=0&&r.right<=innerWidth&&r.top>innerHeight*.25});if(!l.length)return '';var r=l[0].getClientRects()[0];return [(r.left+r.width/2)/innerWidth,(r.top+r.height/2)/innerHeight].join(',')})()").split(',').map { it.toFloat() }
        onView(at[0], at[1]); waitFor("kelime kartı") { exists("wordCard") }; screenshot("32-kelime")
        onMain { compose.activity.onBackPressedDispatcher.onBackPressed() }
        repeat(2) { onView(.9f, .5f); SystemClock.sleep(1500) }
        val stored = book().location; val c = stored.split(':').map { it.toInt() }
        assertTrue(stored, c[1] > 0)
        val onScreen = app.library.openReflow(book()).use { WovenBook(it, plan()!!).toPage(stored) }.split(':')[1].toInt()
        assertTrue("$stored → $onScreen, page ${state("offset")}", kotlin.math.abs(onScreen - state("offset")) < 40)
        mixMenu(); waitFor("karışım") { exists("mixPanel") }; screenshot("32-karisim"); tag("easier").performClick()
        waitFor("kolaylaştı") { plan()?.steps?.size == 2 }; waitReady()
        assertEquals(stored, book().location)
        mixMenu(); waitFor("karışım") { exists("mixOff") }; tag("mixOff").performClick()
        waitFor("karışım kapandı") { plan() == null && web() != null && js("window.MR && document.body.classList.contains('mr-on')") == "true" && onPage() == 0 }
        assertEquals(stored, book().location); screenshot("32-kapali")
        runBlocking { assertTrue(dao.wordsIn("es").isNotEmpty()) }
    }

    /** Opening a book is no reading: a newer place from another device is kept and offered. */
    @Test fun t30_placeFromAnotherDevice() {
        openReflow("places.epub", "Haritalı Hikâye"); SystemClock.sleep(1500)
        fun book() = runBlocking { app.db.dao().books().first().single() }
        val opened = book(); assertTrue("açmak okuma sayıldı: ${opened.movedAt}", opened.movedAt <= 1)
        val dir = File(app.filesDir, "place-shared").apply { deleteRecursively(); resolve("devices").mkdirs(); resolve("books").mkdirs() }
        // read there before the book was opened here
        fun other(location: String, at: Long) = File(dir, "devices/mac-test.json").writeText(org.json.JSONObject().put("version", 1).put("books", org.json.JSONObject().put(opened.fingerprint,
            org.json.JSONObject().put("type", "EPUB").put("added", opened.addedAt).put("location", location).put("progress", 0.42).put("page", 5).put("pages", 9).put("posAt", at))).toString())
        fun sent() = org.json.JSONObject(File(dir, "devices").listFiles()!!.single { it.name.startsWith("android-") }.readText()).getJSONObject("books").getJSONObject(opened.fingerprint).getString("location")
        other("1:300", opened.lastOpenedAt - 60_000)
        app.sync.setFolder(android.net.Uri.fromFile(dir)); runBlocking { app.sync.run() }
        waitFor("öneri") { exists("elsewhere") }; screenshot("30-elsewhere")
        assertEquals("1:300", book().location)
        compose.onNodeWithText("%42", substring = true).performClick()
        waitFor("öteki yer") { book().location.startsWith("1:") && book().movedAt > opened.lastOpenedAt }; assertFalse(exists("elsewhere"))
        tag("return").assertExists()
        runBlocking { app.sync.run() }; assertTrue(sent().startsWith("1:"))
        app.sync.clearFolder()
    }

    @Test fun t29_bookMap() {
        openReflow("places.epub", "Haritalı Hikâye")
        fun mapWeb() = views().filterIsInstance<WebView>().firstOrNull { onMain { it.url }?.contains("/map/") == true }
        fun mapJs(script: String): String {
            val view = mapWeb() ?: error("harita yok"); val latch = CountDownLatch(1); var value = "null"
            instrumentation.runOnMainSync { view.evaluateJavascript(script) { value = it; latch.countDown() } }
            assertTrue(latch.await(60, TimeUnit.SECONDS)); return value
        }
        val book = runBlocking { app.db.dao().books().first().single() }
        fun places() = runBlocking { app.db.dao().placesNow(book.id) }
        fun status() = compose.onNodeWithTag("mapStatus").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
        fun openMap() { if (!exists("map")) showToolbar(); tag("map").performClick(); waitFor("harita") { exists("bookMap") } }
        // the first time it says what goes out, and waits
        runBlocking { app.prefs.setMapAllowed(false) }
        openMap(); waitFor("not") { exists("mapNote") }; screenshot("29-map-note")
        assertNull("sorulmadan arama başladı", runBlocking { app.db.dao().placeScanNow(book.id) })
        tag("mapAllow").performScrollTo().performClick(); waitFor("harita ekranı") { exists("mapStatus") }
        SystemClock.sleep(9000); screenshot("29-map-searching")
        waitFor("arama bitti", 300_000) { runBlocking { app.db.dao().placeScanNow(book.id) }?.state.let { it == "done" || it == "offline" } && app.places.running.value == null }
        android.util.Log.i("PLACES", "scan=" + runBlocking { app.db.dao().placeScanNow(book.id) }?.state)
        places().forEach { android.util.Log.i("PLACES", "${it.name} | ${it.status} | ${it.lat},${it.lon} | ${it.mentions} | ${it.about}") }
        android.util.Log.i("PLACES", "state " + mapJs("JSON.stringify([navigator.userAgent, typeof maplibregl, typeof PM, !!document.createElement('canvas').getContext('webgl2'), document.querySelectorAll('canvas').length, document.getElementById('map').offsetHeight, window.innerHeight, performance.getEntriesByType('resource').map(function(r){return r.name.slice(-50)+' '+Math.round(r.duration)})])"))
        waitFor("harita çizildi") { mapJs("window.PM && PM.drawn().length > 4") == "true" }
        screenshot("29-map-read")
        val before = Regex("\\d+").find(status())!!.value.toInt()
        assertTrue("okunmayan yerler gizli: ${status()}", before in 1 until places().size)
        assertFalse("ileride geçen ad görünmüyor", mapJs("PM.drawn()").contains("Kad"))
        tag("mapAll").performClick(); SystemClock.sleep(2500); screenshot("29-map-all")
        // a place further on: to its page, and back again
        tag("mapList").performClick(); waitFor("liste") { compose.onAllNodesWithText("Kobe").fetchSemanticsNodes().isNotEmpty() }
        screenshot("29-map-list")
        compose.onAllNodesWithText("Kobe").onLast().performScrollTo().performClick(); waitFor("kart") { exists("placeCard") }; SystemClock.sleep(1500); screenshot("29-map-card")
        val reach = runBlocking { app.db.dao().book(book.id)!!.reach }
        tag("placeGo").performClick(); waitFor("sayfa") { !exists("bookMap") && js("MR.text()").contains("Kobe") }
        waitFor("geri dönüş") { exists("return") }; screenshot("29-map-page")
        assertEquals("bakmak okumak değildir", reach, runBlocking { app.db.dao().book(book.id)!!.reach })
        compose.onAllNodesWithText(tr("geri dön", "Back to page", "Volver a la página"), substring = true).onFirst().performClick(); waitFor("eski yer") { js("MR.text()").contains("Tokyo'da ya") }
        // removing, and what the reader changed surviving a second search
        val tokyo = places().first { it.name == "Tokyo" }; val ginza = places().first { it.name == "Ginza" }
        runBlocking { app.places.hide(tokyo).join(); app.places.move(ginza, "Ginza", 10.0, 20.0, "", null).join() }
        val index = TextIndex.build(app.library.openReflow(book))
        app.places.start(book, index); waitFor("ikinci arama", 300_000) { app.places.running.value == null }
        assertTrue(places().single { it.name == "Tokyo" }.hidden); assertEquals(10.0, places().single { it.name == "Ginza" }.lat!!, 0.001)
        // adding by hand
        openMap(); tag("mapAdd").performClick(); tag("placeField").performTextInput("Kadife Balık"); tag("placePick").performClick()
        waitFor("artı") { exists("mapHere") }; SystemClock.sleep(1500); screenshot("29-map-pick"); tag("mapHere").performClick()
        waitFor("eklendi") { places().any { it.name == "Kadife Balık" && it.user && it.sentence.contains("Selim") } }
        SystemClock.sleep(1500); screenshot("29-map-added")
        // another device took Tokyo back in, moved Ginza later than we did, and has read further
        val dir = File(app.filesDir, "map-shared").apply { deleteRecursively(); resolve("devices").mkdirs(); resolve("books").mkdirs() }
        val g = places().single { it.name == "Ginza" }; val now = System.currentTimeMillis()
        fun edit(p: BookPlace, lat: Double) = org.json.JSONObject().put("name", p.name).put("kind", p.kind).put("lat", lat).put("lon", 21.0).put("status", "SURE").put("about", "").put("mentions", p.mentions).put("user", true).put("hidden", false).put("at", now)
        val other = org.json.JSONObject().put("version", 1).put("books", org.json.JSONObject().put(book.fingerprint, org.json.JSONObject().put("type", "EPUB").put("added", book.addedAt).put("reach", "1:200")
            .put("places", org.json.JSONObject().put("edits", org.json.JSONObject().put(tokyo.key, edit(tokyo, 35.7)).put(g.key, edit(g, 11.0))))))
        File(dir, "devices/mac-test.json").writeText(other.toString())
        app.sync.setFolder(android.net.Uri.fromFile(dir)); runBlocking { app.sync.run() }
        assertFalse(places().single { it.name == "Tokyo" }.hidden); assertEquals(11.0, places().single { it.name == "Ginza" }.lat!!, 0.001)
        assertTrue(runBlocking { app.db.dao().book(book.id)!!.reach }.startsWith("1:"))
        val mine = org.json.JSONObject(File(dir, "devices").listFiles()!!.single { it.name.startsWith("android-") }.readText()).getJSONObject("books").getJSONObject(book.fingerprint).getJSONObject("places")
        assertTrue(mine.getJSONArray("found").length() > 5 && mine.getJSONObject("edits").has(PlaceNames.key("Kadife Balık")))
        app.sync.clearFolder()
    }

    private companion object { const val TITLE = "Test Kitabı: Şehir ve Işık" }
}

/** Test 18: run SettingsWrite, stop the app process, then run SettingsRead. */
@RunWith(AndroidJUnit4::class)
class PersistenceTest {
    private val config = ReadingConfig(
        ReaderSettings(fontSize = 31, theme = Theme.SEPIA, marginLeft = 48, align = Align.LEFT, effect = Effect.FADE, showBattery = false),
        TextStyles().with(StyleType.VERSE, TextStyle(color = "#123456", size = 130)),
    )

    @Test fun write() = runBlocking { app.prefs.setConfig(config) }
    @Test fun read() = runBlocking { assertEquals(config, app.prefs.config.first()) }
}
