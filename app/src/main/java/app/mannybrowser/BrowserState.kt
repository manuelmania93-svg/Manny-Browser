package app.mannybrowser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil
import android.webkit.CookieManager
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.JsResult
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.mannybrowser.data.Bookmark
import app.mannybrowser.data.HistoryEntry
import app.mannybrowser.data.Shortcut
import app.mannybrowser.data.Stores
import app.mannybrowser.data.TabHistoryEntry
import app.mannybrowser.data.TabHistoryStore
import app.mannybrowser.adblock.AdBlocker
import app.mannybrowser.adblock.FilterLists
import app.mannybrowser.adblock.NavigationGuard
import app.mannybrowser.adblock.PopupPolicy
import app.mannybrowser.download.DownloadNotifications
import app.mannybrowser.update.AppUpdate
import app.mannybrowser.update.UpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

enum class Overlay { NONE, TABS, TAB_HISTORY, BOOKMARKS, HISTORY, DOWNLOADS, UPDATE, SETTINGS, ADDRESS }

class Tab(val id: Long, val webView: WebView) {
    var url by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    /** Restored tab not yet loaded; the URL loads on first activation so a big session does not spawn N parallel page loads. */
    var pendingUrl: String? = null
    var preview by mutableStateOf<Bitmap?>(null)
    var favicon by mutableStateOf<Bitmap?>(null)
    /** Last time this tab loaded content; shown as the group's "updated" line in the tab overview. */
    var updatedAt by mutableStateOf(System.currentTimeMillis())
    /** Load start time while a page load is in flight, 0 when idle. Used to find stuck loads. */
    var loadingSince by mutableStateOf(0L)
    /** Media found on the current page (network sniffer + page scan); cleared when a new page starts. */
    val foundMedia = mutableStateListOf<app.mannybrowser.media.FoundMedia>()
    /** Opened via window.open / target=_blank. Auto-closed when its load is ad-blocked or it stays
     *  about:blank; cleared once real content finishes loading so legit popups become normal tabs. */
    var isPopup: Boolean = false
    /** Last top-level URL approved by browser input or the navigation gate. */
    @Volatile var approvedPage: String? = null
    /** Only the first redirect question from one page is shown. */
    var redirectOffered = false
    /** Pull-to-refresh: set by the swipe container while a gesture reload is in flight;
     *  fired (and cleared) when the reloaded page finishes so the spinner can hide. */
    var refreshDoneListener: (() -> Unit)? = null
    /** Exact destination of the visible link tapped to create this popup shell. */
    @Volatile var tappedPopupLink: String? = null
    /** A popup shell already probed and found to be a download; do not probe or close it twice. */
    @Volatile var downloadProbed: Boolean = false
    /** Scripts strict mode blocked on the current page; reset when a new page starts. */
    @Volatile var strictBlockedCount: Int = 0
    /** A <video> element appeared on the current page; reset when a new page starts. */
    @Volatile var videoSeen: Boolean = false
    /** The strict-mode video question was answered No on this page; reset when a new page starts. */
    @Volatile var strictVideoDismissed: Boolean = false
    /** Window opened by a tapped script (no link): its first request is held until the user answers the popup prompt. */
    @Volatile var heldPopup: Boolean = false
    /** A tapped link window that must not become a tab: its first real page moves into the opener tab. */
    @Volatile var sameTabSteal: Boolean = false
    @Volatile var heldUrl: String? = null
    var openerTabId: Long = -1L
    @Volatile var openerPage: String? = null
}

/** A script-opened window waiting for Yes / No. */
class PendingPopup(val tabId: Long, val url: String, val host: String, val fromHost: String)

/** A cross-site redirect held back until the user chooses Allow once or Keep blocked. */
class PendingRedirect(val tabId: Long, val url: String, val host: String)

/** Manually created, named and colored tab group. Lives as long as its tabs (in-memory, like tabs). */
class TabGroup(val id: Long, name: String, colorIndex: Int, members: List<Long>) {
    var name by mutableStateOf(name)
    var colorIndex by mutableIntStateOf(colorIndex)
    /** Last structural change (create/rename/recolor/member add or remove). */
    var updatedAt by mutableStateOf(System.currentTimeMillis())
    val tabIds = mutableStateListOf<Long>().apply { addAll(members) }
}

