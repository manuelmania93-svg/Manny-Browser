package app.mannybrowser

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.mannybrowser.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TabHistoryTest {
    @Test fun overflowRestoresTogetherAndDeletesWithoutClosingTabs() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        DiagnosticTestEnvironment.verifyLocale(context)
        val device = UiDevice.getInstance(inst)
        val history = TabHistoryStore(context)
        val entry = TabHistoryEntry("neutral-emulator-session", 1L, Session(
            listOf(SessionTab(null, "Fixture A"), SessionTab(null, "Fixture B")),
            listOf(SessionGroup("Fixture collection", 2, listOf(0, 1))),
            1
        ))
        fun text(id: Int) = context.getString(id)
        fun shot(name: String) {
            val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
            val locale = context.resources.configuration.locales[0].language
            device.takeScreenshot(File(dir, "$locale-tab-history-$name.png"))
            device.dumpWindowHierarchy(File(dir, "$locale-tab-history-$name.xml"))
        }
        fun click(label: String) {
            val node = device.wait(Until.findObject(By.text(label)), 12000)
            assertNotNull("Missing $label", node)
            node!!.click()
        }
        fun openHistory(phase: String) {
            DiagnosticTestEnvironment.clearConfirmedLauncherAnr(device)
            val tabs = device.wait(Until.findObject(By.desc("Tabs")), 15000)
            assertNotNull("Tabs button", tabs)
            tabs!!.click()
            val menu = device.wait(Until.findObject(By.desc(text(R.string.tab_options))), 12000)
            assertNotNull("Tab overview options", menu)
            menu!!.click()
            val closeAllVisible = device.wait(Until.hasObject(By.text(text(R.string.close_all))), 10000)
            shot("overflow-$phase")
            assertTrue("Tab History is in the overflow beside Close all", closeAllVisible)
            click(text(R.string.tab_history))
        }
        val previousPersistence = BrowserState.sessionPersistenceEnabled
        try {
            BrowserState.sessionPersistenceEnabled = true
            Stores(context).saveSession(Session(listOf(SessionTab(null, "Existing fixture")), emptyList(), 0))
            assertTrue(history.add(entry)) // Neutral setup only. Production capture trigger remains unwired.
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            openHistory("before-reopen")
            assertTrue(device.wait(Until.hasObject(By.text(text(R.string.tab_history_reopen))), 10000))
            shot("saved-session")
            click(text(R.string.tab_history_reopen))
            val deadline = android.os.SystemClock.uptimeMillis() + 8000
            var restored = Stores(context).loadSession()
            while (restored?.tabs?.size != 3 && android.os.SystemClock.uptimeMillis() < deadline) {
                Thread.sleep(100)
                restored = Stores(context).loadSession()
            }
            assertEquals(listOf("Existing fixture", "Fixture A", "Fixture B"), restored!!.tabs.map { it.title })
            assertEquals(listOf(SessionGroup("Fixture collection", 2, listOf(1, 2))), restored.groups)
            assertEquals(2, restored.current)
            openHistory("after-reopen")
            click(text(R.string.delete))
            assertTrue(device.wait(Until.hasObject(By.text(text(R.string.tab_history_delete_title))), 10000))
            val confirms = device.wait(Until.findObjects(By.text(text(R.string.delete))), 10000)
            assertNotNull(confirms)
            confirms!!.last().click()
            assertTrue(device.wait(Until.hasObject(By.text(text(R.string.tab_history_empty))), 10000))
            shot("deleted")
            assertTrue(history.entries().isEmpty())
            assertEquals(3, Stores(context).loadSession()!!.tabs.size)
        } finally {
            history.delete(entry.id)
            BrowserState.sessionPersistenceEnabled = previousPersistence
        }
    }
}
