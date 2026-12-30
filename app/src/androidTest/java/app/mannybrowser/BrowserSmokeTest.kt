package app.mannybrowser

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.BeforeClass
import java.io.File

@RunWith(AndroidJUnit4::class)
class BrowserSmokeTest {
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
        device.dumpWindowHierarchy(File(dir, "$language-$name.xml"))
    }
    private fun visible(text: String) = device.wait(Until.hasObject(By.textContains(text)), 20000)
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
            try { device.findObject(By.text(text))?.let { node -> node.click(); device.waitForIdle(); return } }
            catch (_: androidx.test.uiautomator.StaleObjectException) { }
            Thread.sleep(250)
        }
        fail("Could not click $text")
    }
    private fun clickDesc(description: String) {
        assertTrue("Missing control: $description", device.wait(Until.hasObject(By.desc(description)), 15000))
        repeat(3) {
            try {
                val target = device.findObject(By.desc(description))
                if (target != null) {
                    if (description == "Tabs") {
                        assertTrue("Tab control must be in top toolbar", target.visibleBounds.centerY() < device.displayHeight / 4)
                        assertEquals("Only one tab control", 1, device.findObjects(By.desc("Tabs")).size)
                        shot("26-top-tab-control")
                    }
                    target.click(); device.waitForIdle(); Thread.sleep(350); return
                }
            } catch (_: androidx.test.uiautomator.StaleObjectException) { }
            Thread.sleep(250)
        }
        fail("Could not click control: $description")
    }
    private fun launch() {
        context.getSharedPreferences("manny",0).edit().clear().commit()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.waitForIdle()
        shot("00-launch-diagnostic")
        if (device.hasObject(By.text("Pixel Launcher isn't responding"))) {
            device.findObject(By.text("Close app"))?.click()
            device.waitForIdle()
        }
        assertTrue("Manny activity not foreground", device.wait(Until.hasObject(By.pkg("app.mannybrowser")), 15000))
    }
    @Test fun shortcutsFormsAndPersistence() {
        context.getSharedPreferences("manny",0).edit().clear().commit()
        launch()
        try {
            assertTrue(device.wait(Until.hasObject(By.desc(str(R.string.add_shortcut))),10000))
            clickDesc(str(R.string.add_shortcut))
            assertTrue(visible(str(R.string.name_label)))
            val fields = device.findObjects(By.clazz("android.widget.EditText"))
            fields[fields.size-2].text = "Example"
            fields.last().text = "https://example.com"
            shot("01-shortcut-form")
            click(str(R.string.save))
            assertTrue("Shortcut not shown", visible("Example"))
            assertEquals("Shortcut not persisted", "https://example.com", app.mannybrowser.data.Stores(context).shortcuts().single().url)
            device.findObject(By.text("Example")).longClick()
            assertTrue(visible(str(R.string.edit_shortcut)))
            val edit = device.findObjects(By.clazz("android.widget.EditText"))
            edit[edit.size-2].text = "Example edited"
            click(str(R.string.save))
            val editDeadline = System.currentTimeMillis() + 5000
            while (app.mannybrowser.data.Stores(context).shortcuts().single().name != "Example edited" && System.currentTimeMillis() < editDeadline) Thread.sleep(50)
            assertEquals("Edit not persisted", "Example edited", app.mannybrowser.data.Stores(context).shortcuts().single().name)
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            assertTrue("Saved shortcut absent after activity restart", visible("Example edited"))
            shot("02-populated-start")
        } finally { shot("03-shortcut-final") }
    }
    @Test fun navigationAndDownload() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Fixture not loaded", visible("Manny fixture"))
            click("Second page")
            assertTrue("Second page not loaded", visible("Second fixture"))
            clickDesc("Back")
            assertTrue("Back did not return", visible("Manny fixture"))
            clickDesc("Forward")
            assertTrue("Forward did not return", visible("Second fixture"))
            if (!visible("Download fixture")) {
                // Slow emulator: the WebView occasionally stalls after back/forward.
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765/second"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                assertTrue("Second page after reload", visible("Second fixture"))
            }
            click("Download fixture")
            val dm = context.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
            var downloaded = false
            val until = System.currentTimeMillis() + 15000
            while (!downloaded && System.currentTimeMillis() < until) {
                dm.query(android.app.DownloadManager.Query()).use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE)).startsWith("manny-test") && cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) == android.app.DownloadManager.STATUS_SUCCESSFUL) downloaded = true
                    }
                }
                if (!downloaded) Thread.sleep(500)
            }
            assertTrue("DownloadManager did not complete fixture", downloaded)
            clickDesc("Menu")
            click(str(R.string.downloads))
            assertTrue("Completed download missing in app", visible("manny-test"))
            shot("15-download-complete")
        } finally { shot("16-navigation-final") }
    }
    @Test fun pageBookmarksHistoryFindThemeFullscreenAndTabs() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("WebView did not render Example Domain", visible("Example Domain"))
            shot("04-loaded")
            // Menu entry bookmarks the current page, bottom star opens the list.
            clickDesc("Menu")
            click(str(R.string.add_bookmark))
            // The star's Compose handler persists on the app thread after uiautomator's
            // click returns; poll instead of asserting on the same millisecond.
            val bookmarkDeadline = System.currentTimeMillis() + 5000
            while (!app.mannybrowser.data.Stores(context).bookmarks().any { it.url.startsWith("https://example.com") }
                && System.currentTimeMillis() < bookmarkDeadline) Thread.sleep(50)
            assertTrue("Bookmark was not persisted", app.mannybrowser.data.Stores(context).bookmarks().any { it.url.startsWith("https://example.com") })
            val bookmarksControl = device.wait(Until.findObjects(By.desc(str(R.string.bookmarks))), 10000)
                ?.lastOrNull()
            assertNotNull("Exact bookmarks control did not become visible", bookmarksControl)
            bookmarksControl!!.click()
            assertTrue("Bookmark list missing page", visible("Example Domain"))
            shot("05-bookmarks")
            device.pressBack()
            clickDesc("Menu")
            shot("06-menu")
            click(str(R.string.history))
            assertTrue("History missing page", visible("example.com"))
            shot("07-history")
            device.pressBack()
            clickDesc("Menu")
            click(str(R.string.find_in_page))
            // The find bar animates in after the menu click returns; poll, and if the
            // bar never appeared reopen the menu and tap the item once more.
            var fields = device.findObjects(By.clazz("android.widget.EditText"))
            repeat(2) {
                val deadline = System.currentTimeMillis() + 5000
                while (fields.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50)
                    fields = device.findObjects(By.clazz("android.widget.EditText"))
                }
                if (fields.isNotEmpty()) return@repeat
                device.pressBack()
                clickDesc("Menu")
                click(str(R.string.find_in_page))
            }
            assertTrue("Find-in-page field missing", fields.isNotEmpty())
            fields.last().text = "domain"
            shot("08-find")
            device.pressBack()
            clickDesc("Menu")
            click(str(R.string.dark_mode))
            val darkDeadline = System.currentTimeMillis() + 5000
            while (!context.getSharedPreferences("manny",0).contains("dark")
                && System.currentTimeMillis() < darkDeadline) Thread.sleep(50)
            assertTrue("Dark-mode override missing", context.getSharedPreferences("manny",0).contains("dark"))
            shot("09-theme")
            clickDesc("Menu")
            click(str(R.string.fullscreen))
            assertTrue("Fullscreen controls still visible", device.wait(Until.gone(By.desc("Menu")), 5000))
            shot("10-fullscreen")
            // Android first-use immersive tutorial intercepts Back. Dismiss only that system overlay.
            val gotIt = device.wait(Until.findObject(By.res("android", "ok")), 2500)
            if (gotIt != null) gotIt.click()
            else device.wait(Until.findObject(By.text("Got it")), 1000)?.click()
            assertTrue("Immersive tutorial still covering app", device.wait(Until.gone(By.res("android", "immersive_cling_title")), 5000))
            device.waitForIdle()
            Thread.sleep(500)
            device.pressBack()
            assertTrue("Could not exit fullscreen", device.wait(Until.hasObject(By.desc("Menu")), 5000))
            clickDesc("Menu")
            click(str(R.string.downloads))
            assertTrue("Download screen absent", visible(str(R.string.downloads)))
            shot("11-downloads-empty")
            device.pressBack()
            clickDesc("Menu")
            click(str(R.string.share))
            assertTrue("Share chooser not opened", device.wait(Until.hasObject(By.pkg("com.android.intentresolver")), 5000))
            shot("12-share-chooser")
            device.pressBack()
            clickDesc("Tabs")
            // Previews live on the grid cards; the overview now opens on the collection list.
            clickDesc(str(R.string.toggle_layout))
            assertTrue("Loaded page preview missing", device.wait(Until.hasObject(By.desc("Page preview")), 10000))
            shot("13-page-preview")
            click(str(R.string.new_tab))
            assertTrue(device.wait(Until.hasObject(By.desc(str(R.string.add_shortcut))),5000))
        } finally { shot("14-final") }
    }
    @Test fun fullscreenBackStandalone() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Fixture not loaded", visible("Manny fixture"))
            clickDesc("Menu")
            click(str(R.string.fullscreen))
            assertTrue("Fullscreen controls still visible", device.wait(Until.gone(By.desc("Menu")), 5000))
            val gotIt = device.wait(Until.findObject(By.res("android", "ok")), 2500)
            if (gotIt != null) gotIt.click()
            else device.wait(Until.findObject(By.text("Got it")), 1000)?.click()
            assertTrue("Immersive tutorial still covering app", device.wait(Until.gone(By.res("android", "immersive_cling_title")), 5000))
            device.waitForIdle()
            Thread.sleep(500)
            shot("20-fullscreen-standalone")
            device.pressBack()
            assertTrue("Back did not exit fullscreen", device.wait(Until.hasObject(By.desc("Menu")), 10000))
            shot("21-fullscreen-exited")
        } finally { shot("22-fullscreen-final") }
    }
    @Test fun mediaDownloaderListsAndDownloads() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765/media-test"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Media fixture not loaded", visible("Media fixture"))
            val found = device.wait(Until.hasObject(By.desc("Download media")), 20000)
            assertTrue("Download media button never appeared", found)
            clickDesc("Download media")
            assertTrue("clip.mp4 not listed", visible("clip.mp4"))
            assertTrue("big.png not listed", visible("big.png"))
            assertTrue("tiny icon must not be listed", !device.hasObject(By.textContains("tiny.png")))
            shot("60-media-sheet")
            click("clip.mp4")
            val dm = context.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
            var downloaded = false
            val until = System.currentTimeMillis() + 15000
            while (!downloaded && System.currentTimeMillis() < until) {
                dm.query(android.app.DownloadManager.Query()).use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE)).startsWith("clip") && cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) == android.app.DownloadManager.STATUS_SUCCESSFUL) downloaded = true
                    }
                }
                if (!downloaded) Thread.sleep(500)
            }
            assertTrue("Media download did not complete", downloaded)
        } finally { shot("61-media-final") }
    }
    @Test fun mediaInsidePlayerFrameIsListed() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765/media-frame-test"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Media frame fixture not loaded", visible("Media frame fixture"))
            val found = device.wait(Until.hasObject(By.desc("Download media")), 25000)
            assertTrue("Download media button never appeared: the video inside the cross-origin player frame was not reported", found)
            clickDesc("Download media")
            assertTrue("video from the player frame not listed", visible("abcdefghijkl.mp4"))
            shot("62-media-frame-sheet")
        } finally { shot("63-media-frame-final") }
    }
    @Test fun addressViewDoubleTapStarAndBack() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765/media-test"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Fixture not loaded", visible("Media fixture"))
            // The favorite star lives in the menu now; the bar shows the URL instead.
            clickDesc("Menu")
            click(str(R.string.add_bookmark))
            clickDesc("Menu")
            click(str(R.string.bookmarks))
            assertTrue("bookmark missing in list", visible("Manny media fixture"))
            clickDesc(str(R.string.delete))
            assertTrue("bookmark not removed", visible(str(R.string.no_bookmarks)))
            device.pressBack()
            if (!visible("Media fixture")) device.pressBack()
            assertTrue("Back did not return to the page", visible("Media fixture"))
            openAddressActions()
            assertAddressActions()
            shot("70-address-double-tap-menu")
            click(str(R.string.delete))
            assertTrue("Delete must clear the field", device.wait(Until.hasObject(By.clazz("android.widget.EditText").text("")), 5000))
            device.pressBack()
            if (!visible("Media fixture")) device.pressBack()
            assertTrue("Back did not return to the page", visible("Media fixture"))
        } finally { shot("71-address-final") }
    }
    private val editText = By.clazz("android.widget.EditText")

    private fun addressField() = checkNotNull(device.wait(Until.findObject(editText), 5000))

    private fun openAddressActions() {
        val c = addressField().visibleCenter
        device.click(c.x, c.y)
        SystemClock.sleep(80)
        device.click(c.x, c.y)
        assertTrue("Double-tap actions did not open", visible(str(R.string.copy_url)))
    }

    private fun assertAddressActions() {
        for (id in listOf(R.string.delete, R.string.copy_url, R.string.open_in_new_tab, R.string.search_in_google_new_tab)) {
            assertTrue("Missing action ${str(id)}", device.hasObject(By.text(str(id))))
        }
    }

    private fun assertFullAddressSelection(expected: String) {
        fun isSelected(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.isEditable && node.text?.toString() == expected &&
                node.textSelectionStart == 0 && node.textSelectionEnd == expected.length) return true
            return (0 until node.childCount).any { isSelected(node.getChild(it)) }
        }
        val deadline = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < deadline) {
            if (isSelected(instrumentation.uiAutomation.rootInActiveWindow)) return
            SystemClock.sleep(100)
        }
        fail("Full address, including scheme, is not selected")
    }

    private fun tabCount(): Int {
        val button = checkNotNull(device.wait(Until.findObject(By.desc("Tabs")), 5000))
        button.text?.toIntOrNull()?.let { return it }
        val bounds = button.visibleBounds
        return device.findObjects(By.text(java.util.regex.Pattern.compile("[0-9]+")))
            .firstOrNull { bounds.contains(it.visibleCenter.x, it.visibleCenter.y) }?.text?.toIntOrNull()
            ?: error("Tab count missing")
    }

    @Test fun addressActionsSelectCopyOpenAndSearchInNewTab() {
        launch()
        val url = "http://localhost:8765/"
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue("Fixture not loaded", visible("Manny fixture"))
        val startingCount = tabCount()

        addressField().click()
        assertFalse("A single tap must only edit", device.hasObject(By.text(str(R.string.copy_url))))
        openAddressActions()
        assertAddressActions()
        assertFullAddressSelection(url)
        shot("72-full-url-and-four-actions")
        click(str(R.string.copy_url))
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        assertEquals(startingCount, tabCount())

        openAddressActions()
        click(str(R.string.open_in_new_tab))
        assertTrue("Original URL did not load in its new tab", visible("Manny fixture"))
        assertEquals(startingCount + 1, tabCount())

        addressField().click()
        val keywords = "manny & browser"
        addressField().text = keywords
        openAddressActions()
        assertAddressActions()
        assertFullAddressSelection(keywords)
        shot("73-keywords-and-actions")
        // Compose reports the child label as enabled even when its menu row is disabled.
        // Check the actual touch behavior: the row must do nothing for keyword text.
        val openLabel = device.findObject(By.text(str(R.string.open_in_new_tab))).visibleCenter
        device.click(openLabel.x, openLabel.y)
        assertTrue("Open in new tab should do nothing for keywords", device.hasObject(By.text(str(R.string.copy_url))))
        assertEquals(startingCount + 1, tabCount())
        click(str(R.string.search_in_google_new_tab))
        assertEquals(startingCount + 2, tabCount())
        assertTrue("Expected the selected keywords in the new Google tab URL",
            device.wait(Until.hasObject(By.textContains("google.com/search?q=manny%20%26%20browser")), 5000))
        shot("74-keywords-new-tab")
    }

    @Test fun siteInfoAndSettingsStandalone() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Fixture not loaded", visible("Manny fixture"))
            clickDesc("Site info")
            assertTrue("Site info sheet absent", visible(str(R.string.cookies_site_data)))
            shot("50-site-info")
            device.pressBack()
            clickDesc("Menu")
            click(str(R.string.settings))
            assertTrue("Settings absent", visible(str(R.string.settings_privacy)))
            shot("51-settings")
            click(str(R.string.desktop_site))
            shot("52-settings-toggled")
        } finally { shot("53-settings-final") }
    }
    @Test fun shareAndTabPreviewStandalone() {
        launch()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:8765"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Fixture not loaded", visible("Manny fixture"))
            clickDesc("Menu")
            click(str(R.string.share))
            assertTrue("Share chooser absent", device.wait(Until.hasObject(By.pkg("com.android.intentresolver")), 10000))
            shot("23-share-standalone")
            device.pressBack()
            clickDesc("Tabs")
            clickDesc(str(R.string.toggle_layout))
            assertTrue("Actual page preview absent", device.wait(Until.hasObject(By.desc("Page preview")), 10000))
            shot("24-tabs-standalone")
            click(str(R.string.new_tab))
            assertTrue("New tab start page absent", device.wait(Until.hasObject(By.desc(str(R.string.add_shortcut))),10000))
        } finally { shot("25-share-tabs-final") }
    }
    @Test fun favoriteTileAppearsOnStartPageWithIcon() {
        val prefs = context.getSharedPreferences("manny", 0)
        prefs.edit().clear().commit()
        prefs.edit().putString("bookmarks",
            "[{\"title\":\"Example Domain\",\"url\":\"https://example.com\"}]").commit()
        // Seed the site icon the browser would have cached after visiting the page.
        val dir = File(context.filesDir, "favicons").apply { mkdirs() }
        File(dir, "example.com.png").delete()
        val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.rgb(46, 107, 240))
        File(dir, "example.com.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.waitForIdle()
        try {
            assertTrue("Manny activity not foreground", device.wait(Until.hasObject(By.pkg("app.mannybrowser")), 15000))
            assertTrue("Favorite tile missing from start page", visible("Example Domain"))
            assertTrue("Favorite tile shows no site icon",
                device.wait(Until.hasObject(By.desc(str(R.string.site_icon))), 10000))
            shot("30-favorite-start-tile")
            // Un-favoriting through the tile removes it again.
            device.findObject(By.text("Example Domain")).longClick()
            assertTrue("Remove-favorite dialog missing", visible(str(R.string.remove_favorite)))
            click(str(R.string.delete))
            assertTrue("Favorite tile still present after removal",
                device.wait(Until.gone(By.text("Example Domain")), 5000))
            assertTrue("Favorite still stored", app.mannybrowser.data.Stores(context).bookmarks().isEmpty())
            shot("31-favorite-tile-removed")
        } finally { shot("32-favorite-tile-final") }
    }

}
