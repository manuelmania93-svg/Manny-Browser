package app.mannybrowser.adblock

/** Pure rules for new windows and redirect hops, kept free of Android types so they unit test. */
object PopupPolicy {
    /** Redirect/click-tracker hosts that only exist to bounce a visitor to an ad landing page. */
    private val redirectHosts = setOf("zunvest.fun")

    fun isRedirectHost(host: String?): Boolean =
        host != null && AdBlocker.matches(redirectHosts, host.lowercase())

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
    fun allowNewWindow(isUserGesture: Boolean, touchedRecently: Boolean, onLink: Boolean, linkUrl: String?): Boolean {
        if (!isUserGesture || !touchedRecently || !onLink) return false
        val url = linkUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        if (isClickTrackerUrl(url)) return false
        val host = AdBlocker.hostOf(url)
        return !isRedirectHost(host)
    }
}
