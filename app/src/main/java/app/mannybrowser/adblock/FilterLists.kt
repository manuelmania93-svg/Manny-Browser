package app.mannybrowser.adblock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads and caches ABP filter lists (EasyList, EasyPrivacy, uBlock Origin lists, Peter Lowe, EasyList Germany).
 *
 * Lists are fetched at runtime (never bundled), refreshed when older than
 * [STALE_MS], and compiled into [AdBlocker] on a background thread. Blocking
 * starts as soon as the first compile finishes; before that the engine
 * simply allows everything.
 *
 * Licenses: EasyList/EasyPrivacy are GPLv3 / CC BY-SA 4.0 - runtime
 * download with attribution (see About/readme) is the standard practice.
 */
class FilterLists(private val context: Context) {

    data class Source(val name: String, val url: String)

    private val dir: File by lazy { File(context.filesDir, "filters").apply { mkdirs() } }
    private val stampFile: File by lazy { File(dir, "updated-at") }

    fun cachedTexts(): List<String> =
        SOURCES.mapNotNull { src ->
            val f = File(dir, "${src.name}.txt")
            if (f.isFile && f.length() > 0) runCatching { f.readText() }.getOrNull() else null
        }

    /** Lists are read one file at a time while compiling, so all ~10 MB never sit in memory at once. */
    fun cachedTextsLazy(): Iterable<String> = Iterable {
        SOURCES.asSequence().mapNotNull { src ->
            val f = File(dir, "${src.name}.txt")
            if (f.isFile && f.length() > 0) runCatching { f.readText() }.getOrNull() else null
        }.iterator()
    }

    fun hasCache(): Boolean = SOURCES.any { File(dir, "${it.name}.txt").let { f -> f.isFile && f.length() > 0 } }

    private val versionFile: File by lazy { File(dir, "lists-version") }
    private fun listsOutdated(): Boolean =
        runCatching { versionFile.readText().trim() }.getOrDefault("") != LISTS_VERSION

    fun isStale(): Boolean {
        val stamp = runCatching { stampFile.readText().trim().toLong() }.getOrDefault(0L)
        return System.currentTimeMillis() - stamp > STALE_MS
    }

    /** Download every list; true when all succeeded. Caller must be off the main thread. */
    fun refreshNow(): Boolean {
        var allOk = true
        for (src in SOURCES) {
            val ok = runCatching { download(src.url, File(dir, "${src.name}.txt")); true }.getOrDefault(false)
            if (!ok) allOk = false
        }
        // Keep going with whatever downloaded: one dead mirror must not cost us the other lists.
        if (allOk) stampFile.writeText(System.currentTimeMillis().toString())
        if (allOk) versionFile.writeText(LISTS_VERSION)
        return allOk
    }

    /**
     * Compile the engine from cache, then refresh in the background when stale.
     * [onReady] fires on the main scope after every successful (re)load.
     */
    fun loadAndRefresh(scope: CoroutineScope, engine: AdBlocker, onReady: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            if (hasCache()) {
                engine.load(cachedTextsLazy())
                launch(Dispatchers.Main) { onReady() }
            }
            // Instrumented UI tests that did not seed lists must not download and compile
            // ~5 MB of rules in the background (slows the emulator, flakes unrelated tests).
            if (!underInstrumentation() && (!hasCache() || isStale() || listsOutdated())) {
                if (refreshNow()) {
                    engine.load(cachedTextsLazy())
                    launch(Dispatchers.Main) { onReady() }
                }
            }
        }
    }

    private fun underInstrumentation(): Boolean =
        runCatching { Class.forName("androidx.test.platform.app.InstrumentationRegistry"); true }.getOrDefault(false)

    private fun download(url: String, dest: File) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 60_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        try {
            conn.connect()
            if (conn.responseCode !in 200..299) throw java.io.IOException("HTTP ${conn.responseCode}")
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (tmp.length() < 10_000) throw java.io.IOException("list too small: ${tmp.length()}")
            tmp.renameTo(dest)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val STALE_MS = 7L * 24 * 60 * 60 * 1000
        /** Bump when [SOURCES] changes so existing installs fetch the new lists right away. */
        const val LISTS_VERSION = "4"
        // Free/open lists only. First two names are kept so older caches stay valid.
        val SOURCES = listOf(
            Source("easylist", "https://easylist.to/easylist/easylist.txt"),
            Source("easyprivacy", "https://easylist.to/easylist/easyprivacy.txt"),
            Source("ubo-filters", "https://ublockorigin.github.io/uAssets/filters/filters.txt"),
            Source("ubo-privacy", "https://ublockorigin.github.io/uAssets/filters/privacy.txt"),
            Source("ubo-badware", "https://ublockorigin.github.io/uAssets/filters/badware.txt"),
            Source("peter-lowe", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext"),
            Source("easylist-germany", "https://easylist.to/easylistgermany/easylistgermany.txt"),
            Source("ubo-annoyances", "https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt"),
            Source("ubo-quick-fixes", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt"),
            Source("ubo-unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt"),
            Source("fanboy-annoyance", "https://secure.fanboy.co.nz/fanboy-annoyance.txt"),
            Source("fanboy-mobile-notifications", "https://secure.fanboy.co.nz/fanboy-mobile-notifications.txt"),
            Source("fanboy-cookie", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt"),
            Source("adguard-popups", "https://filters.adtidy.org/extension/ublock/filters/19.txt"),
            Source("adguard-mobile", "https://filters.adtidy.org/extension/ublock/filters/11.txt"),
            Source("ubo-resource-abuse", "https://ublockorigin.github.io/uAssets/filters/resource-abuse.txt"),
            Source("adguard-base", "https://filters.adtidy.org/extension/ublock/filters/2.txt"),
            Source("easylist-adult-adservers", "https://raw.githubusercontent.com/easylist/easylist/master/easylist_adult/adult_adservers.txt"),
            Source("easylist-adult-thirdparty", "https://raw.githubusercontent.com/easylist/easylist/master/easylist_adult/adult_thirdparty.txt"),
            Source("easylist-adult-block", "https://raw.githubusercontent.com/easylist/easylist/master/easylist_adult/adult_specific_block.txt"),
            Source("easylist-adult-hide", "https://raw.githubusercontent.com/easylist/easylist/master/easylist_adult/adult_specific_hide.txt"),
        )
    }
}
