package app.mannybrowser.adblock

import app.mannybrowser.adblock.NavigationGuard.Decision.*
import org.junit.Assert.*
import org.junit.Test

class NavigationGuardTest {
    private val from = "https://watch.example/episode"
    private val target = "https://next.example/actual?episode=2"

    @Test fun exactAnchorWithRealGestureCanLeave() {
        assertEquals(ALLOW, NavigationGuard.decide(from, target, true, false, "$target#start", false))
        assertEquals(HOLD, NavigationGuard.decide(from, target, false, false, target, false))
        assertEquals(HOLD, NavigationGuard.decide(from, target, true, false, "https://next.example/decoy", false))
        assertEquals(HOLD, NavigationGuard.decide(from, target, true, false, "$target&ad=1", false))
        assertEquals(HOLD, NavigationGuard.decide(from, target, true, false, null, false))
    }

    @Test fun serverRedirectIsNotTheLinkThePersonTapped() {
        assertEquals(HOLD, NavigationGuard.decide(from, target, true, true, target, false))
        assertEquals(HOLD, NavigationGuard.decide(from, target, false, true, null, false))
        assertEquals(ALLOW, NavigationGuard.decide(from, "https://watch.example/next", false, true, null, false))
    }

    @Test fun uniqueSiblingHostsAndDifferentServicesAreNotTheSameSite() {
        assertFalse(NavigationGuard.sameSite("https://one.github.io/", "https://two.github.io/"))
        assertFalse(NavigationGuard.sameSite("https://127.0.0.1:8080/", "https://10.0.0.1:8080/"))
        assertFalse(NavigationGuard.sameSite("https://example.test:8443/", "https://example.test/"))
        assertFalse(NavigationGuard.sameSite("https://example.test/", "http://example.test/"))
        assertTrue(NavigationGuard.sameSite("http://example.test/", "https://www.example.test/"))
    }

    @Test fun knownAdsAndNonWebPageJumpsDoNotOpen() {
        assertEquals(BLOCK, NavigationGuard.decide(from, target, true, false, target, true))
        assertEquals(BLOCK, NavigationGuard.decide(from, "intent://external", true, false, null, false))
        assertEquals(BLOCK, NavigationGuard.decide(from, "about:blank", false, false, null, false))
    }

    @Test fun popupOnlyFilterDoesNotBlockNormalRequestsAndHonorsSource() {
        val blocker = AdBlocker().apply { load(listOf("||popup.example^\$popup,domain=watch.example")) }
        assertTrue(blocker.shouldBlock(from, "https://popup.example/", AdBlocker.TYPE_POPUP))
        assertFalse(blocker.shouldBlock(from, "https://popup.example/", AdBlocker.TYPE_DOCUMENT))
        assertFalse(blocker.shouldBlock(from, "https://popup.example/"))
        assertFalse(blocker.shouldBlock("https://other.example/", "https://popup.example/", AdBlocker.TYPE_POPUP))
        assertEquals(AdBlocker.TYPE_SUBDOCUMENT, AdBlocker.guessTypes("https://popup.example/endpoint", "*/*", false, "iframe"))
    }
}
