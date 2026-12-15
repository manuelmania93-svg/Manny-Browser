package app.mannybrowser

import android.content.Context
import android.content.res.Resources
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import java.io.File

/** Instrumented harness only. Disabled unless a diagnostic lane explicitly sets its arguments. */
object DiagnosticTestEnvironment {
    private const val launcher = "com.google.android.apps.nexuslauncher"
    private var cleared = false

    fun verifyLocale(context: Context) {
        val expected = InstrumentationRegistry.getArguments().getString("diagExpectedLocale") ?: return
        val actual = context.resources.configuration.locales[0].language
        val label = context.getString(R.string.search_tabs)
        val expectedLabel = when (expected) {
            "de" -> "Tabs durchsuchen"
            "en" -> "Search tabs"
            else -> error("Unknown diagnostic locale")
        }
        val instrument = InstrumentationRegistry.getInstrumentation()
        val system = Resources.getSystem().configuration.locales[0].language
        val application = context.applicationContext.resources.configuration.locales[0].language
        val testContext = instrument.context.resources.configuration.locales[0].language
        var resumedActivity = "none"
        instrument.runOnMainSync {
            resumedActivity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .joinToString { it.resources.configuration.locales[0].language }
                .ifEmpty { "none" }
        }
        Log.i("MannyDiag", "locale=$actual expected=$expected system=$system application=$application test=$testContext activity=$resumedActivity label=$label")
        assertEquals("Android system resource locale", expected, system)
        assertEquals("Application resource locale", expected, application)
        assertEquals("Target app resource locale", expected, actual)
        assertEquals("Target app tab search translation", expectedLabel, label)
    }

    fun clearConfirmedLauncherAnr(device: UiDevice) {
        if (InstrumentationRegistry.getArguments().getString("diagLauncherHealth") != "true" || cleared) return
        val dialog = By.res("android", "alertTitle").text(java.util.regex.Pattern.compile(
            "Pixel Launcher (isn't responding|reagiert nicht)"
        ))
        if (!device.wait(Until.hasObject(dialog), 1600)) return
        fun focusedLauncherAnr(): Boolean = device.executeShellCommand("dumpsys window displays")
            .lineSequence().any { it.trim().startsWith("mCurrentFocus=Window{") && it.contains("Application Not Responding: $launcher}") }
        if (!focusedLauncherAnr()) return
        val close = device.findObject(By.res("android", "aerr_close")) ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "manny-evidence").apply { mkdirs() }
        runCatching { device.takeScreenshot(File(dir, "launcher-anr-during-startup.png")) }
        runCatching { device.dumpWindowHierarchy(File(dir, "launcher-anr-during-startup.xml")) }
        if (!focusedLauncherAnr() || !device.hasObject(dialog)) return
        close.click()
        cleared = true
        Log.i("MannyDiag", "Closed verified Pixel Launcher ANR before Manny assertion")
        device.wait(Until.gone(dialog), 5000)
    }
}
