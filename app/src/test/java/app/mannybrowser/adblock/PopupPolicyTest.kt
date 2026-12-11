package app.mannybrowser.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupPolicyTest {
    @Test fun linkTapOpensWindow() =
        assertTrue(PopupPolicy.allowNewWindow(true, true, true, "https://example.org/page"))

    @Test fun scriptWindowOnNonLinkTapIsBlocked() =
        assertFalse(PopupPolicy.allowNewWindow(true, true, false, null))

    @Test fun noGestureOrNoRecentTouchIsBlocked() {
        assertFalse(PopupPolicy.allowNewWindow(false, true, true, "https://example.org/"))
        assertFalse(PopupPolicy.allowNewWindow(true, false, true, "https://example.org/"))
    }

    @Test fun redirectHostsAndClickTrackersAreBlocked() {
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "https://zunvest.fun/click?key=abc"))
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "https://sub.zunvest.fun/x"))
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "https://other.example/click?key=1"))
        assertTrue(PopupPolicy.isRedirectHost("a.zunvest.fun"))
        assertFalse(PopupPolicy.isRedirectHost("example.org"))
    }

    @Test fun hijackHooksAreBlocked() {
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "#", "https://a.example/p"))
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "javascript:void(0)", "https://a.example/p"))
        assertFalse(PopupPolicy.allowNewWindow(true, true, true, "https://a.example/p#x", "https://a.example/p"))
        assertTrue(PopupPolicy.allowNewWindow(true, true, true, "https://b.example/x", "https://a.example/p"))
    }

    @Test fun landingMustMatchTappedLink() {
        assertFalse(PopupPolicy.landsOffTappedLink("b.example", "www.b.example"))
        assertTrue(PopupPolicy.landsOffTappedLink("b.example", "ads.other.example"))
        assertFalse(PopupPolicy.landsOffTappedLink(null, "x.example"))
    }

    @Test fun policeFineScamHostsAreBlocked() {
        assertTrue(PopupPolicy.isRedirectHost("ftfpolizei59133.online"))
        assertTrue(PopupPolicy.isRedirectHost("www.ftfpolizei1.online"))
        assertFalse(PopupPolicy.isRedirectHost("polizei.gv.at"))
    }
}

class StrictPlayerCdnTest {
    @Test
    fun playerCdnHostsAreKeptInStrictMode() {
        assertTrue(PopupPolicy.isPlayerCdn("cdn.jwplayer.com"))
        assertTrue(PopupPolicy.isPlayerCdn("vjs.zencdn.net"))
        assertTrue(PopupPolicy.isPlayerCdn("player.vimeo.com"))
        assertTrue(PopupPolicy.isPlayerCdn("www.youtube.com"))
        assertTrue(PopupPolicy.isPlayerCdn("phncdn.com"))
        assertTrue(PopupPolicy.isPlayerCdn("ei.phncdn.com"))
        assertFalse(PopupPolicy.isPlayerCdn("ads.example.com"))
        assertFalse(PopupPolicy.isPlayerCdn("notjwplayer.com.evil.tld"))
        assertFalse(PopupPolicy.isPlayerCdn(null))
    }
}

class DownloadResponseTest {
    @Test
    fun downloadResponsesAreDetected() {
        assertTrue(PopupPolicy.isDownloadResponse("attachment; filename=x.apk", "application/vnd.android.package-archive"))
        assertTrue(PopupPolicy.isDownloadResponse(null, "application/octet-stream"))
        assertTrue(PopupPolicy.isDownloadResponse(null, "application/zip"))
        assertTrue(PopupPolicy.isDownloadResponse("Attachment", null))
        assertFalse(PopupPolicy.isDownloadResponse(null, "text/html; charset=utf-8"))
        assertFalse(PopupPolicy.isDownloadResponse(null, "video/mp4"))
        assertFalse(PopupPolicy.isDownloadResponse(null, null))
    }

    @Test fun tapMustMatchNavigationTarget() {
        assertTrue(PopupPolicy.tapMatchesTarget("https://www.b.example/x", "https://b.example/y"))
        assertTrue(PopupPolicy.tapMatchesTarget("https://a.b.example/x", "https://c.b.example/y"))
        assertFalse(PopupPolicy.tapMatchesTarget(null, "https://ads.example/"))
        assertFalse(PopupPolicy.tapMatchesTarget("#", "https://ads.example/"))
        assertFalse(PopupPolicy.tapMatchesTarget("javascript:void(0)", "https://ads.example/"))
        assertFalse(PopupPolicy.tapMatchesTarget("https://a.example/x", "https://ads.example/"))
        assertFalse(PopupPolicy.tapMatchesTarget("https://a.example/x", null))
    }
}
