package app.okur

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import app.okur.engine.weave.WeavePlan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One walk through the app on a real Android: sample story, a word, the mixture, the word list. */
@RunWith(AndroidJUnit4::class)
class DilTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val app get() = rule.activity.application as OkurApp

    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(900)
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val s = Bitmap.createScaledBitmap(b, 360, 360 * b.height / b.width, true)
        val out = java.io.ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 70, out)
        val t = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        t.chunked(3000).forEachIndexed { i, p -> Log.i("DILSHOT", "$name ${"%03d".format(i)} $p") }
    }
    private fun wait(tag: String) = rule.waitUntil(30000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun webs(v: android.view.View): List<android.webkit.WebView> = if (v is android.webkit.WebView) listOf(v) else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { webs(g.getChildAt(it)) } }.orEmpty()
    /** Touches a foreign word where it stands on the screen, like a finger. */
    private fun tapWord(text: String) {
        val done = java.util.concurrent.CountDownLatch(1); var at: List<Float>? = null
        rule.runOnUiThread {
            val w = webs(rule.activity.window.decorView).first { it.alpha > 0 }
            w.evaluateJavascript("(function(){var l=[].slice.call(document.querySelectorAll('[data-pd]')).filter(function(e){var r=e.getClientRects()[0];return e.textContent.indexOf('$text')>=0&&r.left>=0&&r.right<=innerWidth});if(!l.length)return '';var r=l[0].getClientRects()[0];return [(r.left+r.width/2)/innerWidth,(r.top+r.height/2)/innerHeight].join(',')})()") { r ->
                val p = IntArray(2); w.getLocationOnScreen(p)
                at = r.trim('"').split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 }?.let { listOf(p[0] + it[0] * w.width, p[1] + it[1] * w.height) }
                done.countDown()
            }
        }
        done.await(10, java.util.concurrent.TimeUnit.SECONDS)
        assertNotNull("no woven word on the page", at)
        device.click(at!![0].toInt(), at!![1].toInt())
    }
    private fun location() = runBlocking { app.db.dao().books().first().first().location }

    @Test fun walk() {
        wait("sample"); shot("1-bos"); rule.onNodeWithTag("sample").performClick()
        wait("book"); shot("2-ana"); rule.onNodeWithTag("book").performClick()
        wait("setupStart"); shot("3-hazirla"); rule.onNodeWithTag("setupStart").performClick()
        wait("page")
        Thread.sleep(5000); shot("4-sayfa")
        tapWord("llave"); wait("wordCard")
        rule.onNodeWithText("la llave  =", substring = true).assertExists(); shot("5-kart")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        // two pages on, then easier: the place in the story must stay
        repeat(2) { device.click(device.displayWidth * 9 / 10, device.displayHeight / 2); Thread.sleep(1500) }
        shot("6-ilerde")
        val before = location(); assertNotEquals("0:0", before)
        device.click(device.displayWidth / 2, device.displayHeight / 8); wait("mix"); rule.onNodeWithTag("mix").performClick()
        wait("mixPanel"); shot("7-karisim"); rule.onNodeWithTag("easier").performClick()
        rule.waitUntil(30000) { runBlocking { WeavePlan.parse(app.db.dao().books().first().first().weave)!!.steps.size == 2 } }
        wait("page"); Thread.sleep(2500); shot("8-kolay")
        val a = before.split(':').map { it.toInt() }; val b = location().split(':').map { it.toInt() }
        assertEquals(a[0], b[0]); assertTrue("$a $b", kotlin.math.abs(a[1] - b[1]) < 60)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        wait("words"); shot("9-ana-dolu"); rule.onNodeWithTag("words").performClick()
        wait("practice"); rule.onNodeWithTag("levels").assertExists(); shot("10-kelimeler"); rule.onNodeWithTag("practice").performClick()
        wait("reveal"); rule.onNodeWithTag("reveal").performClick(); wait("knew"); shot("11-tekrar"); rule.onNodeWithTag("knew").performClick()
        rule.waitUntil(5000) { runBlocking { app.db.dao().words().first().any { it.right == 1 } } }
    }
}
