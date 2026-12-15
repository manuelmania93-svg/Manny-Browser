package app.mannybrowser

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.BeforeClass
import java.io.File

@RunWith(AndroidJUnit4::class)
class TabScreenTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun disableSessionPersistence() {
            BrowserState.sessionPersistenceEnabled = false
        }
    }
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun visible(text: String) = device.wait(Until.hasObject(By.text(text)), 15000)
    private fun goneDesc(desc: String) = device.wait(Until.gone(By.desc(desc)), 8000)
    private fun boundsFromSnapshot(attribute: String, value: String, clickableParent: Boolean = false): android.graphics.Rect? {
        val bytes = java.io.ByteArrayOutputStream()
        device.dumpWindowHierarchy(bytes)
        val xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(java.io.ByteArrayInputStream(bytes.toByteArray()))
        val nodes = xml.getElementsByTagName("node")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as org.w3c.dom.Element
            if (node.getAttribute(attribute) == value) {
                var target = node
                if (clickableParent) {
                    while (target.getAttribute("clickable") != "true") {
                        target = target.parentNode as? org.w3c.dom.Element ?: break
                    }
                    if (target.getAttribute("clickable") != "true") continue
                }
                val n = Regex("[0-9]+").findAll(target.getAttribute("bounds")).map { it.value.toInt() }.toList()
                if (n.size == 4 && n[2] > n[0] && n[3] > n[1]) return android.graphics.Rect(n[0], n[1], n[2], n[3])
            }
        }
        return null
    }
    private fun clickAttr(attribute: String, value: String, clickableParent: Boolean = true) {
        val deadline = System.currentTimeMillis() + 10000
        var bounds: android.graphics.Rect? = null
        do {
            bounds = boundsFromSnapshot(attribute, value, clickableParent)
            if (bounds != null) break
            Thread.sleep(150)
        } while (System.currentTimeMillis() < deadline)
        if (bounds == null) shot("missing-$value")
        assertNotNull("Snapshot contains $value", bounds)
        device.click(bounds!!.centerX(), bounds.centerY())
        device.waitForIdle(); Thread.sleep(600)
    }
    private fun clickText(text: String) {
        assertTrue("Missing $text", visible(text))
        clickAttr("text", text)
    }
    private fun clickDesc(desc: String) {
        assertTrue("Missing $desc", device.wait(Until.hasObject(By.desc(desc)), 15000))
        clickAttr("content-desc", desc, clickableParent = true)
    }
    private fun fillDialogField(value: String) {
        if (device.wait(Until.findObject(By.focused(true)), 2500) == null) {
            clickAttr("class", "android.widget.EditText", clickableParent = false)
        }
        val edit = device.wait(Until.findObject(By.focused(true)), 5000)
        assertNotNull("Dialog field focused", edit)
        edit!!.text = value
        device.waitForIdle()
    }
    private fun tabs() {
        assertTrue("Tabs button in browser", device.wait(Until.hasObject(By.desc("Tabs")), 15000))
        clickAttr("content-desc", "Tabs", clickableParent = true)
        Thread.sleep(500)
    }
    private fun shot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
        val lang = context.resources.configuration.locales[0].language
        device.takeScreenshot(File(dir, "$lang-tabscreen-$name.png"))
        device.dumpWindowHierarchy(File(dir, "$lang-tabscreen-$name.xml"))
    }
    private fun launch() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val tabsFound = device.wait(Until.hasObject(By.desc("Tabs")), 20000)
        if (!tabsFound) {
            val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
            val prefix = "tabs-launch-missing-${android.os.SystemClock.uptimeMillis()}"
            fun recordFailure(part: String, capture: () -> Unit) {
                runCatching(capture).onFailure { error ->
                    android.util.Log.w("MannyStartupDiag", "Could not capture $part", error)
                }
            }
            recordFailure("pixels") { device.takeScreenshot(File(dir, "$prefix.png")) }
            recordFailure("hierarchy") { device.dumpWindowHierarchy(File(dir, "$prefix.xml")) }
            recordFailure("activity") {
                File(dir, "$prefix-activities.txt").writeText(device.executeShellCommand("dumpsys activity activities"))
            }
            recordFailure("window") {
                File(dir, "$prefix-windows.txt").writeText(device.executeShellCommand("dumpsys window"))
            }
        }
        assertTrue(tabsFound)
    }
    private fun open(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue("Page loaded for $url", device.wait(Until.hasObject(By.desc("Tabs")), 15000))
        Thread.sleep(1500)
    }

    @Test fun headerSearchAndLayoutToggle() {
        launch()
        open("http://localhost:8765")
        open("http://localhost:8765/second")
        tabs()
        assertTrue("Options button", device.wait(Until.hasObject(By.desc(str(R.string.tab_options))), 10000))
        assertTrue("Layout toggle", device.wait(Until.hasObject(By.desc(str(R.string.toggle_layout))), 10000))
        assertTrue("New tab tile", device.wait(Until.hasObject(By.desc(str(R.string.new_tab))), 10000))
        assertTrue("Search bar hint", visible(str(R.string.search_tabs)))
        shot("header")

        // Search flattens the grid and filters cards by title or URL.
        clickAttr("text", str(R.string.search_tabs), clickableParent = false)
        val field = device.wait(Until.findObject(By.focused(true)), 5000)
        assertNotNull("Search field focused", field)
        field!!.text = "Manny"
        device.waitForIdle(); Thread.sleep(1000)
        shot("search-filtered")
        assertTrue("Matching card visible", device.wait(Until.hasObject(By.text("Manny fixture")), 5000))
        assertTrue("Non-matching card filtered out",
            device.wait(Until.gone(By.text("Second fixture")), 5000))

        // Clear search, then switch to list mode and back.
        field.text = ""
        device.waitForIdle(); Thread.sleep(800)
        clickDesc(str(R.string.toggle_layout))
        shot("list-mode")
        assertTrue("List shows site row", device.wait(Until.hasObject(By.text("localhost")), 5000))
        clickDesc(str(R.string.toggle_layout))
        assertTrue("Back in grid: group card count", visible(str(R.string.tab_count, 2)))
        shot("grid-mode")
    }

    @Test fun manualGroupCreateRenameRecolorClose() {
        launch()
        open("http://localhost:8765")
        open("http://localhost:8765/second")
        tabs()
        // Both localhost tabs sit on one automatic group card; select it and form a manual group.
        clickDesc(str(R.string.tab_options))
        clickText(str(R.string.select_tabs))
        shot("selecting")
        clickDesc(str(R.string.select_tab, "localhost"))
        shot("selected")
        clickText(str(R.string.new_group_action, 2))
        assertTrue("Name dialog", visible(str(R.string.edit_group_name)))
        fillDialogField("MyGroup")
        clickText(str(R.string.save))
        shot("group-created")
        assertTrue("Group card with name", visible("MyGroup"))
        assertTrue("Group card count", visible(str(R.string.tab_count, 2)))

        // Rename it.
        clickDesc(str(R.string.group_options))
        clickText(str(R.string.edit_group_name))
        fillDialogField("Renamed")
        clickText(str(R.string.save))
        shot("group-renamed")
        assertTrue("Renamed group card", visible("Renamed"))
        assertTrue("Old name gone", device.wait(Until.gone(By.text("MyGroup")), 5000))

        // Recolor it (visual change, exercise the dialog and persist the pick).
        clickDesc(str(R.string.group_options))
        clickText(str(R.string.edit_group_color))
        assertTrue("Color dialog", visible(str(R.string.edit_group_color)))
        clickDesc("color_2")
        Thread.sleep(500)
        shot("group-recolored")

        // Close the group: its tabs close with it.
        clickDesc(str(R.string.group_options))
        clickText(str(R.string.close_group))
        shot("group-closed")
        assertTrue("Group card gone", device.wait(Until.gone(By.text("Renamed")), 5000))
        assertEquals("Only the fresh tab remains", 1,
            device.findObjects(By.desc(str(R.string.close_tab))).size)
    }

    @Test fun deleteGroupKeepsTabs() {
        launch()
        open("http://localhost:8765")
        open("http://localhost:8765/second")
        tabs()
        clickDesc(str(R.string.tab_options))
        clickText(str(R.string.select_tabs))
        clickDesc(str(R.string.select_tab, "localhost"))
        clickText(str(R.string.new_group_action, 2))
        fillDialogField("KeepTabs")
        clickText(str(R.string.save))
        assertTrue("Group card with name", visible("KeepTabs"))
        clickDesc(str(R.string.group_options))
        clickText(str(R.string.delete_group))
        shot("group-deleted")
        assertTrue("Group card gone", device.wait(Until.gone(By.text("KeepTabs")), 5000))
        // The two tabs fall back to their automatic same-site card.
        assertTrue("Automatic site card back", visible("localhost"))
        assertTrue("Two tabs still there", visible(str(R.string.tab_count, 2)))
    }
    @Test fun dragOneTabOntoAnotherCreatesGroup() {
        launch()
        open("http://localhost:8765")
        open("http://127.0.0.1:8765/second")
        tabs()
        // Drag-to-group is a grid gesture; the overview now opens on the collection list.
        clickDesc(str(R.string.toggle_layout))
        Thread.sleep(500)
        assertTrue("First card", visible("Manny fixture"))
        assertTrue("Second card", visible("Second fixture"))
        val a = boundsFromSnapshot("text", "Manny fixture")!!
        val b = boundsFromSnapshot("text", "Second fixture")!!
        shot("drag-before")
        holdAndDrag(a.centerX(), a.centerY() + 200, b.centerX(), b.centerY() + 200)
        device.waitForIdle(); Thread.sleep(1200)
        shot("drag-after")
        assertTrue("Group name dialog after dropping tab onto tab", visible(str(R.string.save)))
        fillDialogField("Dragged")
        clickText(str(R.string.save))
        assertTrue("Group card with name", visible("Dragged"))
    }


    @Test fun dragCollapsedGroupOntoSingleTabCombines() {
        val prefs = context.getSharedPreferences("manny", android.content.Context.MODE_PRIVATE)
        val beforeMode = prefs.getBoolean("tab_overview_list", true)
        val previousSession = prefs.getString("session", null)
        BrowserState.sessionPersistenceEnabled = true
        val titles = (1..8).map { "Combo fixture " + it.toString().padStart(2, '0') }
        val seed = app.mannybrowser.data.Session(
            titles.map { app.mannybrowser.data.SessionTab(null, it) },
            listOf(app.mannybrowser.data.SessionGroup("Combo group", 0, listOf(0, 1, 2, 3))),
            titles.lastIndex
        )
        try {
            prefs.edit().putBoolean("tab_overview_list", true).commit()
            app.mannybrowser.data.Stores(context).saveSession(seed)
            launch()
            tabs()
            assertTrue("Collapsed group visible", visible("Combo group"))
            val loose = "Combo fixture 07"
            assertTrue("Loose tab visible", visible(loose))
            val groupCard = boundsFromSnapshot("text", "Combo group", clickableParent = true)!!
            val looseCard = boundsFromSnapshot("text", loose, clickableParent = true)!!
            shot("group-drag-before")
            holdAndDrag(groupCard.centerX(), groupCard.centerY(), looseCard.centerX(), looseCard.centerY())
            device.waitForIdle(); Thread.sleep(1200)
            shot("group-drag-after")
            assertFalse("Old group card gone", device.hasObject(By.text("Combo group")))
            assertFalse("Dropped-on tab no longer a loose card", device.hasObject(By.text(loose)))
            val saved = app.mannybrowser.data.Stores(context).loadSession()!!
            assertEquals("One combined group persisted", 1, saved.groups.size)
            assertEquals("Combined group holds the tab plus all four members", 5, saved.groups[0].members.size)
        } finally {
            BrowserState.sessionPersistenceEnabled = false
            prefs.edit().putBoolean("tab_overview_list", beforeMode).putString("session", previousSession).commit()
        }
    }

    @Test fun dragGroupOntoGroupTopEdgeReordersSection() {
        val prefs = context.getSharedPreferences("manny", android.content.Context.MODE_PRIVATE)
        val beforeMode = prefs.getBoolean("tab_overview_list", true)
        val previousSession = prefs.getString("session", null)
        BrowserState.sessionPersistenceEnabled = true
        val titles = (1..6).map { "Order fixture " + it.toString().padStart(2, '0') }
        val seed = app.mannybrowser.data.Session(
            titles.map { app.mannybrowser.data.SessionTab(null, it) },
            listOf(
                app.mannybrowser.data.SessionGroup("Order group A", 0, listOf(0, 1)),
                app.mannybrowser.data.SessionGroup("Order group B", 1, listOf(2, 3))
            ),
            titles.lastIndex
        )
        try {
            prefs.edit().putBoolean("tab_overview_list", true).commit()
            app.mannybrowser.data.Stores(context).saveSession(seed)
            launch()
            tabs()
            assertTrue("Group A visible", visible("Order group A"))
            assertTrue("Group B visible", visible("Order group B"))
            val cardA = boundsFromSnapshot("text", "Order group A", clickableParent = true)!!
            val cardB = boundsFromSnapshot("text", "Order group B", clickableParent = true)!!
            shot("group-reorder-before")
            holdAndDrag(cardB.centerX(), cardB.centerY(), cardA.centerX(), cardA.top + 4)
            device.waitForIdle(); Thread.sleep(1200)
            shot("group-reorder-after")
            val saved = app.mannybrowser.data.Stores(context).loadSession()!!
            assertEquals("Group B moved before group A", listOf("Order group B", "Order group A"), saved.groups.map { it.name })
            assertEquals("Both groups kept their members", listOf(2, 2), saved.groups.map { it.members.size })
        } finally {
            BrowserState.sessionPersistenceEnabled = false
            prefs.edit().putBoolean("tab_overview_list", beforeMode).putString("session", previousSession).commit()
        }
    }

    @Test fun longListDragScrollsFromPinnedSearchAndPersistsExactInsertion() {
        val prefs = context.getSharedPreferences("manny", android.content.Context.MODE_PRIVATE)
        val beforeMode = prefs.getBoolean("tab_overview_list", true)
        val previousSession = prefs.getString("session", null)
        BrowserState.sessionPersistenceEnabled = true
        val titles = (1..48).map { "Drag fixture " + it.toString().padStart(2, '0') }
        val seed = app.mannybrowser.data.Session(
            titles.map { app.mannybrowser.data.SessionTab(null, it) },
            listOf(app.mannybrowser.data.SessionGroup("Collapsed fixture group", 0, listOf(0, 1, 2, 3))),
            titles.lastIndex
        )
        try {
            prefs.edit().putBoolean("tab_overview_list", true).commit()
            app.mannybrowser.data.Stores(context).saveSession(seed)
            launch()
            tabs()
            assertTrue("Collapsed group visible", visible("Collapsed fixture group"))
            val first = "Drag fixture 05"
            val dragged = titles.last()
            val search = boundsFromSnapshot("text", str(R.string.search_tabs))!!
            val x = search.centerX()
            val startY = device.displayHeight * 4 / 5
            val endY = search.bottom + 80
            repeat(14) {
                if (!device.hasObject(By.text(dragged))) device.swipe(x, startY, x, endY, 20)
            }
            assertTrue("Last fixture tab visible", visible(dragged))
            assertFalse("Initial target is offscreen", device.hasObject(By.text(first)))
            val row = boundsFromSnapshot("text", dragged, clickableParent = true)!!
            val density = context.resources.displayMetrics.density
            // Hold at the upper rim of pinned search, beyond the old 48 dp overshoot.
            val edgeY = search.centerY() - (26 * density).toInt()
            val down = android.os.SystemClock.uptimeMillis()
            fun event(action: Int, y: Int) {
                val movement = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
                movement.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(inst.uiAutomation.injectInputEvent(movement, true)) } finally { movement.recycle() }
            }
            val start = row.centerY()
            event(android.view.MotionEvent.ACTION_DOWN, start)
            var released = false
            try {
                Thread.sleep(850)
                for (step in 1..8) {
                    event(android.view.MotionEvent.ACTION_MOVE, start + (edgeY - start) * step / 8)
                    Thread.sleep(40)
                }
                // No MOVE events during the hold. The row must be reached by the drag's frame loop.
                val until = android.os.SystemClock.uptimeMillis() + 42000
                // The first loose row appears before the list has reached its upper stop.
                // Take a drop coordinate only after the row has settled, without injecting moves.
                var previous: android.graphics.Rect? = null
                var target: android.graphics.Rect? = null
                while (android.os.SystemClock.uptimeMillis() < until) {
                    if (device.hasObject(By.text(first))) {
                        val sample = boundsFromSnapshot("text", first, clickableParent = true)
                        if (sample != null && sample == previous) {
                            target = sample
                            break
                        }
                        previous = sample
                    }
                    Thread.sleep(300)
                }
                if (target == null) shot("long-list-edge-timeout")
                assertTrue("Stationary search hold reaches a stable first loose tab", target != null)
                assertTrue("Collapsed group still visible", visible("Collapsed fixture group"))
                shot("long-list-search-hold")
                val stableTarget = checkNotNull(target)
                val liftY = stableTarget.top + (stableTarget.height() * 0.16f).toInt()
                event(android.view.MotionEvent.ACTION_MOVE, liftY)
                Thread.sleep(100)
                event(android.view.MotionEvent.ACTION_UP, liftY)
                released = true
            } finally {
                if (!released) runCatching { event(android.view.MotionEvent.ACTION_CANCEL, edgeY) }
            }
            device.waitForIdle()
            shot("long-list-insertion")
            val saved = app.mannybrowser.data.Stores(context).loadSession()!!
            assertEquals("Exact persisted insertion before fixture 05", titles.take(4) + listOf(dragged) + titles.subList(4, titles.lastIndex), saved.tabs.map { it.title })
            assertEquals("Collapsed group unchanged", seed.groups, saved.groups)
        } finally {
            BrowserState.sessionPersistenceEnabled = false
            prefs.edit().putBoolean("tab_overview_list", beforeMode).putString("session", previousSession).commit()
        }
    }

    /** Real-finger drag: touch down, hold past the long-press timeout, move in steps, release. */
    private fun holdAndDrag(x1: Int, y1: Int, x2: Int, y2: Int) {
        fun sh(c: String) { device.executeShellCommand(c).let { } }
        sh("input touchscreen motionevent DOWN $x1 $y1")
        Thread.sleep(900)
        for (i in 1..12) {
            sh("input touchscreen motionevent MOVE ${x1 + (x2 - x1) * i / 12} ${y1 + (y2 - y1) * i / 12}")
            Thread.sleep(60)
        }
        Thread.sleep(300)
        sh("input touchscreen motionevent UP $x2 $y2")
    }
}
