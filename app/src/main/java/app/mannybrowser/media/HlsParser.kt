package app.mannybrowser.media

import java.net.URI

/** Pure HLS (.m3u8) playlist parsing. No Android classes, covered by JVM tests. */
object HlsParser {
    data class Variant(val url: String, val bandwidth: Long, val height: Int, val audioGroup: String?)
    data class AudioRendition(val groupId: String, val url: String?, val isDefault: Boolean)
    data class Master(val variants: List<Variant>, val audios: List<AudioRendition>)
    data class Key(val uri: String, val iv: ByteArray?)
    data class Segment(val url: String, val seq: Long, val key: Key?)
    data class MediaPlaylist(val segments: List<Segment>, val initUrl: String?, val isEnd: Boolean)

    fun isMaster(text: String): Boolean = text.contains("#EXT-X-STREAM-INF")

    fun resolve(base: String, ref: String): String =
        try { URI(base).resolve(ref.trim()).toString() } catch (_: Exception) { ref.trim() }

    /** Attribute list: KEY=value,KEY="quoted, value". */
    fun attrs(s: String): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < s.length) {
            val eq = s.indexOf('=', i)
            if (eq < 0) break
            val key = s.substring(i, eq).trim().uppercase()
            var j = eq + 1
            val v: String
            if (j < s.length && s[j] == '"') {
                val end = s.indexOf('"', j + 1).let { if (it < 0) s.length else it }
                v = s.substring(j + 1, end)
                j = end + 1
            } else {
                val end = s.indexOf(',', j).let { if (it < 0) s.length else it }
                v = s.substring(j, end).trim()
                j = end
            }
            out[key] = v
            i = j + 1
        }
        return out
    }

    fun parseMaster(text: String, base: String): Master {
        val variants = ArrayList<Variant>()
        val audios = ArrayList<AudioRendition>()
        val lines = text.lines().map { it.trim() }
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            if (l.startsWith("#EXT-X-STREAM-INF:")) {
                val a = attrs(l.substringAfter(':'))
                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) j++
                if (j < lines.size) {
                    val height = a["RESOLUTION"]?.substringAfter('x', "")?.toIntOrNull() ?: 0
                    variants.add(Variant(resolve(base, lines[j]), a["BANDWIDTH"]?.toLongOrNull() ?: 0L, height, a["AUDIO"]))
                }
                i = j
            } else if (l.startsWith("#EXT-X-MEDIA:")) {
                val a = attrs(l.substringAfter(':'))
                if (a["TYPE"].equals("AUDIO", true)) {
                    audios.add(AudioRendition(a["GROUP-ID"].orEmpty(), a["URI"]?.let { resolve(base, it) }, a["DEFAULT"].equals("YES", true)))
                }
            }
            i++
        }
        return Master(variants, audios)
    }

    /** Highest resolution first, then bandwidth. */
    fun best(m: Master): Variant? = m.variants.maxWithOrNull(compareBy<Variant>({ it.height }, { it.bandwidth }))

    /** The separate audio playlist that goes with [v], or null when audio is muxed into the video. */
    fun audioFor(m: Master, v: Variant): String? {
        val g = v.audioGroup ?: return null
        val list = m.audios.filter { it.groupId == g && it.url != null }
        return (list.firstOrNull { it.isDefault } ?: list.firstOrNull())?.url
    }

    fun parseMedia(text: String, base: String): MediaPlaylist {
        val segs = ArrayList<Segment>()
        var seq = 0L
        var key: Key? = null
        var init: String? = null
        var end = false
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                l.startsWith("#EXT-X-ENDLIST") -> end = true
                l.startsWith("#EXT-X-MAP:") -> attrs(l.substringAfter(':'))["URI"]?.let { init = resolve(base, it) }
                l.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(l.substringAfter(':'))
                    key = if (a["METHOD"].equals("AES-128", true) && a["URI"] != null) Key(resolve(base, a["URI"]!!), a["IV"]?.let { hex(it) }) else null
                }
                l.startsWith("#") -> {}
                else -> { segs.add(Segment(resolve(base, l), seq, key)); seq++ }
            }
        }
        return MediaPlaylist(segs, init, end)
    }

    private fun hex(s: String): ByteArray? {
        val h = s.removePrefix("0x").removePrefix("0X")
        val padded = if (h.length % 2 == 1) "0$h" else h
        return try {
            val b = ByteArray(padded.length / 2) { padded.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            if (b.size >= 16) b.copyOfRange(b.size - 16, b.size) else ByteArray(16 - b.size) + b
        } catch (_: Exception) { null }
    }

    /** IV for a segment: the one in the key tag, else the sequence number as 16 big-endian bytes. */
    fun ivFor(seg: Segment): ByteArray {
        seg.key?.iv?.let { return it }
        val iv = ByteArray(16)
        var n = seg.seq
        for (i in 15 downTo 8) { iv[i] = (n and 0xff).toByte(); n = n shr 8 }
        return iv
    }
}
