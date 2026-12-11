package app.mannybrowser.adblock

/** Pure rules for new windows and redirect hops, kept free of Android types so they unit test. */
object PopupPolicy {
    /** Redirect/click-tracker hosts that only exist to bounce a visitor to an ad landing page. */
    private val redirectHosts = setOf("zunvest.fun")

    fun isRedirectHost(host: String?): Boolean {
        if (host == null) return false
        val h = host.lowercase()
        // Fake police-fine scam family (numbered hosts like ftfpolizei59133.online).
        if (h.split('.').any { it.startsWith("ftfpolizei") }) return true
        return AdBlocker.matches(redirectHosts, h)
    }

    /**
     * Video player and player-CDN hosts that strict mode never blocks, so site players keep working
     * even when they load their player script from their own CDN domain.
     */
    private val playerCdnHosts = setOf(
        "jwplayer.com", "jwpltx.com", "jwpsrv.com",
        "zencdn.net",
        "vimeo.com", "vimeocdn.com",
        "youtube.com", "youtube-nocookie.com", "ytimg.com", "googlevideo.com",
        "dailymotion.com", "dmcdn.net",
        "twitch.tv", "ttvnw.net",
        "brightcove.net", "brightcove.com",
        "phncdn.com",
        "flowplayer.com", "flowplayer.org"
    )

    fun isPlayerCdn(host: String?): Boolean {
        if (host == null) return false
        return AdBlocker.matches(playerCdnHosts, host.lowercase())
    }

    /**
     * A response is a file download when it says attachment or carries a known archive/binary MIME.
     * Deliberately conservative: pages (text/html) and playable media (video, audio, pdf) stay pages.
     */
    fun isDownloadResponse(contentDisposition: String?, contentType: String?): Boolean {
        val cd = contentDisposition?.lowercase() ?: ""
        if (cd.contains("attachment")) return true
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return ct == "application/octet-stream" ||
            ct == "application/vnd.android.package-archive" ||
            ct == "application/zip" ||
            ct == "application/x-rar-compressed" ||
            ct == "application/x-7z-compressed" ||
            ct == "application/x-tar" ||
            ct == "application/gzip"
    }

    /** Click-tracker style entry path (/click?key=...) used by redirect chains. */
    fun isClickTrackerUrl(url: String): Boolean {
        val u = url.lowercase()
        val i = u.indexOf("://")
        if (i < 0) return false
        val slash = u.indexOf('/', i + 3)
        if (slash < 0) return false
        val path = u.substring(slash)
        return path.startsWith("/click?") || path.startsWith("/click/") && path.contains("key=")
    }

    /**
     * A new window is only allowed when a real tap just happened AND that tap landed on a visible link with
     * a target address. A script-opened window on a tap elsewhere (click hijack) is not a link tap.
     */
    fun allowNewWindow(
        isUserGesture: Boolean, touchedRecently: Boolean, onLink: Boolean, linkUrl: String?, pageUrl: String? = null
    ): Boolean {
        if (!isUserGesture || !touchedRecently || !onLink) return false
        val url = linkUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        // A link that does not describe where the window goes (href="#", javascript:, the page itself) is a hijack hook.
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (pageUrl != null && stripFragment(url) == stripFragment(pageUrl)) return false
        if (isClickTrackerUrl(url)) return false
        val host = AdBlocker.hostOf(url)
        return !isRedirectHost(host)
    }

    /**
     * A tap-driven cross-site navigation is only trusted when the tap actually landed on a link
     * that points at the target's site. Taps anywhere else (fake play buttons, transparent overlays)
     * that make the tab navigate cross-site are click hijacks.
     */
    fun tapMatchesTarget(tappedUrl: String?, targetUrl: String?): Boolean {
        val tappedHost = AdBlocker.hostOf(tappedUrl) ?: return false
        val targetHost = AdBlocker.hostOf(targetUrl) ?: return false
        val tappedReg = AdBlocker.registrableDomain(tappedHost) ?: return false
        val targetReg = AdBlocker.registrableDomain(targetHost) ?: return false
        return tappedReg == targetReg
    }

    /** A request for a script file by its path (.js / .mjs), ignoring the query. */
    fun isScriptFile(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".js") || path.endsWith(".mjs")
    }

    private fun stripFragment(u: String): String = u.substringBefore('#').trimEnd('/')

    /** True when a popup's first real page is on a different site than the link the user actually tapped. */
    fun landsOffTappedLink(expectedDomain: String?, landingHost: String?): Boolean {
        if (expectedDomain == null || landingHost == null) return false
        return AdBlocker.registrableDomain(landingHost.lowercase()) != expectedDomain
    }
}
