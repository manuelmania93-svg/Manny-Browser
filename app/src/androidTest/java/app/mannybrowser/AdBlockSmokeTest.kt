package app.mannybrowser

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.BeforeClass
import java.io.File

/**
 * Ad & popup blocker evidence: local fixture pages (ci/fixture.py), seeded
 * filter files (no network dependency), then UI-driven assertions:
 *  - ad request blocked, cosmetic rule hides the ad container
 *  - per-site pause lets the ad through, resume blocks it again
 *  - gestureless popup is swallowed, real tap still opens a tab
 */
@RunWith(AndroidJUnit4::class)
class AdBlockSmokeTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun disableSessionPersistence() {
            BrowserState.sessionPersistenceEnabled = false
        }
    }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    @org.junit.Before
    fun verifyRequestedLocale() = DiagnosticTestEnvironment.verifyLocale(context)

    private fun str(id: Int) = context.getString(id)
    private fun shot(name: String) {
        val language = context.resources.configuration.locales[0].language
        val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
        device.takeScreenshot(File(dir, "$language-$name.png"))
    }
    private fun visible(text: String, ms: Long = 20000) = device.wait(Until.hasObject(By.textContains(text)), ms)
    /** The menu is a scrolling sheet: swipe it up until the entry is on screen. */
    private fun reveal(text: String) {
        repeat(5) {
            if (device.wait(Until.hasObject(By.textContains(text)), 1500)) return
            val w = device.displayWidth; val h = device.displayHeight
            device.swipe(w / 2, (h * 0.85).toInt(), w / 2, (h * 0.35).toInt(), 12)
            device.waitForIdle()
        }
    }
    private fun click(text: String) {
        reveal(text)
        assertTrue("Missing $text", visible(text))
        repeat(3) {
            try { device.findObject(By.textContains(text))?.let { it.click(); device.waitForIdle(); Thread.sleep(350); return } }
            catch (_: androidx.test.uiautomator.StaleObjectException) { }
            Thread.sleep(250)
        }
        throw AssertionError("Could not click $text")
    }
    /** Clicks the control whose text is exactly [text]; for labels that are a substring of another message on screen. */
    private fun clickExact(text: String) {
        assertTrue("Missing exact $text", device.wait(Until.hasObject(By.text(text)), 30000))
        repeat(3) {
            try { device.findObject(By.text(text))?.let { it.click(); device.waitForIdle(); Thread.sleep(350); return } }
            catch (_: androidx.test.uiautomator.StaleObjectException) { }
            Thread.sleep(250)
        }
        throw AssertionError("Could not click exact $text")
    }
    private fun clickDesc(description: String) {
        assertTrue("Missing control: $description", device.wait(Until.hasObject(By.desc(description)), 15000))
        repeat(3) {
            try { device.findObject(By.desc(description))?.let { it.click(); device.waitForIdle(); Thread.sleep(350); return } }
            catch (_: androidx.test.uiautomator.StaleObjectException) { }
            Thread.sleep(250)
        }
        throw AssertionError("Could not click control: $description")
    }

    /** Seed tiny deterministic filter lists so no network download is needed. */
    private fun seedFilters() {
        val dir = File(context.filesDir, "filters").apply { mkdirs() }
        File(dir, "easylist.txt").writeText("||10.0.2.2^\n##.ad-banner\n/ad-path/banner\$script\nlocalhost##.sponsor-box\n/popup-ad-target\$popup,domain=localhost\n")
        File(dir, "easyprivacy.txt").writeText("! fixture\n")
        File(dir, "updated-at").writeText(System.currentTimeMillis().toString())
        File(dir, "lists-version").writeText(app.mannybrowser.adblock.FilterLists.LISTS_VERSION)
    }

    private fun launchFresh() {
        context.getSharedPreferences("manny", 0).edit().clear().commit()
        seedFilters()
        var up = false
        repeat(4) {
            if (up) return@repeat
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            device.waitForIdle()
            // Emulator flake: Pixel Launcher ANRs on the first launch after install
            // and swallows the intent; dismiss the dialog and retry (BrowserSmokeTest
            // handles the same case).
            if (device.hasObject(By.text("Pixel Launcher isn't responding"))) {
                device.findObject(By.text("Close app"))?.click()
                device.waitForIdle()
                return@repeat
            }
            up = device.wait(Until.hasObject(By.pkg("app.mannybrowser")), 15000)
            if (!up) {
                device.pressHome()
                device.waitForIdle()
            }
        }
        assertTrue("Manny activity not foreground", up)
        Thread.sleep(3000) // filter engine load + page settle
    }

    /** Tab count shown next to the Tabs button (text lives in a child node of the described control). */
    private fun tabCount(): String? {
        val btn = device.wait(Until.findObject(By.desc("Tabs")), 5000) ?: return null
        btn.text?.let { if (it.isNotBlank()) return it }
        val b = btn.visibleBounds
        return device.findObjects(By.text(java.util.regex.Pattern.compile("[0-9]+")))
            .firstOrNull { b.contains(it.visibleCenter.x, it.visibleCenter.y) }?.text
    }

    /** Load [url] until [marker] shows, reloading a few times so a slow first engine compile cannot fail the test. */
    private fun openUntil(url: String, marker: String) {
        repeat(4) {
            open(url)
            if (visible(marker, 8000)) return
            Thread.sleep(2000)
        }
    }

    private fun open(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        device.waitForIdle()
    }

    @Test
    fun adBlockingCosmeticAndSitePause() {
        launchFresh()
        try {
            openUntil("http://localhost:8765/adblock-test", "AD-BLOCKED")
            assertTrue("blocked ad script must fire onerror", visible("AD-BLOCKED", 3000))
            Thread.sleep(2500) // second cosmetic injection pass
            shot("30-adblock-blocked")

            // Per-site pause: ad script loads after the toggle + reload
            clickDesc("Menu")
            click(str(R.string.ad_blocker_pause_site))
            assertTrue("paused page must load the ad script", visible("AD-LOADED"))
            assertTrue("localhost must be paused", app.mannybrowser.data.Stores(context).blockerPausedSites().contains("localhost"))
            shot("31-adblock-paused")

            // Resume: blocked again
            clickDesc("Menu")
            click(str(R.string.ad_blocker_resume_site))
            assertTrue("resumed page must block again", visible("AD-BLOCKED"))
            shot("32-adblock-resumed")

            // Global toggle off: ad loads
            clickDesc("Menu")
            click(str(R.string.ad_blocker_on))
            assertTrue("disabled blocker must let the ad through", visible("AD-LOADED"))
            assertEquals(false, app.mannybrowser.data.Stores(context).adBlockEnabled)
            shot("33-adblock-disabled")
        } finally { shot("39-adblock-final") }
    }

    @Test
    fun popupBlockingKeepsGestures() {
        launchFresh()
        try {
            open("http://localhost:8765/popup-test")
            assertTrue("popup fixture must load", visible("Popup fixture"))
            Thread.sleep(2500) // give the gestureless window.open its chance
            val before = tabCount()
            assertNotNull("tab count must be readable", before)
            // baseline after open() is the start tab plus the VIEW-intent tab
            assertEquals("gestureless popup must not open a tab", "2", before)
            shot("40-popup-blocked")

            // Tapped link window: no new tab anymore - the landing loads in the SAME tab.
            click("Open with gesture")
            assertTrue("tapped link window must load in the same tab", visible("Popup landing", 15000))
            val countAfter = tabCount()
            assertEquals("real tap must not open a new tab", "2", countAfter)
            shot("41-popup-gesture-allowed")
        } finally { shot("49-popup-final") }
    }

    /** Poll DownloadManager until a fixture download completes. */
    private fun awaitDownload(titlePrefix: String, ms: Long = 30000): Boolean {
        val dm = context.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            dm.query(android.app.DownloadManager.Query()).use { cursor ->
                while (cursor.moveToNext()) {
                    val t = cursor.getString(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE))
                    if (t != null && t.startsWith(titlePrefix) &&
                        cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) ==
                        android.app.DownloadManager.STATUS_SUCCESSFUL) return true
                }
            }
            Thread.sleep(500)
        }
        return false
    }

    @Test
    fun popupWindowDownloadStartsWithoutAsk() {
        launchFresh()
        try {
            openUntil("http://localhost:8765/popup-download", "Popup download fixture")
            assertTrue("fixture must load", visible("Popup download fixture"))
            click("Get file")
            assertTrue("download from a script-opened window must start without answering a question",
                awaitDownload("manny-popup-dl"))
            shot("50-popup-download")
        } finally { shot("59-popup-download-final") }
    }

    @Test
    fun offsitePopupDownloadStarts() {
        launchFresh()
        try {
            open("http://localhost:8765/popup-download-offsite")
            assertTrue("fixture must load", visible("Offsite download fixture"))
            click("Offsite file")
            assertTrue("download must start even when the window lands on another domain",
                awaitDownload("manny-offsite-dl"))
            shot("51-offsite-download")
        } finally { shot("59-offsite-download-final") }
    }

    @Test
    fun strictModeBlocksThirdPartyScripts() {
        launchFresh()
        try {
            open("http://localhost:8765/strict-test")
            assertTrue("both scripts run normally", visible("THIRD-RAN"))
            assertTrue("same-site script runs", visible("SAME-RAN", 3000))
            shot("45-strict-off")
            clickDesc("Menu")
            click(str(R.string.strict_scripts_site))
            assertTrue("same-site script still runs in strict mode", visible("SAME-RAN"))
            Thread.sleep(2000)
            assertFalse("third-party script must be blocked in strict mode", device.hasObject(By.textContains("THIRD-RAN")))
            assertTrue("localhost must be strict", app.mannybrowser.data.Stores(context).strictSites().contains("localhost"))
            shot("46-strict-on")
        } finally {
            app.mannybrowser.data.Stores(context).setStrict("localhost", false)
            shot("49-strict-final")
        }
    }

    @Test
    fun strictVideoAskOffersAllow() {
        launchFresh()
        try {
            open("http://localhost:8765/strict-video")
            assertTrue("third-party script runs normally", visible("THIRD-RAN"))
            clickDesc("Menu")
            click(str(R.string.strict_scripts_site))
            Thread.sleep(2000)
            assertTrue("strict must be on for localhost after menu toggle",
                app.mannybrowser.data.Stores(context).strictSites().contains("localhost"))
            // Emulator stalls can swallow the toggle's reload; navigate again until the block shows.
            var blocked = false
            repeat(4) {
                Thread.sleep(4000)
                if (!device.hasObject(By.textContains("THIRD-RAN"))) { blocked = true; return@repeat }
                open("http://localhost:8765/strict-video")
            }
            assertTrue("third-party script must be blocked in strict mode", blocked)
            assertTrue("video question must appear", visible(str(R.string.strict_video_allow), 60000))
            shot("47-strict-video-ask")
            clickExact(str(R.string.strict_video_allow))
            assertTrue("Allow must turn strict off and reload", visible("THIRD-RAN", 60000))
            assertFalse("localhost must not stay strict", app.mannybrowser.data.Stores(context).strictSites().contains("localhost"))
            shot("48-strict-video-allowed")
        } finally {
            app.mannybrowser.data.Stores(context).setStrict("localhost", false)
            shot("49-strict-video-final")
        }
    }

    @Test
    fun fakeVoiceMessageBubbleIsHidden() {
        launchFresh()
        try {
            open("http://localhost:8765/voice-ad")
            assertTrue("fixture must load", visible("Voice ad fixture"))
            Thread.sleep(4500) // bubble is injected after 600 ms
            assertTrue("normal page text stays", visible("KEEP-ME-VISIBLE", 3000))
            assertFalse("fake voice message bubble must be hidden", device.hasObject(By.textContains("Voice Messages")))
            shot("44-voice-ad-hidden")
        } finally { shot("49-voice-ad-final") }
    }

    @Test
    fun tappedScriptWindowAsksFirst() {
        launchFresh()
        try {
            open("http://localhost:8765/popup-ask")
            assertTrue("fixture must load", visible("Popup ask fixture"))
            Thread.sleep(1500)
            assertEquals("2", tabCount())
            val expectedPrompt = context.getString(R.string.popup_ask, "localhost", "127.0.0.1")
            // No: the window never opens
            click("Play video")
            assertTrue("question must appear", visible(expectedPrompt))
            shot("42-popup-ask")
            click(str(R.string.popup_ask_no))
            Thread.sleep(1500)
            assertEquals("No must leave the tab count alone", "2", tabCount())
            // Yes: the window opens and loads
            click("Play video")
            assertTrue("question must appear again", visible(expectedPrompt))
            click(str(R.string.popup_ask_yes))
            assertTrue("Yes must load the window", visible("Popup landing"))
            assertEquals("3", tabCount())
            shot("43-popup-ask-yes")
        } finally { shot("49-popup-ask-final") }
    }

    @Test
    fun pathRulesAndSiteCosmeticRules() {
        launchFresh()
        try {
            openUntil("http://localhost:8765/adblock-v2-test", "KEEP-ME-VISIBLE")
            Thread.sleep(3000) // cosmetic passes + any late script
            assertTrue("normal content must stay", visible("KEEP-ME-VISIBLE", 3000))
            assertTrue("path rule must block the ad script", visible("PATH-AD-PENDING", 3000))
            assertFalse("blocked script must not run", visible("PATH-AD-LOADED", 1500))
            assertFalse("site-specific cosmetic rule must hide the box", visible("SITE-RULE-SHOULD-HIDE", 1500))
            shot("50-adblock-v2-path-and-site-rules")
        } finally { shot("59-adblock-v2-final") }
    }

    @Test
    fun gesturelessCrossSiteRedirectIsBlocked() {
        launchFresh()
        try {
            open("http://localhost:8765/redirect-test")
            assertTrue("redirect fixture must load", visible("Redirect fixture"))
            Thread.sleep(5000) // script fires location.href after 2.5s
            assertTrue("page must stay put", visible("STAYING-HERE", 3000))
            assertFalse("redirect target must not load", visible("Popup landing", 1500))
            shot("60-redirect-blocked")
        } finally { shot("69-redirect-final") }
    }

    @Test
    fun crossSiteServerRedirectWaitsForExplicitAllow() {
        launchFresh()
        try {
            open("http://localhost:8765/no-bump")
            click("Follow redirects")
            assertTrue("server redirect must be held", visible(str(R.string.redirect_allow_once)))
            assertTrue("original page must remain until approval", visible("Stay on this fixture"))
            assertFalse("server redirect must not land by itself", visible("Cross-site landing fixture", 1500))
            shot("61-server-redirect-held")
            clickExact(str(R.string.redirect_allow_once))
            assertTrue("Allow once must visit the target", visible("Cross-site landing fixture"))
        } finally { shot("62-server-redirect-after-approval") }
    }

    private fun tapNoBumpFixture(text: String, x: Double, y: Double) {
        val node = device.wait(Until.findObject(By.textContains(text)), 3500)
            ?: device.wait(Until.findObject(By.descContains(text)), 2000)
        if (node != null) node.click()
        else {
            // WebView sometimes omits visible nodes from the accessibility tree after focus
            // moves to the Compose redirect bar. Use the fixed, screenshot-checked fixture layout.
            assertEquals(720, device.displayWidth)
            assertEquals(1280, device.displayHeight)
            assertTrue(device.click((device.displayWidth * x).toInt(), (device.displayHeight * y).toInt()))
        }
    }

    @Test
    fun unrelatedTapDoesNotAuthorizeSiteChangeButDirectLinkWorks() {
        launchFresh()
        try {
            open("http://localhost:8765/no-bump")
            tapNoBumpFixture("Play without a link", 0.18, 0.426)
            assertTrue("a click on unrelated content cannot approve a site switch", visible(str(R.string.redirect_keep_blocked)))
            assertTrue("original page stays visible", visible("Stay on this fixture"))
            clickExact(str(R.string.redirect_keep_blocked))
            assertFalse("blocked jump must not load", visible("Cross-site landing fixture", 1500))
            tapNoBumpFixture("Actual other-site link", 0.21, 0.315)
            assertTrue("tap on actual cross-site link must still work", visible("Cross-site landing fixture"))
            open("http://localhost:8765/no-bump")
            tapNoBumpFixture("Local redirect link", 0.18, 0.370)
            assertTrue("same-site redirect still works", visible("Second fixture"))
        } finally { shot("63-real-links-and-local-redirect") }
    }

    @Test
    fun popupOnlyRuleBlocksWindowButNotNormalLink() {
        launchFresh()
        try {
            open("http://localhost:8765/popup-ad-test")
            click("Open filtered popup")
            assertFalse("popup-only destination must not show", visible("Normal page fixture", 1800))
            assertFalse("blocked ad must not ask to open", visible(str(R.string.popup_ask_yes), 1200))
            click("Visit the page directly")
            assertTrue("popup-only rule must not apply to ordinary navigation", visible("Normal page fixture"))
        } finally { shot("64-popup-filter-scope") }
    }

    private fun assertDownloadNotice(title: Int, filePrefix: String) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val stop = android.os.SystemClock.elapsedRealtime() + if (title == R.string.download_notification_started) 16000L else 30000L
        while (android.os.SystemClock.elapsedRealtime() < stop) {
            if (manager.activeNotifications.any { n ->
                n.notification.channelId == "manny_downloads" &&
                    n.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() == str(title) &&
                    n.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.startsWith(filePrefix) == true
                }) return
            Thread.sleep(100)
        }
        val found = manager.activeNotifications.joinToString { n ->
            "${n.notification.channelId}: ${n.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)} / " +
                n.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)
        }
        throw AssertionError("No ${str(title)} notification for $filePrefix. Active: $found")
    }

    @Test
    fun androidDownloadManagerAndStreamPostStartAndFinish() {
        launchFresh()
        try {
            open("http://localhost:8765/notifications")
            click("Get notification test file")
            assertDownloadNotice(R.string.download_notification_started, "manny-notification.bin")
            assertDownloadNotice(R.string.download_notification_finished, "manny-notification.bin")
            click("Get notification test stream")
            assertDownloadNotice(R.string.download_notification_started, "notification")
            assertDownloadNotice(R.string.download_notification_finished, "notification.mp4")
            device.openNotification()
            device.waitForIdle()
            shot("65-download-notifications")
        } finally { device.pressBack() }
    }

    /** Real lists end to end: download all sources, compile, block a known ad URL. Timing goes to the evidence folder. */
    @Test
    fun realListsDownloadCompileAndBlock() {
        val lists = app.mannybrowser.adblock.FilterLists(context)
        val t0 = System.currentTimeMillis()
        assertTrue("all lists must download", lists.refreshNow())
        val t1 = System.currentTimeMillis()
        val engine = app.mannybrowser.adblock.AdBlocker()
        engine.load(lists.cachedTexts())
        val t2 = System.currentTimeMillis()
        val c = engine.compiled!!
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576
        val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
        File(dir, "real-lists.txt").writeText(
            "lists=${lists.cachedTexts().size} rules=${c.ruleCount} download_ms=${t1 - t0} compile_ms=${t2 - t1} heap_mb=$usedMb\n")
        assertTrue("expected a big rule set, got ${c.ruleCount}", c.ruleCount > 50000)
        assertTrue(engine.shouldBlock("https://news.example/", "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(engine.shouldBlock("https://news.example/", "https://www.google-analytics.com/analytics.js"))
        assertFalse(engine.shouldBlock("https://news.example/", "https://news.example/static/app.js"))
        val t3 = System.currentTimeMillis()
        repeat(2000) { engine.shouldBlock("https://news.example/", "https://cdn.news.example/assets/img$it.png?x=1") }
        File(dir, "real-lists.txt").appendText("lookup_2000_ms=${System.currentTimeMillis() - t3}\n")
    }
}
