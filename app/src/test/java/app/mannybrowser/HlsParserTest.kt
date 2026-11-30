package app.mannybrowser

import app.mannybrowser.media.HlsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsParserTest {
    private val master = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="en",DEFAULT=YES,URI="audio/en.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,AUDIO="aud",CODECS="avc1.4d401e,mp4a.40.2"
        v360/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,AUDIO="aud"
        v720/index.m3u8
    """.trimIndent()

    @Test fun picksBestVariantAndAudio() {
        val m = HlsParser.parseMaster(master, "https://cdn.test/p/master.m3u8")
        assertEquals(2, m.variants.size)
        val best = HlsParser.best(m)!!
        assertEquals("https://cdn.test/p/v720/index.m3u8", best.url)
        assertEquals("https://cdn.test/p/audio/en.m3u8", HlsParser.audioFor(m, best))
    }

    @Test fun variantWithoutAudioGroupHasNoSeparateAudio() {
        val m = HlsParser.parseMaster("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nlow.m3u8\n", "https://a.test/m.m3u8")
        assertNull(HlsParser.audioFor(m, HlsParser.best(m)!!))
    }

    @Test fun mediaPlaylistSegmentsKeyAndMap() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:7
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="k.key"
            #EXTINF:4.0,
            s1.ts
            #EXTINF:4.0,
            s2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val p = HlsParser.parseMedia(text, "https://a.test/x/pl.m3u8")
        assertEquals(2, p.segments.size)
        assertTrue(p.isEnd)
        assertEquals("https://a.test/x/init.mp4", p.initUrl)
        assertEquals("https://a.test/x/s1.ts", p.segments[0].url)
        assertEquals(7L, p.segments[0].seq)
        assertNotNull(p.segments[0].key)
        val iv = HlsParser.ivFor(p.segments[1])
        assertEquals(8, iv[15].toInt())
        assertEquals(16, iv.size)
    }

    @Test fun explicitIvIsUsed() {
        val text = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\",IV=0x000102030405060708090a0b0c0d0e0f\n#EXTINF:1,\na.ts\n#EXT-X-ENDLIST\n"
        val seg = HlsParser.parseMedia(text, "https://a.test/p.m3u8").segments[0]
        assertEquals(15, HlsParser.ivFor(seg)[15].toInt())
        assertEquals(1, HlsParser.ivFor(seg)[1].toInt())
    }

    @Test fun liveHasNoEnd() {
        assertTrue(!HlsParser.parseMedia("#EXTM3U\n#EXTINF:4,\na.ts\n", "https://a.test/p.m3u8").isEnd)
    }
}
