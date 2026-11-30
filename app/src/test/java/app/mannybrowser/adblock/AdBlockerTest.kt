package app.mannybrowser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {

    private val sampleList = """
        [Adblock Plus 2.0]
        ! Comment line
        ||doubleclick.net^
        ||ads.example.com^${'$'}third-party
        ||restricted-ads.com^${'$'}third-party,domain=foo.com
        ||pagead2.googlesyndication.com^
        ||tracker.io^${'$'}script,third-party
        ##.ad-banner
        ##ad_container
        ##.complex > .selector
        example.com##.site-specific
        ||example.com/path/only.js
        ||wild*.example.org^
        /substring/rule/
        @@||whitelisted-ads.com^
    """.trimIndent()

    private fun engine(): AdBlocker = AdBlocker().apply { load(listOf(sampleList)) }

    @Test
    fun hostRulesBlockAndCount() {
        val e = engine()
        assertTrue(e.isReady())
        assertTrue(e.shouldBlock("https://www.somepage.com/", "https://doubleclick.net/ad.js"))
        assertTrue(e.shouldBlock("https://www.somepage.com/", "https://sub.doubleclick.net/ad.js"))
        assertEquals(2, e.blockedCount)
    }

    @Test
    fun unlistedHostsPass() {
        val e = engine()
        assertFalse(e.shouldBlock("https://www.somepage.com/", "https://www.somepage.com/app.js"))
        assertFalse(e.shouldBlock("https://www.somepage.com/", "https://cdn.wikipedia.org/w.js"))
        assertEquals(0, e.blockedCount)
    }

    @Test
    fun thirdPartyOptionHonored() {
        val e = engine()
        // tracker.io is third-party-only: blocked from a foreign page, allowed first-party
        assertTrue(e.shouldBlock("https://www.somepage.com/", "https://tracker.io/t.js"))
        assertFalse(e.shouldBlock("https://tracker.io/", "https://tracker.io/t.js"))
        // doubleclick.net has no third-party restriction: blocked even first-party
        assertTrue(e.shouldBlock("https://doubleclick.net/", "https://doubleclick.net/ad.js"))
    }

    @Test
    fun exceptionsWin() {
        val e = engine()
        assertFalse(e.shouldBlock("https://www.somepage.com/", "https://whitelisted-ads.com/a.js"))
    }

    @Test
    fun pathWildcardAndSubstringRulesWork() {
        val e = engine()
        val page = "https://news.site/"
        assertTrue(e.shouldBlock(page, "https://example.com/path/only.js"))
        assertFalse(e.shouldBlock(page, "https://example.com/other.js"))
        assertTrue(e.shouldBlock(page, "https://wild123.example.org/x"))
        assertFalse(e.shouldBlock(page, "https://example.org/x"))
    }

    @Test
    fun domainOptionIsEvaluated() {
        val e = engine()
        assertTrue(e.shouldBlock("https://foo.com/", "https://restricted-ads.com/a.js"))
        assertTrue(e.shouldBlock("https://www.foo.com/", "https://restricted-ads.com/a.js"))
        assertFalse(e.shouldBlock("https://bar.com/", "https://restricted-ads.com/a.js"))
    }

    @Test
    fun resourceTypeOptionIsEvaluated() {
        val e = AdBlocker().apply { load(listOf("||img-ads.net/banner\$image\n||both.net/x\${'$'}script,~third-party")) }
        assertTrue(e.shouldBlock("https://a.com/", "https://img-ads.net/banner.png", AdBlocker.TYPE_IMAGE))
        assertFalse(e.shouldBlock("https://a.com/", "https://img-ads.net/banner.js", AdBlocker.TYPE_SCRIPT))
        assertTrue(e.shouldBlock("https://both.net/", "https://both.net/x", AdBlocker.TYPE_SCRIPT))
        assertFalse(e.shouldBlock("https://a.com/", "https://both.net/x", AdBlocker.TYPE_SCRIPT))
    }

    @Test
    fun separatorAndAnchorsWork() {
        val e = AdBlocker().apply { load(listOf("||ad.net/serve^\n|https://exact.com/pixel.gif|\n/banners/*/promo_")) }
        assertTrue(e.shouldBlock("https://a.com/", "https://ad.net/serve?id=1"))
        assertTrue(e.shouldBlock("https://a.com/", "https://x.ad.net/serve"))
        assertFalse(e.shouldBlock("https://a.com/", "https://ad.net/servers"))
        assertTrue(e.shouldBlock("https://a.com/", "https://exact.com/pixel.gif"))
        assertFalse(e.shouldBlock("https://a.com/", "https://exact.com/pixel.gif?x=1"))
        assertTrue(e.shouldBlock("https://a.com/", "https://cdn.com/banners/2026/promo_1.png"))
    }

    @Test
    fun exceptionPathRuleBeatsBlock() {
        val e = AdBlocker().apply { load(listOf("||ads.net^\n@@||ads.net/allowed/")) }
        assertTrue(e.shouldBlock("https://a.com/", "https://ads.net/x.js"))
        assertFalse(e.shouldBlock("https://a.com/", "https://ads.net/allowed/x.js"))
    }

    @Test
    fun documentExceptionDisablesSite() {
        val e = AdBlocker().apply { load(listOf("||ads.net^\n@@||friendly.com^\$document\nfriendly.com##.ad")) }
        assertTrue(e.shouldBlock("https://other.com/", "https://ads.net/x.js"))
        assertFalse(e.shouldBlock("https://friendly.com/", "https://ads.net/x.js"))
        assertTrue(e.selectorsFor("https://friendly.com/").isEmpty())
    }

    @Test
    fun unsupportedOptionsAreSkipped() {
        val e = AdBlocker().apply { load(listOf("||redir.net^\$redirect=noop.js\n||csp.net^\$csp=script-src 'none'\n||rp.net^\$removeparam=x")) }
        assertFalse(e.shouldBlock("https://a.com/", "https://redir.net/x.js"))
        assertFalse(e.shouldBlock("https://a.com/", "https://csp.net/x"))
        assertFalse(e.shouldBlock("https://a.com/", "https://rp.net/x?x=1"))
    }

    @Test
    fun cosmeticSelectorsGenericAndPerSite() {
        val e = engine()
        val generic = e.selectorsFor("https://other.org/")
        assertTrue(generic.contains(".ad-banner"))
        assertTrue(generic.contains(".complex > .selector"))
        assertFalse(generic.contains(".site-specific"))
        assertTrue(e.selectorsFor("https://www.example.com/").contains(".site-specific"))
        val js = e.cosmeticJs("https://www.example.com/")
        assertNotNull(js)
        assertTrue(js!!.contains("display:none !important"))
    }

    @Test
    fun cosmeticExceptionsAndUnsupportedSelectors() {
        val e = AdBlocker().apply {
            load(listOf("##.promo\nsite.com#@#.promo\n##div:has-text(Sponsored)\n##+js(aopr, x)\n~site.com##.only-elsewhere"))
        }
        assertTrue(e.selectorsFor("https://other.com/").contains(".promo"))
        assertFalse(e.selectorsFor("https://site.com/").contains(".promo"))
        assertFalse(e.selectorsFor("https://other.com/").any { it.contains("has-text") || it.contains("js(") })
        assertTrue(e.selectorsFor("https://other.com/").contains(".only-elsewhere"))
        assertFalse(e.selectorsFor("https://site.com/").contains(".only-elsewhere"))
    }

    @Test
    fun navigationCheckUsesHostRules() {
        val e = engine()
        assertTrue(e.shouldBlockNavigation("https://doubleclick.net/click?x=1"))
        assertFalse(e.shouldBlockNavigation("https://www.somepage.com/"))
    }

    @Test
    fun typeGuessing() {
        assertEquals(AdBlocker.TYPE_SCRIPT, AdBlocker.guessTypes("https://a.com/x.js?v=1", null, false))
        assertEquals(AdBlocker.TYPE_IMAGE, AdBlocker.guessTypes("https://a.com/x", "image/webp,*/*", false))
        assertEquals(AdBlocker.TYPE_DOCUMENT, AdBlocker.guessTypes("https://a.com/", null, true))
    }

    @Test
    fun emptyEngineBlocksNothing() {
        val e = AdBlocker()
        assertFalse(e.shouldBlock("https://a.com/", "https://doubleclick.net/x"))
        assertNull(e.cosmeticJs("https://a.com/"))
    }

    @Test
    fun hostParsing() {
        assertEquals("example.com", AdBlocker.hostOf("https://example.com/path?q=1"))
        assertEquals("sub.example.com", AdBlocker.hostOf("https://user@sub.example.com:8443/x"))
        assertEquals("example.com", AdBlocker.hostOf("https://example.com./"))
        assertNull(AdBlocker.hostOf("about:blank"))
        assertNull(AdBlocker.hostOf(null))
    }

    @Test
    fun thirdPartyDetection() {
        assertTrue(AdBlocker.isThirdParty("example.com", "ads.other.com"))
        assertFalse(AdBlocker.isThirdParty("www.example.com", "cdn.example.com"))
        assertFalse(AdBlocker.isThirdParty("example.co.uk", "cdn.example.co.uk"))
        assertTrue(AdBlocker.isThirdParty(null, "anything.com"))
    }

    @Test
    fun realEasyListHeaderParses() {
        // Real-world EasyList header + typical lines must not confuse the parser
        val realistic = """
            [Adblock Plus 2.0]
            ! Version: 202611200001
            ! Title: EasyList
            ! Expires: 4 days
            ||0-9wm.com^
            ||001.0x1f4b0.com^
            ||032.cfd^
            ||adnxs.com^
            @@||imasdk.googleapis.com/js/sdkloader/ima3.js
            ##.text-ad
        """.trimIndent()
        val e = AdBlocker()
        e.load(listOf(realistic))
        assertTrue(e.shouldBlock("https://news.site/", "https://adnxs.com/px"))
        assertTrue(e.shouldBlock("https://news.site/", "https://v.032.cfd/x"))
        assertFalse(e.shouldBlock("https://news.site/", "https://imasdk.googleapis.com/js/sdkloader/ima3.js"))
    }
}