@SuppressLint("SetJavaScriptEnabled")
class BrowserState(
    private val context: Context,
    private val withDownloadNotifications: (() -> Unit) -> Unit = { it() }
) {
    val stores = Stores(context)
    val favicons = app.mannybrowser.data.FaviconStore(context)
    /** Bumped whenever a favicon is saved so start-page tiles reload their icon. */
    var faviconTick by mutableIntStateOf(0)
    var darkModeOverride by mutableStateOf(stores.darkModeOverride)
    val tabs = mutableStateListOf<Tab>()
    var currentTabIndex by mutableIntStateOf(-1)
    var overlay by mutableStateOf(Overlay.NONE)
    var fullscreen by mutableStateOf(false)
    var findBarOpen by mutableStateOf(false)
    var menuOpen by mutableStateOf(false)
    /** URL of a link the user long-pressed; non-null shows the link menu in BrowserScreen. */
    var linkMenuUrl by mutableStateOf<String?>(null)
    var siteInfoOpen by mutableStateOf(false)
    var mediaSheetOpen by mutableStateOf(false)
    var desktopSite by mutableStateOf(false)
    // --- Ad & popup blocker ---
    val adBlocker = AdBlocker()
    private val filterLists = FilterLists(context)
    var adBlockEnabled by mutableStateOf(stores.adBlockEnabled)
    var popupBlockEnabled by mutableStateOf(stores.popupBlockEnabled)
    var blockerPausedSites by mutableStateOf(stores.blockerPausedSites())
    var blockedInSession by mutableIntStateOf(0)
    var adBlockReady by mutableStateOf(false)
    private var lastPopupToast = 0L

    fun isBlockerPaused(url: String?): Boolean {
        val host = AdBlocker.hostOf(url) ?: return false
        return AdBlocker.matches(blockerPausedSites, host)
    }

    var strictSites by mutableStateOf(stores.strictSites())

    fun isStrict(url: String?): Boolean {
        val host = AdBlocker.hostOf(url) ?: return false
        return AdBlocker.matches(strictSites, host)
    }

    /** Strict mode for the current site: every third-party script file is blocked until switched off. */
    fun toggleStrictSite() {
        val t = currentTab ?: return
        val host = AdBlocker.hostOf(t.url) ?: return
        stores.setStrict(host, !AdBlocker.matches(strictSites, host))
        strictSites = stores.strictSites()
        t.webView.reload()
    }

    /** Site whose videos may need the scripts strict mode blocked; shows the one-tap allow question. */
    var strictVideoAsk by mutableStateOf<String?>(null)

    /**
     * App-side fallback for the early script's video report: after strict mode blocked its first script,
     * look for a <video> element on that tab's page directly, so the offer does not depend on page JS.
     */
    private fun scheduleStrictVideoProbe(tab: Tab) {
        val wv = tab.webView
        android.util.Log.w("MannyAsk", "probe scheduled tab=" + tab.id + " url=" + tab.url)
        val probe = Runnable {
            // Do not stop at videoSeen: a probe callback can land while a new page just reset
            // strictBlockedCount, and then the ask would be lost for the whole page.
            android.util.Log.w("MannyAsk", "probe fire tab=" + tab.id + " count=" + tab.strictBlockedCount +
                " dismissed=" + tab.strictVideoDismissed + " ask=" + strictVideoAsk + " strict=" + isStrict(tab.url) + " url=" + tab.url)
            if (strictVideoAsk != null || tab.strictBlockedCount == 0 || tab.strictVideoDismissed) return@Runnable
            if (!isStrict(tab.url)) return@Runnable
            wv.evaluateJavascript("document.querySelector('video')?'1':'0'") { r ->
                android.util.Log.w("MannyAsk", "probe js tab=" + tab.id + " r=" + r)
                if (r != null && r.contains("1")) {
                    tab.videoSeen = true
                    maybeAskStrictVideo(tab)
                }
            }
        }
        mediaHandler.postDelayed(probe, 2500)
        mediaHandler.postDelayed(probe, 7000)
        mediaHandler.postDelayed(probe, 15000)
        mediaHandler.postDelayed(probe, 30000)
    }

    /** Ask once per page when strict mode blocked scripts and the page has a video element. */
    private fun maybeAskStrictVideo(tab: Tab) {
        if (strictVideoAsk != null || tab.strictVideoDismissed) { android.util.Log.w("MannyAsk", "ask skip: ask=" + strictVideoAsk + " dismissed=" + tab.strictVideoDismissed); return }
        if (!adBlockEnabled || !isStrict(tab.url)) { android.util.Log.w("MannyAsk", "ask skip: adBlock=" + adBlockEnabled + " strict=" + isStrict(tab.url) + " url=" + tab.url); return }
        if (!tab.videoSeen || tab.strictBlockedCount == 0) { android.util.Log.w("MannyAsk", "ask skip: videoSeen=" + tab.videoSeen + " count=" + tab.strictBlockedCount); return }
        strictVideoAsk = AdBlocker.hostOf(tab.url) ?: return
        android.util.Log.w("MannyAsk", "ask SET for " + strictVideoAsk)
    }

    /** Yes on the video question: strict mode off for this site (reloads the tab). */
    fun allowStrictVideo() {
        strictVideoAsk = null
        if (isStrict(currentTab?.url)) toggleStrictSite()
    }

    /** No on the video question: keep blocking, ask again on the next page. */
    fun denyStrictVideo() {
        strictVideoAsk = null
        currentTab?.strictVideoDismissed = true
    }

    fun toggleAdBlock() {
        adBlockEnabled = !adBlockEnabled
        stores.adBlockEnabled = adBlockEnabled
        clearEarlyCache()
        currentTab?.let { if (it.url != null) it.webView.reload() }
    }

    fun toggleSitePause() {
        val t = currentTab ?: return
        val host = AdBlocker.hostOf(t.url) ?: return
        val paused = AdBlocker.matches(blockerPausedSites, host)
        stores.setBlockerPaused(host, !paused)
        blockerPausedSites = stores.blockerPausedSites()
        clearEarlyCache()
        t.webView.reload()
    }

    /** Closes a popup tab that turned out to be an ad (blocked load) or a dead about:blank shell. */
    private fun closePopupTab(tab: Tab) {
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx >= 0) { onPopupBlocked(); closeTab(idx) }
    }

    var pendingRedirect by mutableStateOf<PendingRedirect?>(null)

    fun allowPendingRedirect() {
        val p = pendingRedirect ?: return
        pendingRedirect = null
        currentTab?.takeIf { it.id == p.tabId }?.let { loadChosenUrl(it, p.url) }
    }

    fun keepRedirectBlocked() { pendingRedirect = null }

    var pendingPopup by mutableStateOf<PendingPopup?>(null)
    private var popupAsks = 0
    private var popupAskResetAt = 0L

    private fun closeTabById(id: Long) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx >= 0) closeTab(idx)
    }

    fun denyPendingPopup() {
        val p = pendingPopup ?: return
        pendingPopup = null
        closeTabById(p.tabId)
    }

    fun allowPendingPopup(background: Boolean, closeOpener: Boolean) {
        val p = pendingPopup ?: return
        pendingPopup = null
        val child = tabs.firstOrNull { it.id == p.tabId } ?: return
        child.heldPopup = false
        child.heldUrl = null
        loadChosenUrl(child, p.url)
        val opener = tabs.indexOfFirst { it.id == child.openerTabId }
        if (!background) {
            activateTab(tabs.indexOfFirst { it.id == child.id })
        }
        if (closeOpener && opener >= 0) {
            val oid = child.openerTabId
            closeTabById(oid)
        }
    }

    /** Rate limit for popup questions: one open at a time, at most 3 per 30 seconds. */
    private fun mayAskPopup(): Boolean {
        val now = System.currentTimeMillis()
        if (now - popupAskResetAt > 30_000) { popupAskResetAt = now; popupAsks = 0 }
        if (pendingPopup != null || popupAsks >= 3) return false
        popupAsks++
        return true
    }

    private fun isAdPopup(from: String?, target: String, host: String?): Boolean =
        adBlockEnabled && !isBlockerPaused(from) && (PopupPolicy.isRedirectHost(host) ||
            PopupPolicy.isClickTrackerUrl(target) || adBlocker.shouldBlock(from, target, AdBlocker.TYPE_POPUP) ||
            adBlocker.shouldBlock(from, target, AdBlocker.TYPE_DOCUMENT))

    private fun onPopupBlocked() {
        val now = System.currentTimeMillis()
        if (now - lastPopupToast < 2500) return
        lastPopupToast = now
        Toast.makeText(context, context.getString(R.string.popup_blocked), Toast.LENGTH_SHORT).show()
    }

    /** Enqueue a file with the system DownloadManager, with the page's cookies and user agent. */
    private fun startDownload(dlUrl: String, userAgent: String? = null, contentDisposition: String? = null,
                              mimeType: String? = null, referer: String? = null) {
        // Video hosts (LuluStream, Doodstream-style) hand out the HLS playlist itself as the
        // "download": saving that 2 KB text file is useless. Route playlists to the stream
        // downloader, which fetches the segments and saves one MP4.
        val dlExt = app.mannybrowser.media.MediaSniffer.extensionOf(dlUrl)
        val dlMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        val cdNamesPlaylist = contentDisposition?.lowercase()?.contains(".m3u8") == true
        if (dlExt == "m3u8" || dlMime == "application/vnd.apple.mpegurl" || dlMime == "application/x-mpegurl" || cdNamesPlaylist) {
            // The referer must be the page the player ran on - CDNs (cdn-tnmr.org etc.) 403 the
            // playlist and segment fetches without it. A download shell has no URL of its own,
            // so callers pass the opener tab's URL; only fall back to the current tab.
            downloadStream(app.mannybrowser.media.FoundMedia(
                dlUrl, app.mannybrowser.media.MediaKind.STREAM,
                app.mannybrowser.media.MediaSniffer.fileName(dlUrl, app.mannybrowser.media.MediaKind.STREAM),
                referer ?: currentTab?.webView?.url, true))
            return
        }
        try {
            val req = DownloadManager.Request(Uri.parse(dlUrl))
            CookieManager.getInstance().getCookie(dlUrl)?.let { req.addRequestHeader("Cookie", it) }
            (userAgent ?: currentTab?.webView?.settings?.userAgentString)?.let { req.addRequestHeader("User-Agent", it) }
            referer?.let { req.addRequestHeader("Referer", it) }
            val name = URLUtil.guessFileName(dlUrl, contentDisposition, mimeType)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            req.setTitle(name)
            enqueueDownload(req, name)
        } catch (_: Exception) { Toast.makeText(context, "Download could not be started", Toast.LENGTH_LONG).show() }
    }

    private val downloadProbeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Header probe (HEAD, GET fallback): the response headers when this URL is a file download, else null. */
    private fun probeDownloadHeaders(url: String, ua: String?, cookie: String?, referer: String? = null): Pair<String?, String?>? {
        fun headers(method: String): Pair<String?, String?>? {
            var c: java.net.HttpURLConnection? = null
            return try {
                c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    ua?.let { setRequestProperty("User-Agent", it) }
                    cookie?.let { setRequestProperty("Cookie", it) }
                    referer?.let { setRequestProperty("Referer", it) }
                }
                if (c.responseCode in 200..399)
                    c.getHeaderField("Content-Disposition") to c.getHeaderField("Content-Type") else null
            } catch (_: Exception) { null } finally { c?.disconnect() }
        }
        headers("HEAD")?.let { (cd, ct) ->
            if (app.mannybrowser.adblock.PopupPolicy.isDownloadResponse(cd, ct)) return cd to ct
            // A clean HTML answer on HEAD means page, not a broken probe: no GET needed.
            if (ct != null) return null
        }
        val (cd, ct) = headers("GET") ?: return null
        return if (app.mannybrowser.adblock.PopupPolicy.isDownloadResponse(cd, ct)) cd to ct else null
    }

    /**
     * A held or off-site popup window that turns out to serve a file is a download button, not an ad:
     * start the download and drop the empty shell tab instead of asking or closing it away.
     */
    private fun probeDownloadShell(tab: Tab, url: String, onNotDownload: (() -> Unit)? = null) {
        if (tab.downloadProbed) return
        tab.downloadProbed = true
        // shouldInterceptRequest runs off the main thread: read WebView state on main first.
        mediaHandler.post {
            if (tabs.none { it.id == tab.id }) return@post
            val ua = tab.webView.settings?.userAgentString
            val cookie = CookieManager.getInstance().getCookie(url)
            val openerUrl = tabs.firstOrNull { it.id == tab.openerTabId }?.webView?.url
            downloadProbeExecutor.execute {
                val dl = probeDownloadHeaders(url, ua, cookie, openerUrl)
                mediaHandler.post {
                    if (dl != null) {
                        if (tabs.none { it.id == tab.id }) return@post
                        if (pendingPopup?.tabId == tab.id) pendingPopup = null
                        startDownload(url, contentDisposition = dl.first, mimeType = dl.second, referer = openerUrl)
                        // Silent close: this shell was a download, not a blocked popup.
                        val idx = tabs.indexOfFirst { it.id == tab.id }
                        if (idx >= 0) closeTab(idx)
                    } else {
                        onNotDownload?.invoke()
                    }
                }
            }
        }
    }

    // --- Media downloader (step 1: direct files, images; streams are only listed) ---
    private val mediaHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** WebView hands header names in whatever case the request used, so match case-insensitively. */
    private fun headerOf(headers: Map<String, String>?, name: String): String? =
        headers?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun addFound(tab: Tab, m: app.mannybrowser.media.FoundMedia) {
        if (tab.foundMedia.size >= app.mannybrowser.media.MediaSniffer.MAX_PER_TAB) return
        if (tab.foundMedia.any { it.url == m.url }) return
        tab.foundMedia.add(m)
    }

    private fun scanPageForMedia(tab: Tab, view: WebView) {
        view.evaluateJavascript(app.mannybrowser.media.MediaSniffer.SCAN_JS) { result ->
            app.mannybrowser.media.MediaSniffer.parseScan(result, view.url).forEach { addFound(tab, it) }
        }
    }

    val hlsJobs = mutableStateListOf<app.mannybrowser.media.HlsJob>()
    private val hlsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var hlsNextId = 1L

    private fun downloadStream(m: app.mannybrowser.media.FoundMedia) {
        val tab = currentTab
        val name = app.mannybrowser.media.MediaSniffer.friendlyName(m.name, tab?.title)
        val job = app.mannybrowser.media.HlsJob(hlsNextId++, name)
        job.host = try { java.net.URI(m.url).host ?: "" } catch (_: Exception) { "" }
        hlsJobs.add(0, job)
        val ua = tab?.webView?.settings?.userAgentString ?: ""
        val referer = m.referer
        withDownloadNotifications { runStream(m, tab, name, job, ua, referer) }
    }

    private fun runStream(m: app.mannybrowser.media.FoundMedia, tab: Tab?, name: String,
                          job: app.mannybrowser.media.HlsJob, ua: String, referer: String?) {
        val tag = DownloadNotifications.startStream(context, name)
        hlsScope.launch {
            try {
                val dl = app.mannybrowser.media.HlsDownloader(context, ua, referer) { u -> CookieManager.getInstance().getCookie(u) }
                val res = dl.run(m.url, name, job)
                job.progress = 1f
                job.status = "Saved to Downloads: " + res.fileName
                job.finished = true
                res.savedUri?.let { stores.addStreamDone(app.mannybrowser.data.DoneStream(res.fileName, it, res.size, System.currentTimeMillis(), res.mime, job.host)) }
                // Hide the playlists this stream was built from (variants, audio) from the page list.
                mediaHandler.post {
                    DownloadNotifications.finishStream(context, tag, res.fileName, R.string.download_notification_finished)
                    tab?.foundMedia?.removeAll { it.url in res.usedUrls }
                }
            } catch (e: Exception) {
                job.failed = true
                job.finished = true
                job.status = if (job.cancelled) "Cancelled" else "Failed: " + (e.message ?: e.javaClass.simpleName)
                mediaHandler.post {
                    DownloadNotifications.finishStream(context, tag, name, if (job.cancelled) 0 else R.string.download_notification_failed)
                }
            }
        }
    }

    fun downloadMedia(m: app.mannybrowser.media.FoundMedia) {
        if (!m.downloadable) return
        if (m.kind == app.mannybrowser.media.MediaKind.STREAM) { downloadStream(m); return }
        try {
            val req = DownloadManager.Request(Uri.parse(m.url))
            CookieManager.getInstance().getCookie(m.url)?.let { req.addRequestHeader("Cookie", it) }
            req.addRequestHeader("User-Agent", currentTab?.webView?.settings?.userAgentString ?: "")
            m.referer?.let { req.addRequestHeader("Referer", it) }
            val fileName = app.mannybrowser.media.MediaSniffer.friendlyName(m.name, currentTab?.title)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            req.setTitle(fileName)
            enqueueDownload(req, fileName)
        } catch (_: Exception) {
            Toast.makeText(context, "Download could not be started", Toast.LENGTH_LONG).show()
        }
    }

    private fun enqueueDownload(request: DownloadManager.Request, name: String) {
        withDownloadNotifications {
            try { DownloadNotifications.startDirect(context, request, name) }
            catch (_: Exception) {
                Toast.makeText(context, R.string.download_notification_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    // --- Early blocking: cosmetic CSS at document start + stricter popup script (see EarlyScript) ---
    private val earlyCssCache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 24
    }

    private fun clearEarlyCache() { synchronized(earlyCssCache) { earlyCssCache.clear() } }

    inner class EarlyBridge(private val tab: Tab) {
        @android.webkit.JavascriptInterface
        fun css(host: String?): String {
            if (host.isNullOrBlank() || !adBlockEnabled || !adBlocker.isReady()) return ""
            val url = "https://$host/"
            if (isBlockerPaused(url)) return ""
            synchronized(earlyCssCache) { earlyCssCache[host]?.let { return it } }
            val out = adBlocker.selectorsFor(url).joinToString("\n")
            synchronized(earlyCssCache) { earlyCssCache[host] = out }
            return out
        }

        @android.webkit.JavascriptInterface
        fun popups(host: String?): String =
            if (popupBlockEnabled && !host.isNullOrBlank() && !isBlockerPaused("https://$host/")) "1" else "0"

        @android.webkit.JavascriptInterface
        fun blocked() { mediaHandler.post { onPopupBlocked() } }

        /**
         * Media reported by the document-start script of any frame (see EarlyScript).
         * A player inside a cross-origin iframe never shows up in the top-document scan, and its
         * stream URL often has no file extension, so this is the only place it can be found.
         */
        @android.webkit.JavascriptInterface
        fun media(url: String?, kind: String?, frameUrl: String?) {
            if (url.isNullOrBlank()) return
            mediaHandler.post {
                if (tabs.none { it.id == tab.id }) return@post
                val found = app.mannybrowser.media.MediaSniffer.fromFrame(url, kind, frameUrl) ?: return@post
                addFound(tab, found)
            }
        }

        @android.webkit.JavascriptInterface
        fun video(host: String?) {
            if (host == null) return
            mediaHandler.post {
                val t = currentTab?.takeIf { host.equals(AdBlocker.hostOf(it.url), ignoreCase = true) }
                    ?: tabs.firstOrNull { host.equals(AdBlocker.hostOf(it.url), ignoreCase = true) }
                    ?: run { android.util.Log.w("MannyAsk", "bridge video(" + host + "): no tab matched"); return@post }
                android.util.Log.w("MannyAsk", "bridge video(" + host + ") -> tab=" + t.id + " videoSeen=" + t.videoSeen)
                if (!t.videoSeen) {
                    t.videoSeen = true
                    maybeAskStrictVideo(t)
                }
            }
        }
    }

    private fun setupEarlyBlocking(wv: WebView, tab: Tab) {
        // Frame-safe media channel. The JS interface below is documented to reach every frame too,
        // but the message listener is the supported way to hear from a cross-origin player frame and
        // it hands us the sender's origin, which the download needs as Referer.
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                androidx.webkit.WebViewCompat.addWebMessageListener(
                    wv, app.mannybrowser.media.MediaSniffer.BRIDGE_NAME, setOf("*"),
                    object : androidx.webkit.WebViewCompat.WebMessageListener {
                        override fun onPostMessage(
                            view: WebView,
                            message: androidx.webkit.WebMessageCompat,
                            sourceOrigin: android.net.Uri,
                            isMainFrame: Boolean,
                            replyProxy: androidx.webkit.JavaScriptReplyProxy,
                        ) {
                            val found = app.mannybrowser.media.MediaSniffer.fromFrameMessage(
                                message.data, sourceOrigin.toString()) ?: return
                            mediaHandler.post { if (tabs.any { it.id == tab.id }) addFound(tab, found) }
                        }
                    })
            }
        } catch (_: Throwable) {
            // Older WebView: the JS-interface fallback below still reports from the main frame.
        }
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            wv.addJavascriptInterface(EarlyBridge(tab), app.mannybrowser.adblock.EarlyScript.BRIDGE)
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(wv, app.mannybrowser.adblock.EarlyScript.JS, setOf("*"))
        } catch (_: Throwable) {
            // Older WebView: the page-finished injection below still runs.
        }
    }

    private fun injectCosmeticFilters(view: WebView) {
        if (!adBlockEnabled || isBlockerPaused(view.url)) return
        val js = adBlocker.cosmeticJs(view.url) ?: return
        view.evaluateJavascript(js, null)
    }

    var shortcuts by mutableStateOf(stores.shortcuts())
    var bookmarks by mutableStateOf(stores.bookmarks())
    var history by mutableStateOf(stores.history())
    private var nextId = 1L
    val tabGroups = mutableStateListOf<TabGroup>()
    private var nextGroupId = 1L

    fun groupOf(tabId: Long): TabGroup? = tabGroups.firstOrNull { tabId in it.tabIds }

    fun createGroup(name: String, colorIndex: Int, members: List<Long>): TabGroup? {
        val ids = members.distinct().filter { id -> tabs.any { it.id == id } }
        if (ids.isEmpty()) return null
        tabGroups.forEach { g -> g.tabIds.removeAll(ids.toSet()) }
        tabGroups.removeAll { it.tabIds.isEmpty() }
        val group = TabGroup(nextGroupId++, name.trim().ifBlank { "Group" }, colorIndex, ids)
        tabGroups.add(group)
        persistSession()
        return group
    }

    fun addToGroup(groupId: Long, members: List<Long>) {
        val group = tabGroups.firstOrNull { it.id == groupId } ?: return
        val ids = members.distinct().filter { id -> tabs.any { it.id == id } && id !in group.tabIds }
        if (ids.isEmpty()) return
        tabGroups.forEach { g -> if (g.id != groupId) g.tabIds.removeAll(ids.toSet()) }
        tabGroups.removeAll { it.tabIds.isEmpty() }
        group.tabIds.addAll(ids)
        group.updatedAt = System.currentTimeMillis()
        persistSession()
    }

    /** Tabs the user pulled out of a group: they stay single cards instead of re-joining the same-site auto group. */
    val autoGroupOptOut = mutableStateListOf<Long>()

    /** Takes a tab out of its manual group (or out of its same-site auto group) and keeps it as a loose tab. */
    fun removeFromGroup(tabId: Long) {
        tabGroups.forEach { g -> if (g.tabIds.remove(tabId)) g.updatedAt = System.currentTimeMillis() }
        tabGroups.removeAll { it.tabIds.isEmpty() }
        if (tabId !in autoGroupOptOut) autoGroupOptOut.add(tabId)
        persistSession()
    }

    fun renameGroup(groupId: Long, name: String) {
        tabGroups.firstOrNull { it.id == groupId }?.let {
            it.name = name.trim().ifBlank { it.name }
            it.updatedAt = System.currentTimeMillis()
        }
        persistSession()
    }

    fun recolorGroup(groupId: Long, colorIndex: Int) {
        tabGroups.firstOrNull { it.id == groupId }?.let {
            it.colorIndex = colorIndex
            it.updatedAt = System.currentTimeMillis()
        }
        persistSession()
    }

    /** Closes every tab in the group and removes it (Chrome's "Close group"). */
    fun closeGroup(groupId: Long) {
        val group = tabGroups.firstOrNull { it.id == groupId } ?: return
        group.tabIds.toList().forEach { id ->
            val index = tabs.indexOfFirst { it.id == id }
            if (index >= 0) closeTab(index)
        }
        tabGroups.removeAll { it.id == groupId || it.tabIds.isEmpty() }
        persistSession()
    }

    /** Removes the group but keeps its tabs as ungrouped tabs (Chrome's "Delete group"). */
    fun deleteGroup(groupId: Long) {
        tabGroups.removeAll { it.id == groupId }
        persistSession()
    }

    // --- In-app update flow (same semantics as File Explorer CL: user-tap only, never silent) ---
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var updateState by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    val installedVersionCode: Long = AppUpdate.currentVersionCode(context)
    val installedVersionName: String = AppUpdate.currentVersionName(context)
    private var pendingGrantReturn = false
    private var updateCheckedThisProcess = false

    fun checkForUpdate(silent: Boolean) {
        if (updateState == UpdateState.Checking || updateState is UpdateState.Downloading) return
        updateState = UpdateState.Checking
        updateScope.launch {
            val latest = AppUpdate.fetchLatest()
            updateState = when {
                latest == null -> if (silent) UpdateState.Idle else UpdateState.Failed(null)
                AppUpdate.isNewer(latest, installedVersionCode) -> UpdateState.Available(latest)
                else -> if (silent) UpdateState.Idle else UpdateState.UpToDate
            }
        }
    }

    fun checkForUpdateOnce() {
        if (!updateCheckedThisProcess) {
            updateCheckedThisProcess = true
            checkForUpdate(silent = true)
        }
    }

    /** Load cached filter lists and refresh them in the background when stale. */
    private var adBlockInitStarted = false
    fun initAdBlock() {
        if (adBlockInitStarted) return
        adBlockInitStarted = true
        filterLists.loadAndRefresh(updateScope, adBlocker) {
            clearEarlyCache()
            adBlockReady = adBlocker.isReady()
        }
    }

    fun downloadUpdate() {
        val info = when (val s = updateState) {
            is UpdateState.Available -> s.info
            is UpdateState.Failed -> s.info
            else -> null
        } ?: return
        updateScope.launch {
            updateState = UpdateState.Downloading(info, 0)
            updateState = runCatching {
                AppUpdate.download(context, info) { percent ->
                    updateState = UpdateState.Downloading(info, percent)
                }
            }.fold(
                onSuccess = { apk ->
                    if (AppUpdate.verifyApk(context, apk, installedVersionCode)) UpdateState.ReadyToInstall(info, apk)
                    else UpdateState.Failed(info)
                },
                onFailure = { UpdateState.Failed(info) },
            )
        }
    }

    fun installUpdate() {
        val ready = updateState as? UpdateState.ReadyToInstall ?: return
        if (AppUpdate.canInstall(context)) {
            AppUpdate.promptInstall(context, ready.apk)
        } else {
            // First update needs the one-time unknown-sources grant; onResumeAfterGrant
            // offers the install sheet straight away when the user returns.
            pendingGrantReturn = true
            AppUpdate.openUnknownSourcesSettings(context)
        }
    }

    fun onResumeAfterGrant() {
        if (!pendingGrantReturn) return
        pendingGrantReturn = false
        val state = updateState
        if (AppUpdate.shouldAutoPromptOnResume(true, state, AppUpdate.canInstall(context))) {
            AppUpdate.promptInstall(context, (state as UpdateState.ReadyToInstall).apk)
        }
    }

    val currentTab: Tab? get() = tabs.getOrNull(currentTabIndex)

    fun isDark(): Boolean {
        val o = darkModeOverride
        return o ?: ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
    }

    fun applyDark(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, isDark())
        }
    }

    fun toggleDark() {
        darkModeOverride = !isDark()
        stores.darkModeOverride = darkModeOverride
        tabs.forEach { applyDark(it.webView) }
    }

    fun togglePopupBlock() {
        popupBlockEnabled = !popupBlockEnabled
        stores.popupBlockEnabled = popupBlockEnabled
    }

    fun isBookmarkedNow(): Boolean {
        val u = currentTab?.url ?: return false
        return bookmarks.any { it.url == u }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun toggleDesktopSite() {
        desktopSite = !desktopSite
        val desktopUa = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        tabs.forEach {
            val st = it.webView.settings
            if (desktopSite) st.userAgentString = desktopUa else st.userAgentString = null
            st.useWideViewPort = desktopSite
            st.loadWithOverviewMode = desktopSite
        }
        currentTab?.let { if (it.url != null) it.webView.reload() }
    }

    /** Cookies and web storage of one site (host and its parent domains). */
    fun clearSiteData(url: String?) {
        val u = url ?: return
        val host = AdBlocker.hostOf(u) ?: return
        val cm = CookieManager.getInstance()
        val parts = host.split('.')
        val candidates = (0 until (parts.size - 1).coerceAtLeast(1)).map { parts.drop(it).joinToString(".") }
        for (h in candidates) {
            for (scheme in listOf("https://", "http://")) {
                val raw = cm.getCookie(scheme + h) ?: continue
                raw.split(';').map { it.trim().substringBefore('=') }.filter { it.isNotBlank() }.forEach { name ->
                    cm.setCookie(scheme + h, "$name=; Max-Age=0; Path=/")
                    cm.setCookie(scheme + h, "$name=; Max-Age=0; Path=/; Domain=$h")
                }
            }
        }
        cm.flush()
        val origin = try { Uri.parse(u).let { "${it.scheme}://${it.authority}" } } catch (e: Exception) { null }
        if (origin != null) android.webkit.WebStorage.getInstance().deleteOrigin(origin)
        Toast.makeText(context, context.getString(R.string.site_data_cleared), Toast.LENGTH_SHORT).show()
        currentTab?.let { if (it.url != null) it.webView.reload() }
    }

    fun siteCookieCount(url: String?): Int {
        val u = url ?: return 0
        val raw = CookieManager.getInstance().getCookie(u) ?: return 0
        return raw.split(';').count { it.isNotBlank() }
    }

    fun lastVisitedOf(url: String?): Long? = history.firstOrNull { it.url == url }?.time

    fun clearCookiesAndCache() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        android.webkit.WebStorage.getInstance().deleteAllData()
        tabs.forEach { it.webView.clearCache(true) }
        Toast.makeText(context, context.getString(R.string.site_data_cleared), Toast.LENGTH_SHORT).show()
    }

    fun captureCurrentPreview() {
        val tab = currentTab ?: return
        val view = tab.webView
        if (tab.url == null || view.width <= 0 || view.height <= 0) return
        val width = 360
        val height = (view.height * width.toFloat() / view.width).toInt().coerceIn(1, 720)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(width.toFloat() / view.width, width.toFloat() / view.width)
        view.draw(canvas)
        tab.preview = bitmap
    }

    fun showTabs() {
        captureCurrentPreview()
        // Background tabs stuck mid-load keep churning (layout/paint, media decode) and that
        // freezes the overview on real phones. Pause every background WebView while the
        // overview is open; BrowserScreen resumes them when any other overlay/state returns.
        // onPause does not stop JS timers (pauseTimers is global) - noted limitation.
        val cur = currentTab
        val now = System.currentTimeMillis()
        tabs.forEach {
            if (it != cur) {
                it.webView.onPause()
                // User-approved: a background tab whose load has been stuck for over a minute
                // gets its load aborted (half-loaded page discarded) so it stops churning.
                if (it.loadingSince > 0 && now - it.loadingSince > 60_000) {
                    it.webView.stopLoading()
                    it.loadingSince = 0
                }
            }
        }
        // Global JS-timer freeze while the overview is open (the current tab is covered anyway);
        // BrowserScreen resumes timers when the overview closes. pauseTimers is an instance
        // method with GLOBAL effect - any live WebView issues it for all of them.
        tabs.firstOrNull()?.webView?.pauseTimers()
        overlay = Overlay.TABS
    }

    fun newTab(url: String? = null): Tab {
        captureCurrentPreview()
        val wv = object : WebView(context) {
            override fun onKeyPreIme(keyCode: Int, event: android.view.KeyEvent): Boolean {
                if (fullscreen && keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    if (event.action == android.view.KeyEvent.ACTION_UP) fullscreen = false
                    return true
                }
                return super.onKeyPreIme(keyCode, event)
            }
        }
        val tab = Tab(nextId++, wv)
        var lastTouch = 0L
        var pageStartedAt = 0L
        var dialogCount = 0
        wv.setOnTouchListener { _, event ->
            // WebView can request a popup synchronously during touch delivery; count the press,
            // not incidental move/scroll events, and still require WebView's user-gesture signal.
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) lastTouch = System.currentTimeMillis()
            false
        }
        // Long-press on a link offers "Open in new tab"; everything else passes through.
        wv.setOnLongClickListener { _ ->
            val hit = wv.hitTestResult
            val u = hit.extra
            if ((hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                    hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) &&
                u != null && (u.startsWith("http://") || u.startsWith("https://"))
            ) {
                linkMenuUrl = u
                true
            } else false
        }
        wv.settings.javaScriptEnabled = true
        setupEarlyBlocking(wv, tab)
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        applyDark(wv)
        wv.webViewClient = object : WebViewClient() {
            @Volatile private var pageUrlCache: String? = null
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // Runs on a WebView IO thread: never touch view.url here, use the cached page URL.
                val pageUrl = if (request.isForMainFrame) request.url.toString() else pageUrlCache
                if (tab.heldPopup && request.isForMainFrame) {
                    val u = request.url.toString()
                    val sch = request.url.scheme?.lowercase() ?: ""
                    if (sch == "http" || sch == "https") {
                        if (tab.heldUrl != null) return EMPTY_RESPONSE
                        val isAd = isAdPopup(tab.openerPage, u, request.url.host)
                        if (isAd) {
                            mediaHandler.post { closePopupTab(tab) }
                        } else {
                            tab.heldUrl = u
                            val h = request.url.host ?: u
                            val from = AdBlocker.hostOf(tab.openerPage).orEmpty()
                            mediaHandler.post {
                                if (pendingPopup == null) pendingPopup = PendingPopup(tab.id, u, h, from) else closeTabById(tab.id)
                            }
                            probeDownloadShell(tab, u)
                        }
                        return EMPTY_RESPONSE
                    }
                }
                if (tab.sameTabSteal && request.isForMainFrame &&
                    (request.url.scheme == "http" || request.url.scheme == "https")
                ) {
                    val u = request.url.toString()
                    val expected = tab.tappedPopupLink
                    val isAd = isAdPopup(tab.openerPage, u, request.url.host)
                    if (isAd) {
                        mediaHandler.post { closePopupTab(tab) }
                    } else {
                        probeDownloadShell(tab, u) {
                            // Not a download: the real window target loads in the tab that was tapped.
                            mediaHandler.post {
                                val opener = tabs.firstOrNull { it.id == tab.openerTabId }
                                val idx = tabs.indexOfFirst { it.id == tab.id }
                                if (idx >= 0) closeTab(idx)
                                if (opener != null && NavigationGuard.sameLink(expected, u)) loadChosenUrl(opener, u)
                                else onPopupBlocked()
                            }
                        }
                    }
                    return EMPTY_RESPONSE
                }
                // Android does not call shouldOverrideUrlLoading for a POST. Stop cross-site POSTs
                // here rather than sending form data to a page-initiated destination no tap approved.
                val source = tab.approvedPage ?: pageUrlCache
                if (popupBlockEnabled && request.isForMainFrame && request.method.equals("POST", true) &&
                    !NavigationGuard.sameSite(source, request.url.toString())
                ) {
                    mediaHandler.post { if (currentTab?.id == tab.id) onPopupBlocked() }
                    return WebResourceResponse("text/html", "UTF-8", 204, "No Content", emptyMap(),
                        java.io.ByteArrayInputStream(byteArrayOf()))
                }
                if (request.isForMainFrame && adBlockEnabled && !isBlockerPaused(pageUrlCache) &&
                    (app.mannybrowser.adblock.PopupPolicy.isRedirectHost(request.url.host) ||
                        (tab.isPopup && app.mannybrowser.adblock.PopupPolicy.isClickTrackerUrl(request.url.toString())))
                ) {
                    blockedInSession = adBlocker.blockedCount
                    mediaHandler.post { if (tab.isPopup || tab.url == null) closePopupTab(tab) else onPopupBlocked() }
                    return EMPTY_RESPONSE
                }
                if (adBlockEnabled && !request.isForMainFrame && !isBlockerPaused(pageUrl) && isStrict(pageUrl) &&
                    app.mannybrowser.adblock.PopupPolicy.isScriptFile(request.url.toString()) &&
                    !app.mannybrowser.adblock.PopupPolicy.isPlayerCdn(request.url.host) &&
                    AdBlocker.isThirdParty(AdBlocker.hostOf(pageUrl), request.url.host ?: "")
                ) {
                    tab.strictBlockedCount++
                    maybeAskStrictVideo(tab)
                    if (tab.strictBlockedCount == 1) scheduleStrictVideoProbe(tab)
                    return EMPTY_RESPONSE
                }
                if (adBlockEnabled && !isBlockerPaused(pageUrl) &&
                    adBlocker.shouldBlock(
                        pageUrl, request.url.toString(),
                        AdBlocker.guessTypes(request.url.toString(), request.requestHeaders?.get("Accept"), request.isForMainFrame,
                            request.requestHeaders?.entries?.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value),
                    )
                ) {
                    blockedInSession = adBlocker.blockedCount
                    if (request.isForMainFrame && tab.isPopup) {
                        mediaHandler.post { closePopupTab(tab) }
                    }
                    return EMPTY_RESPONSE
                }
                app.mannybrowser.media.MediaSniffer.fromRequest(request.url.toString(), null,
                    headerOf(request.requestHeaders, "Referer") ?: pageUrl,
                    headerOf(request.requestHeaders, "Sec-Fetch-Dest"),
                    headerOf(request.requestHeaders, "Accept"))?.let { found ->
                    mediaHandler.post { addFound(tab, found) }
                }
                return super.shouldInterceptRequest(view, request)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!popupBlockEnabled || !request.isForMainFrame) return false
                // Shell requests must go to shouldInterceptRequest, which can identify a download
                // or confirm the exact tapped link. It never silently displays any other page.
                if (tab.heldPopup || tab.sameTabSteal) {
                    return request.url.scheme != "http" && request.url.scheme != "https" && request.url.toString() != "about:blank"
                }
                val target = request.url.toString()
                val from = tab.approvedPage ?: pageUrlCache
                val hit = view.hitTestResult
                val clickedLink = if (currentTab?.id == tab.id && (hit?.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        hit?.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) hit?.extra else null
                val directLink = !request.isRedirect && request.hasGesture() &&
                    NavigationGuard.sameLink(clickedLink, target)
                val isAd = adBlockEnabled && !isBlockerPaused(from) &&
                    (PopupPolicy.isRedirectHost(request.url.host) ||
                        (!directLink && !NavigationGuard.sameSite(from, target) && PopupPolicy.isClickTrackerUrl(target)) ||
                        adBlocker.shouldBlock(from, target, AdBlocker.TYPE_DOCUMENT))
                return when (NavigationGuard.decide(from, target, request.hasGesture(), request.isRedirect, clickedLink, isAd)) {
                    NavigationGuard.Decision.ALLOW -> {
                        if (target != "about:blank") tab.approvedPage = target
                        false
                    }
                    NavigationGuard.Decision.BLOCK -> {
                        if (isAd) blockedInSession = adBlocker.blockedCount
                        if (tab.isPopup) mediaHandler.post { closePopupTab(tab) }
                        true
                    }
                    NavigationGuard.Decision.HOLD -> {
                        if (tab.isPopup) mediaHandler.post { closePopupTab(tab) }
                        else if (currentTab?.id == tab.id && !tab.redirectOffered && pendingRedirect == null) {
                            tab.redirectOffered = true
                            pendingRedirect = PendingRedirect(tab.id, target, request.url.host ?: target)
                        }
                        true
                    }
                }
            }
            override fun onPageStarted(view: WebView, startedUrl: String?, favicon: Bitmap?) {
                // A fresh in-site document can present one redirect question, not a loop.
                if (startedUrl != null && startedUrl != pageUrlCache && startedUrl != "about:blank") {
                    if (pendingRedirect?.tabId == tab.id) pendingRedirect = null
                    tab.redirectOffered = false
                }
                pageStartedAt = System.currentTimeMillis()
                tab.loadingSince = pageStartedAt
                dialogCount = 0
                tab.foundMedia.clear()
                // A reload of the same URL keeps the strict-video state: the strict toggle itself
                // reloads the tab, and a second reload can start right after the first one blocked
                // a script and posted the ask - resetting here would silently wipe a pending ask
                // even though the same page under the same strict setting still blocks the video.
                val samePageReload = startedUrl != null && startedUrl == tab.url
                android.util.Log.w("MannyAsk", "pageStarted url=" + startedUrl + " sameReload=" + samePageReload + " ask=" + strictVideoAsk)
                if (!samePageReload) {
                    tab.strictBlockedCount = 0
                    tab.videoSeen = false
                    tab.strictVideoDismissed = false
                    if (strictVideoAsk != null) strictVideoAsk = null
                }
            }
            override fun doUpdateVisitedHistory(view: WebView, visitedUrl: String?, isReload: Boolean) {
                visitedUrl ?: return
                if (visitedUrl == "about:blank" || tab.heldPopup || tab.sameTabSteal) return
                pageUrlCache = visitedUrl
                tab.approvedPage = visitedUrl
                tab.url = visitedUrl
                tab.updatedAt = System.currentTimeMillis()
                view.title?.let { if (it.isNotBlank()) tab.title = it }
                stores.addHistory(tab.title.ifBlank { visitedUrl }, visitedUrl)
                history = stores.history()
                persistSession()
            }
            override fun onPageFinished(view: WebView, finishedUrl: String?) {
                tab.loadingSince = 0
                tab.refreshDoneListener?.let { tab.refreshDoneListener = null; it() }
                tab.updatedAt = System.currentTimeMillis()
                view.title?.let { if (it.isNotBlank()) tab.title = it }
                if (tab.isPopup && !tab.heldPopup) {
                    if (finishedUrl == null || finishedUrl == "about:blank") {
                        view.postDelayed({
                            if (tabs.any { it.id == tab.id } && tab.isPopup &&
                                (view.url == null || view.url == "about:blank") && tab.url == null
                            ) {
                                closePopupTab(tab)
                            }
                        }, 1500)
                    } else {
                        tab.isPopup = false
                    }
                }
                scanPageForMedia(tab, view)
                view.postDelayed({ scanPageForMedia(tab, view) }, 2500)
                injectCosmeticFilters(view)
                // Catch late-injected ad containers once; cheap because the JS no-ops when already applied.
                view.postDelayed({ injectCosmeticFilters(view) }, 2000)
            }
        }
        wv.settings.setSupportMultipleWindows(true)
        wv.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message
            ): Boolean {
                // Popup rule: a window the page forces open never becomes a new Manny tab.
                // A real tap on a real link carries its target into THIS tab (the child shell
                // probes the REAL window.open URL first - the tapped href can be a dummy).
                // A tapped script window (button, overlay) asks first; the rest is suppressed.
                var askUser = false
                val usePopupGuard = popupBlockEnabled
                if (usePopupGuard && (!isUserGesture || currentTab?.id != tab.id || tab.isPopup)) {
                    onPopupBlocked()
                    return false
                }
                if (usePopupGuard) {
                    val hit = view.hitTestResult
                    val onLink = hit?.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        hit?.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    val touchedRecently = System.currentTimeMillis() - lastTouch < 2000
                    if (!app.mannybrowser.adblock.PopupPolicy.allowNewWindow(isUserGesture, touchedRecently, onLink, hit?.extra, view.url)) {
                        if (isUserGesture && touchedRecently && currentTab?.id == tab.id && !tab.isPopup && mayAskPopup()) {
                            askUser = true
                        } else {
                            onPopupBlocked()
                            return false
                        }
                    }
                }
                val child = newTab()
                child.isPopup = true
                child.openerTabId = tab.id
                child.openerPage = view.url
                if (askUser) {
                    child.heldPopup = true
                } else if (usePopupGuard) {
                    child.sameTabSteal = true
                    child.tappedPopupLink = view.hitTestResult?.extra
                }
                // Held shells are carriers, not tabs to look at: stay on the opener.
                // Steal shells stay ATTACHED (active) until their first request is classified:
                // a hidden WebView that gets its main frame aborted and is destroyed seconds
                // later destabilized the CI emulator 4 runs in a row (control with visible
                // shells was green); the brief badge flicker is the price of a clean lifecycle.
                if (child.heldPopup) {
                    val openerIdx = tabs.indexOfFirst { it.id == tab.id }
                    if (openerIdx >= 0) currentTabIndex = openerIdx
                }
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = child.webView
                resultMsg.sendToTarget()
                return true
            }
            // Pages that spam alert()/confirm() loops: after two per page load, silently cancel the rest.
            /** Script dialogs only for the foreground tab, after a real tap on this page; everything else is scam/ad spam. */
            private fun dialogAllowed(view: WebView): Boolean {
                if (!popupBlockEnabled || isBlockerPaused(view.url)) return true
                val foreground = currentTab?.id == tab.id
                val tapped = lastTouch >= pageStartedAt && lastTouch > 0L
                if (!foreground || tab.isPopup || !tapped) return false
                return ++dialogCount <= 2
            }
            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                if (!dialogAllowed(view)) { result.cancel(); onPopupBlocked(); return true }
                return false
            }
            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                if (!dialogAllowed(view)) { result.cancel(); onPopupBlocked(); return true }
                return false
            }
            override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean {
                if (!dialogAllowed(view)) { result.cancel(); onPopupBlocked(); return true }
                return false
            }
            override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                if (popupBlockEnabled && !isBlockerPaused(view.url)) { result.confirm(); return true }
                return false
            }
            override fun onCloseWindow(window: WebView) {
                val idx = tabs.indexOfFirst { it.webView === window }
                if (idx >= 0) closeTab(idx)
            }
            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                tab.favicon = icon
                view.url?.let { pageUrl ->
                    favicons.save(pageUrl, icon)
                    faviconTick++
                }
            }
            override fun onReceivedTitle(view: WebView, title: String) { tab.title = title }
        }
        wv.setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
            val own = tab.webView.url
            val ref = if (own.isNullOrBlank() || own == dlUrl || own.startsWith("about:"))
                tabs.firstOrNull { it.id == tab.openerTabId }?.webView?.url else own
            startDownload(dlUrl, userAgent, contentDisposition, mimeType, referer = ref)
        }
        tabs.add(tab)
        currentTabIndex = tabs.size - 1
        if (url != null) navigate(url)
        persistSession()
        return tab
    }

    /** Moves a tab to a new position in the strip, keeping the current tab selected. */
    fun moveTab(tabId: Long, targetIndex: Int) {
        val from = tabs.indexOfFirst { it.id == tabId }
        if (from < 0) return
        val currentId = tabs.getOrNull(currentTabIndex)?.id
        val t = tabs.removeAt(from)
        tabs.add(targetIndex.coerceIn(0, tabs.size), t)
        currentTabIndex = tabs.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        persistSession()
    }

    /** Moves several tabs as one block, keeping their relative order, next to an anchor tab. */
    fun moveTabs(tabIds: List<Long>, anchorTabId: Long, before: Boolean) {
        val idSet = tabIds.toSet()
        if (idSet.isEmpty() || anchorTabId in idSet) return
        val ordered = tabs.map { it.id }.filter { it in idSet }
        val anchorIdx = tabs.indexOfFirst { it.id == anchorTabId }
        if (ordered.isEmpty() || anchorIdx < 0) return
        val draggedBeforeAnchor = tabs.subList(0, anchorIdx).count { it.id in idSet }
        val insert = (if (before) anchorIdx - draggedBeforeAnchor else anchorIdx - draggedBeforeAnchor + 1)
            .coerceIn(0, tabs.size - ordered.size)
        val currentId = tabs.getOrNull(currentTabIndex)?.id
        val moving = tabs.filter { it.id in idSet }
        tabs.removeAll { it.id in idSet }
        tabs.addAll(insert.coerceIn(0, tabs.size), moving)
        currentTabIndex = tabs.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        persistSession()
    }

    /** Moves a manual group within the manual-group section order shown in the tab overview. */
    fun moveGroup(groupId: Long, targetGroupId: Long, before: Boolean) {
        val from = tabGroups.indexOfFirst { it.id == groupId }
        val to = tabGroups.indexOfFirst { it.id == targetGroupId }
        if (from < 0 || to < 0 || from == to) return
        val g = tabGroups.removeAt(from)
        tabGroups.add(if (before) (if (from < to) to - 1 else to) else (if (from < to) to else to + 1), g)
        persistSession()
    }

    /** Creates a tab that belongs to the given manual group from the start and makes it current. */
    fun newTabInGroup(groupId: Long): Tab {
        val tab = newTab()
        addToGroup(groupId, listOf(tab.id))
        return tab
    }

    fun closeTab(index: Int) {
        val t = tabs.getOrNull(index) ?: return
        t.preview = null
        t.webView.destroy()
        tabs.removeAt(index)
        tabGroups.forEach { g -> g.tabIds.remove(t.id) }
        tabGroups.removeAll { it.tabIds.isEmpty() }
        if (tabs.isEmpty()) { newTab() }
        else if (index < currentTabIndex) currentTabIndex--
        else if (currentTabIndex >= tabs.size) currentTabIndex = tabs.size - 1
        persistSession()
    }

    /** Only the explicit Close all action captures history. Preserve tabs if saving fails. */
    fun closeAllTabs() {
        if (tabs.isNotEmpty() && !tabHistoryStore.add(TabHistoryEntry(
                java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), currentSession(),
                tabs.mapIndexedNotNull { i, tab -> i.takeIf { tab.id in autoGroupOptOut } }
            ))) {
            Toast.makeText(context, R.string.tab_history_save_failed, Toast.LENGTH_LONG).show()
            return
        }
        tabs.forEach { it.preview = null; it.webView.destroy() }
        tabs.clear()
        tabGroups.clear()
        newTab()
    }

    /** Switches to a tab, loading a restored tab's page on first activation. */
    fun activateTab(index: Int) {
        if (index !in tabs.indices) return
        currentTabIndex = index
        val t = tabs[index]
        if (pendingRedirect?.tabId != t.id) pendingRedirect = null
        t.pendingUrl?.let { loadChosenUrl(t, it); t.pendingUrl = null }
    }

    // --- Session persistence: tabs and manual groups survive process death and updates ---

    private val tabHistoryStore by lazy { TabHistoryStore(context) }
    var tabHistory by mutableStateOf<List<TabHistoryEntry>>(emptyList())
        private set
    private var restoringTabHistory = false

    fun showTabHistory() {
        tabHistory = tabHistoryStore.entries()
        overlay = Overlay.TAB_HISTORY
    }

    fun deleteTabHistory(id: String): Boolean {
        if (!tabHistoryStore.delete(id)) return false
        tabHistory = tabHistoryStore.entries()
        return true
    }

    /** Append restored tabs and keep every existing tab and group. Load only the selected tab. */
    fun reopenTabHistory(id: String) {
        val entry = tabHistoryStore.entries().firstOrNull { it.id == id } ?: return
        val snapshot = entry.session.normalized()
        if (snapshot.tabs.isEmpty()) return
        val first = tabs.size
        restoringTabHistory = true
        try {
            val restored = snapshot.tabs.map { saved ->
                newTab().apply {
                    url = saved.url
                    title = saved.title
                    pendingUrl = saved.url
                }
            }
            entry.looseTabs.mapNotNull { restored.getOrNull(it)?.id }.forEach { autoGroupOptOut.add(it) }
            snapshot.groups.forEach { group ->
                val members = group.members.mapNotNull { index -> restored.getOrNull(index)?.id }
                if (members.isNotEmpty()) createGroup(group.name, group.colorIndex, members)
            }
        } finally {
            restoringTabHistory = false
        }
        overlay = Overlay.NONE
        activateTab(first + snapshot.current)
        persistSession()
    }

    private fun currentSession() = app.mannybrowser.data.Session.of(
        tabs = tabs.map { app.mannybrowser.data.SessionTab(it.url, it.title) },
        tabIds = tabs.map { it.id },
        groups = tabGroups.map { Triple(it.name, it.colorIndex, it.tabIds.toList()) },
        current = currentTabIndex
    )

    fun persistSession() {
        if (!sessionPersistenceEnabled || restoringTabHistory) return
        stores.saveSession(currentSession())
    }

    /**
     * Recreates tabs and groups from the last saved session. Only the active tab loads its page;
     * the rest load on first activation. Returns false when there is nothing to restore.
     */
    fun restoreSession(): Boolean {
        if (!sessionPersistenceEnabled) return false
        val session = stores.loadSession() ?: return false
        if (session.tabs.isEmpty()) return false
        session.tabs.forEach { saved ->
            val tab = newTab()
            tab.url = saved.url
            tab.title = saved.title
            tab.pendingUrl = saved.url
        }
        session.groups.forEach { g ->
            val ids = g.members.mapNotNull { tabs.getOrNull(it)?.id }
            if (ids.isNotEmpty()) createGroup(g.name, g.colorIndex, ids)
        }
        activateTab(session.current)
        return true
    }

    fun navigate(input: String) {
        val t = currentTab ?: return
        val target = toUrl(input)
        t.pendingUrl = null
        t.url = target
        loadChosenUrl(t, target)
        persistSession()
    }

    private fun loadChosenUrl(tab: Tab, url: String) {
        if (pendingRedirect?.tabId == tab.id) pendingRedirect = null
        tab.redirectOffered = false
        tab.approvedPage = url
        tab.webView.loadUrl(url)
    }

    fun stepHistory(delta: Int) {
        val tab = currentTab ?: return
        val list = tab.webView.copyBackForwardList()
        val target = list.getItemAtIndex(list.currentIndex + delta)?.url ?: return
        pendingRedirect = null
        tab.redirectOffered = false
        tab.approvedPage = target
        tab.webView.goBackOrForward(delta)
    }

    fun goHome() {
        val t = currentTab ?: return
        t.preview = null
        t.webView.stopLoading()
        t.approvedPage = null
        pendingRedirect = null
        t.url = null
        t.title = ""
        t.pendingUrl = null
        persistSession()
    }

    fun openInNewTab(url: String) {
        overlay = Overlay.NONE
        newTab(url)
    }

    fun toggleBookmark() {
        val t = currentTab ?: return
        val u = t.url ?: return
        if (stores.isBookmarked(u)) stores.removeBookmark(u)
        else {
            stores.addBookmark(t.title.ifBlank { u }, u)
            t.favicon?.let { icon ->
                favicons.save(u, icon)
                faviconTick++
            }
        }
        bookmarks = stores.bookmarks()
    }

    fun removeBookmark(url: String) {
        stores.removeBookmark(url)
        bookmarks = stores.bookmarks()
    }

    fun clearHistory() {
        stores.clearHistory()
        history = emptyList()
    }

    fun addShortcut(name: String, url: String) {
        stores.addShortcut(Shortcut(name, toUrl(url)))
        shortcuts = stores.shortcuts()
    }

    fun updateShortcut(old: Shortcut, name: String, url: String) {
        stores.updateShortcut(old, Shortcut(name, toUrl(url)))
        shortcuts = stores.shortcuts()
    }

    fun removeShortcut(s: Shortcut) {
        stores.removeShortcut(s)
        shortcuts = stores.shortcuts()
    }

    fun enterFullscreen() {
        findBarOpen = false
        currentTab?.webView?.clearMatches()
        (context as? android.app.Activity)?.let { activity ->
            val focus = activity.currentFocus
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(focus?.windowToken, 0)
            focus?.clearFocus()
        }
        fullscreen = true
    }

    fun shareCurrent() {
        val u = currentTab?.url ?: return
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, u)
        context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun destroyAll() {
        tabs.forEach { it.preview = null; it.webView.destroy() }
        tabs.clear()
    }

    companion object {
        /** Instrumentation tests switch persistence off so one test's session never leaks into the next. */
        @Volatile var sessionPersistenceEnabled = true
        private val EMPTY_RESPONSE = WebResourceResponse(
            "text/plain", "utf-8", 403, "Forbidden", emptyMap(),
            java.io.ByteArrayInputStream(ByteArray(0))
        )

        fun toUrl(input: String): String = webAddressOrNull(input) ?: googleSearchUrl(input.trim())

        fun webAddressOrNull(input: String): String? {
            val s = input.trim()
            return when {
                s.startsWith("http://") || s.startsWith("https://") -> s
                Regex("^[\\w.-]+\\.[a-zA-Z]{2,}(/.*)?$").matches(s) && !s.contains(" ") -> "https://$s"
                else -> null
            }
        }

        fun googleSearchUrl(query: String): String = "https://www.google.com/search?q=" + Uri.encode(query)
    }
}
