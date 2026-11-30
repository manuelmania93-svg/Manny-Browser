package app.mannybrowser.media

import org.json.JSONArray
import java.net.URLDecoder

enum class MediaKind { VIDEO, AUDIO, IMAGE, STREAM }

/**
 * One downloadable (or explained-as-not-downloadable) media item found on a page.
 * [downloadable] is false for blob: URLs and playlists (HLS/DASH), which need the
 * segment downloader that is not part of this step.
 */
data class FoundMedia(
    val url: String,
    val kind: MediaKind,
    val name: String,
    val referer: String?,
    val downloadable: Boolean = true,
    val note: String? = null,
)

/** Pure helpers: classify a URL or content type, and parse the page-scan result. No Android classes. */
object MediaSniffer {
    private val videoExt = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "avi", "flv")
    private val audioExt = setOf("mp3", "m4a", "ogg", "oga", "opus", "wav", "flac", "aac")
    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp")
    private val streamExt = setOf("m3u8", "mpd")
    /** Fragments of a stream, never offered one by one. */
    private val segmentExt = setOf("ts", "m4s", "cmfv", "cmfa")
    const val MAX_PER_TAB = 60

    fun extensionOf(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val last = path.substringAfterLast('/')
        return if (last.contains('.')) last.substringAfterLast('.').lowercase() else ""
    }

    /** Network-level classification: video, audio and stream playlists only (images come from the page scan). */
    fun classifyRequest(url: String, mime: String? = null): MediaKind? {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return null
        val ext = extensionOf(url)
        if (ext in segmentExt) return null
        val m = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            m == "application/vnd.apple.mpegurl" || m == "application/x-mpegurl" || m == "application/dash+xml" -> MediaKind.STREAM
            ext in streamExt -> MediaKind.STREAM
            m.startsWith("video/") || ext in videoExt -> MediaKind.VIDEO
            m.startsWith("audio/") || ext in audioExt -> MediaKind.AUDIO
            else -> null
        }
    }

    fun fileName(url: String, kind: MediaKind): String {
        val path = url.substringBefore('#').substringBefore('?')
        val last = path.substringAfterLast('/')
        val decoded = try { URLDecoder.decode(last, "UTF-8") } catch (_: Exception) { last }
        val clean = decoded.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80)
        if (clean.isNotBlank() && clean.contains('.')) return clean
        val ext = when (kind) {
            MediaKind.VIDEO -> "mp4"
            MediaKind.AUDIO -> "mp3"
            MediaKind.IMAGE -> "jpg"
            MediaKind.STREAM -> "m3u8"
        }
        val base = clean.ifBlank { "media" }
        return "$base.$ext"
    }

    /**
     * Readable file name. Sites often serve files as hashes ("b8b34fa7851b5_QG8vWO14tN_part1.mp4").
     * When the URL name looks opaque and the page has a title, use the title, keeping a "part N" marker.
     */
    fun friendlyName(name: String, pageTitle: String?): String {
        val title = pageTitle?.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), " ")?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (title.isBlank()) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        val part = Regex("[_-]?part[_-]?(\\d+)$", RegexOption.IGNORE_CASE).find(base)
        val core = if (part != null) base.removeRange(part.range) else base
        val opaque = !core.contains(' ') && core.length >= 12 &&
            core.any { it.isDigit() } && core.any { it.isLetter() }
        if (!opaque) return name
        val t = title.take(80).trim()
        return if (part != null) "$t (part ${part.groupValues[1]})$ext" else "$t$ext"
    }

    fun fromRequest(url: String, mime: String?, referer: String?): FoundMedia? {
        val kind = classifyRequest(url, mime) ?: return null
        return build(url, kind, referer)
    }

    private fun build(url: String, kind: MediaKind, referer: String?): FoundMedia {
        if (kind == MediaKind.STREAM) {
            return if (extensionOf(url) == "mpd") FoundMedia(url, kind, fileName(url, kind).removeSuffix(".mpd") + ".mpd", referer, false, "DASH stream (.mpd) is not supported yet.")
            else FoundMedia(url, kind, fileName(url, kind), referer, true, "Stream (HLS): saved as one MP4 with the best quality.")
        }
        return FoundMedia(url, kind, fileName(url, kind), referer)
    }

    /**
     * Page-scan result: JSON array of {"u": url, "k": "video|audio|image", "w": width, "h": height}.
     * Images smaller than 200 px on either side are dropped (icons, sprites, trackers).
     */
    fun parseScan(json: String?, pageUrl: String?): List<FoundMedia> {
        if (json.isNullOrBlank()) return emptyList()
        val text = json.trim().let { if (it.startsWith("\"")) unquote(it) else it }
        val arr = try { JSONArray(text) } catch (_: Exception) { return emptyList() }
        val out = ArrayList<FoundMedia>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("u")
            if (u.isBlank()) continue
            val k = o.optString("k")
            if (u.startsWith("blob:")) {
                out.add(FoundMedia(u, if (k == "audio") MediaKind.AUDIO else MediaKind.VIDEO, "Blob stream", pageUrl, false,
                    "Built by the page from pieces (blob). It has no direct file."))
                continue
            }
            if (!(u.startsWith("http://") || u.startsWith("https://"))) continue
            when (k) {
                "image" -> {
                    if (o.optInt("w") < 200 || o.optInt("h") < 200) continue
                    out.add(build(u, MediaKind.IMAGE, pageUrl))
                }
                "audio" -> out.add(build(u, classifyRequest(u).takeIf { it == MediaKind.STREAM } ?: MediaKind.AUDIO, pageUrl))
                else -> out.add(build(u, classifyRequest(u).takeIf { it == MediaKind.STREAM } ?: MediaKind.VIDEO, pageUrl))
            }
        }
        return out
    }

    private fun unquote(s: String): String = try {
        JSONArray("[$s]").getString(0)
    } catch (_: Exception) { s }

    /** JS run in the page. Returns a JSON string (evaluateJavascript wraps it in quotes). */
    const val SCAN_JS = """(function(){try{var r=[];var seen={};function add(u,k,w,h){if(!u||seen[u])return;seen[u]=1;r.push({u:u,k:k,w:w||0,h:h||0});}
document.querySelectorAll('video').forEach(function(v){add(v.currentSrc||v.src,'video');v.querySelectorAll('source').forEach(function(s){add(s.src,'video');});});
document.querySelectorAll('audio').forEach(function(a){add(a.currentSrc||a.src,'audio');a.querySelectorAll('source').forEach(function(s){add(s.src,'audio');});});
document.querySelectorAll('img').forEach(function(i){add(i.currentSrc||i.src,'image',i.naturalWidth,i.naturalHeight);});
var mv=document.querySelector('meta[property="og:video"],meta[property="og:video:url"]');if(mv)add(mv.content,'video');
return JSON.stringify(r.slice(0,80));}catch(e){return '[]';}})()"""
}
