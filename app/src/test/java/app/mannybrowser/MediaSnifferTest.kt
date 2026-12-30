package app.mannybrowser

import app.mannybrowser.media.MediaKind
import app.mannybrowser.media.MediaSniffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSnifferTest {
    @Test fun classifiesByExtensionAndMime() {
        assertEquals(MediaKind.VIDEO, MediaSniffer.classifyRequest("https://a.com/x/clip.mp4?token=1"))
        assertEquals(MediaKind.AUDIO, MediaSniffer.classifyRequest("https://a.com/song.M4A"))
        assertEquals(MediaKind.STREAM, MediaSniffer.classifyRequest("https://a.com/live/index.m3u8"))
        assertEquals(MediaKind.STREAM, MediaSniffer.classifyRequest("https://a.com/play", "application/dash+xml"))
        assertEquals(MediaKind.VIDEO, MediaSniffer.classifyRequest("https://a.com/play", "video/webm; codecs=vp9"))
    }

    @Test fun ignoresSegmentsAndNonHttp() {
        assertNull(MediaSniffer.classifyRequest("https://a.com/seg1.ts"))
        assertNull(MediaSniffer.classifyRequest("https://a.com/seg1.m4s"))
        assertNull(MediaSniffer.classifyRequest("blob:https://a.com/uuid"))
        assertNull(MediaSniffer.classifyRequest("https://a.com/page.html"))
        assertNull(MediaSniffer.classifyRequest("https://a.com/pic.jpg"))
    }

    @Test fun fileNames() {
        assertEquals("my clip.mp4", MediaSniffer.fileName("https://a.com/my%20clip.mp4?x=1", MediaKind.VIDEO))
        assertEquals("media.mp4", MediaSniffer.fileName("https://a.com/", MediaKind.VIDEO))
        assertEquals("watch.mp3", MediaSniffer.fileName("https://a.com/watch", MediaKind.AUDIO))
    }

    @Test fun hlsStreamsAreDownloadableDashIsNot() {
        val m = MediaSniffer.fromRequest("https://a.com/i.m3u8", null, "https://a.com/")!!
        assertTrue(m.downloadable)
        assertFalse(MediaSniffer.fromRequest("https://a.com/i.mpd", null, "https://a.com/")!!.downloadable)
        assertEquals(MediaKind.STREAM, m.kind)
        val v = MediaSniffer.fromRequest("https://a.com/v.mp4", null, "https://a.com/")!!
        assertTrue(v.downloadable)
        assertEquals("https://a.com/", v.referer)
    }

    @Test fun classifiesExtensionlessTokenUrlsByElementType() {
        // Doodstream-style stream URL: no extension at all, only the element says it is a video.
        assertEquals(MediaKind.VIDEO,
            MediaSniffer.classifyRequest("https://dood.wf/download/abc/xyz1234567?token=t&expiry=1", null, "video", null))
        assertEquals(MediaKind.AUDIO,
            MediaSniffer.classifyRequest("https://a.com/stream/abc", null, "audio", null))
        assertEquals(MediaKind.VIDEO,
            MediaSniffer.classifyRequest("https://a.com/play/abc", null, null, "video/mp4,*/*"))
        // Ordinary page/XHR traffic stays out of the list.
        assertNull(MediaSniffer.classifyRequest("https://a.com/api/data.json", null, "empty", "*/*"))
        assertNull(MediaSniffer.classifyRequest("https://a.com/seg1.ts", null, "video", null))
        assertNull(MediaSniffer.classifyRequest("https://a.com/pic.jpg", null, "image", null))
    }

    @Test fun frameReportKeepsTokenUrlsAndPlaylistRoute() {
        val v = MediaSniffer.fromFrame("https://dood.wf/download/abc/xyz1234567?token=t", "video", "https://dood.wf/e/abc")!!
        assertEquals(MediaKind.VIDEO, v.kind)
        assertTrue(v.downloadable)
        assertEquals("xyz1234567.mp4", v.name)
        assertEquals("https://dood.wf/e/abc", v.referer)
        val s = MediaSniffer.fromFrame("https://cdn.a.com/x/index.m3u8", "video", "https://a.com/")!!
        assertEquals(MediaKind.STREAM, s.kind)
        assertTrue(s.downloadable)
        assertFalse(MediaSniffer.fromFrame("blob:https://a.com/uuid", "video", "https://a.com/")!!.downloadable)
        assertNull(MediaSniffer.fromFrame("about:blank", "video", null))
    }

    @Test fun frameMessageBecomesAListableVideo() {
        val m = MediaSniffer.fromFrameMessage(
            "{\"u\":\"https://dood.wf/download/abc/xyz1234567?token=t\",\"k\":\"video\",\"f\":\"https://dood.wf/e/abc\"}",
            "https://dood.wf")!!
        assertEquals(MediaKind.VIDEO, m.kind)
        assertTrue(m.downloadable)
        assertEquals("https://dood.wf/e/abc", m.referer)
        // Without the frame url in the payload, the message origin is the referer.
        val o = MediaSniffer.fromFrameMessage("{\"u\":\"https://a.com/x/abcdefghij\",\"k\":\"video\"}", "https://a.com")!!
        assertEquals("https://a.com", o.referer)
        assertEquals("abcdefghij.mp4", o.name)
        assertNull(MediaSniffer.fromFrameMessage("not json", "https://a.com"))
        assertNull(MediaSniffer.fromFrameMessage("{\"k\":\"video\"}", "https://a.com"))
    }

    @Test fun parsesPageScan() {
        val json = "[{\"u\":\"https://a.com/v.mp4\",\"k\":\"video\"}," +
            "{\"u\":\"https://a.com/big.jpg\",\"k\":\"image\",\"w\":800,\"h\":600}," +
            "{\"u\":\"https://a.com/icon.png\",\"k\":\"image\",\"w\":32,\"h\":32}," +
            "{\"u\":\"blob:https://a.com/x\",\"k\":\"video\"}," +
            "{\"u\":\"data:image/png;base64,AAA\",\"k\":\"image\",\"w\":900,\"h\":900}]"
        val out = MediaSniffer.parseScan(json, "https://a.com/")
        assertEquals(3, out.size)
        assertEquals(MediaKind.VIDEO, out[0].kind)
        assertEquals(MediaKind.IMAGE, out[1].kind)
        assertFalse(out[2].downloadable)
    }

    @Test fun parsesQuotedEvaluateJavascriptResult() {
        val quoted = "\"[{\\\"u\\\":\\\"https://a.com/a.mp3\\\",\\\"k\\\":\\\"audio\\\"}]\""
        val out = MediaSniffer.parseScan(quoted, null)
        assertEquals(1, out.size)
        assertEquals(MediaKind.AUDIO, out[0].kind)
    }

    @Test fun opaqueNamesUsePageTitleKeepingPart() {
        assertEquals("My Clip (part 1).mp4", MediaSniffer.friendlyName("b8b34fa7851b5_QG8vWO14tN_part1.mp4", "My Clip"))
        assertEquals("My Clip.mp4", MediaSniffer.friendlyName("b8b34fa7851b5QG8vWO14tN.mp4", "My: Clip"))
        assertEquals("holiday.mp4", MediaSniffer.friendlyName("holiday.mp4", "My Clip"))
        assertEquals("b8b34fa7851b5.mp4", MediaSniffer.friendlyName("b8b34fa7851b5.mp4", ""))
    }
}
