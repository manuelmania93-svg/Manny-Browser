package app.mannybrowser.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerExtendedTest {
    private fun engine(vararg lines: String): AdBlocker {
        val e = AdBlocker()
        e.load(listOf(lines.joinToString("\n")))
        return e
    }

    @Test
    fun importantBeatsException() {
        val e = engine("||adhost.test^\$important", "@@||adhost.test^")
        assertTrue(e.shouldBlock("https://page.test/", "https://adhost.test/x.js"))
    }

    @Test
    fun badfilterCancelsRule() {
        val e = engine("||cancelled.test/ad.js", "||cancelled.test/ad.js\$badfilter", "||kept.test/ad.js")
        assertFalse(e.shouldBlock("https://page.test/", "https://cancelled.test/ad.js"))
        assertTrue(e.shouldBlock("https://page.test/", "https://kept.test/ad.js"))
    }

    @Test
    fun extendedSelectorsGoToRunner() {
        val e = engine("site.test##div:has-text(Sponsored):upward(2)", "##.plain")
        val js = e.cosmeticJs("https://site.test/")!!
        assertTrue(js.contains("Sponsored"))
        assertTrue(js.contains("window.open"))
    }
}
