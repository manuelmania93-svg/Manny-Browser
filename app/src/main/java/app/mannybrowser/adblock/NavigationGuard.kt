package app.mannybrowser.adblock

import java.net.URI

/** Gate page-initiated changes to the top-level site. Android input is not a reusable pass. */
internal object NavigationGuard {
    enum class Decision { ALLOW, HOLD, BLOCK }

    fun decide(from: String?, target: String, hasGesture: Boolean, isRedirect: Boolean,
               tappedLink: String?, knownAd: Boolean): Decision {
        if (knownAd) return Decision.BLOCK
        if (target == "about:blank") return if (from == null) Decision.ALLOW else Decision.BLOCK
        if (webUri(target) == null) return Decision.BLOCK
        if (sameSite(from, target)) return Decision.ALLOW
        // WebView can associate a redirect with its initiating gesture. A 30x is never itself a tap.
        if (!isRedirect && hasGesture && sameLink(tappedLink, target)) return Decision.ALLOW
        return Decision.HOLD
    }

    fun sameSite(a: String?, b: String?): Boolean {
        // Treat sibling subdomains (including shared hosts like github.io) as separate. Permit
        // the common bare-domain <-> www upgrade, not arbitrary subdomains or IP suffix matches.
        fun site(u: URI): String = u.host.lowercase().trimEnd('.').removePrefix("www.")
        fun customPort(u: URI): Int = u.port.takeUnless { it == if (u.scheme.equals("https", true)) 443 else 80 } ?: -1
        val from = webUri(a) ?: return false
        val to = webUri(b) ?: return false
        if (from.scheme.equals("https", true) && to.scheme.equals("http", true)) return false
        return site(from) == site(to) && customPort(from) == customPort(to)
    }

    fun sameLink(a: String?, b: String?): Boolean {
        val x = webUri(a) ?: return false
        val y = webUri(b) ?: return false
        fun port(u: URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
        return x.scheme.equals(y.scheme, true) && x.host.equals(y.host, true) &&
            port(x) == port(y) && x.rawUserInfo == null && y.rawUserInfo == null &&
            x.rawPath.ifEmpty { "/" } == y.rawPath.ifEmpty { "/" } && x.rawQuery == y.rawQuery
    }

    private fun webUri(value: String?): URI? = value?.let {
        runCatching { URI(it).normalize() }.getOrNull()?.takeIf { u ->
            u.host != null && (u.scheme.equals("http", true) || u.scheme.equals("https", true))
        }
    }
}
