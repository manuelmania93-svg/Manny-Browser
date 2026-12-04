package app.mannybrowser.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One stream save, shown in the Downloads screen. */
class HlsJob(val id: Long, val title: String) {
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("Starting")
    var finished by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var host: String = ""
    var startedAt: Long = System.currentTimeMillis()
    @Volatile var cancelled = false
}

/**
 * Saves an HLS stream: picks the best variant of a master playlist, downloads the segments
 * (6 at a time, AES-128 decrypted, Referer and cookies sent), downloads the separate audio
 * playlist when there is one, merges video and audio into one MP4 with MediaMuxer and writes
 * it to Downloads. If merging fails the raw .ts is kept so nothing is lost.
 */
class HlsDownloader(
    private val context: Context,
    private val userAgent: String,
    private val referer: String?,
    private val cookieFor: (String) -> String?,
) {
    class Result(val usedUrls: List<String>, val fileName: String, val savedUri: String? = null, val size: Long = 0L, val mime: String = "video/mp4")

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 30_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", userAgent)
        referer?.let {
            c.setRequestProperty("Referer", it)
            // Players send Origin on their playlist/segment XHRs; hotlink-protected CDNs check it.
            try {
                val u = java.net.URI(it)
                if (u.scheme != null && u.host != null) c.setRequestProperty("Origin", u.scheme + "://" + u.host)
            } catch (_: Exception) { }
        }
        cookieFor(url)?.let { c.setRequestProperty("Cookie", it) }
        return c
    }

    private fun getBytes(url: String): ByteArray {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val c = open(url)
                try {
                    if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
                    return c.inputStream.use { it.readBytes() }
                } finally { c.disconnect() }
            } catch (e: Exception) {
                last = e
                Thread.sleep(600L * (attempt + 1))
            }
        }
        throw last ?: java.io.IOException("download failed")
    }

    private fun getText(url: String): String = String(getBytes(url), Charsets.UTF_8)

    /** Download all segments of [playlistUrl] into [out]. [report] gets segments done in this playlist. */
    private fun downloadPlaylist(playlistUrl: String, out: File, job: HlsJob, report: (Int) -> Unit): HlsParser.MediaPlaylist {
        val pl = HlsParser.parseMedia(getText(playlistUrl), playlistUrl)
        if (pl.segments.isEmpty()) throw java.io.IOException("playlist has no segments")
        if (!pl.isEnd) throw java.io.IOException("live stream (no end)")
        val keys = HashMap<String, ByteArray>()
        val pool = Executors.newFixedThreadPool(6)
        try {
            FileOutputStream(out).use { fos ->
                pl.initUrl?.let { fos.write(getBytes(it)) }
                var done = 0
                val batch = 6
                var i = 0
                while (i < pl.segments.size) {
                    if (job.cancelled) throw java.io.IOException("cancelled")
                    val part = pl.segments.subList(i, minOf(i + batch, pl.segments.size))
                    val tasks = part.map { seg ->
                        Callable {
                            var data = getBytes(seg.url)
                            val k = seg.key
                            if (k != null) {
                                val keyBytes = synchronized(keys) { keys[k.uri] } ?: getBytes(k.uri).also { synchronized(keys) { keys[k.uri] = it } }
                                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(HlsParser.ivFor(seg)))
                                data = cipher.doFinal(data)
                            }
                            data
                        }
                    }
                    for (f in pool.invokeAll(tasks)) { fos.write(f.get()); done++ }
                    report(done)
                    i += batch
                }
            }
        } finally { pool.shutdownNow() }
        return pl
    }

    fun run(masterOrMediaUrl: String, displayName: String, job: HlsJob): Result {
        val used = ArrayList<String>()
        used.add(masterOrMediaUrl)
        job.status = "Reading playlist"
        val text = getText(masterOrMediaUrl)
        var videoUrl = masterOrMediaUrl
        var audioUrl: String? = null
        if (HlsParser.isMaster(text)) {
            val m = HlsParser.parseMaster(text, masterOrMediaUrl)
            val best = HlsParser.best(m) ?: throw java.io.IOException("no variants")
            videoUrl = best.url
            audioUrl = HlsParser.audioFor(m, best)
            m.variants.forEach { used.add(it.url) }
            m.audios.forEach { a -> a.url?.let { used.add(it) } }
        }
        val tmp = File(context.cacheDir, "hls-${job.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val videoFile = File(tmp, "video.bin")
            val audioFile = File(tmp, "audio.bin")
            var videoDone = 0
            var audioDone = 0
            var videoTotal = 1
            var audioTotal = 0
            fun update() {
                val total = (videoTotal + audioTotal).coerceAtLeast(1)
                job.progress = ((videoDone + audioDone).toFloat() / total).coerceIn(0f, 0.97f)
                job.status = "Downloading segments ${videoDone + audioDone} / $total"
            }
            val vp = HlsParser.parseMedia(text.takeIf { !HlsParser.isMaster(it) } ?: getText(videoUrl), videoUrl)
            videoTotal = vp.segments.size.coerceAtLeast(1)
            if (audioUrl != null) {
                audioTotal = HlsParser.parseMedia(getText(audioUrl), audioUrl).segments.size
            }
            downloadPlaylist(videoUrl, videoFile, job) { videoDone = it; update() }
            if (audioUrl != null) downloadPlaylist(audioUrl, audioFile, job) { audioDone = it; update() }
            job.status = "Merging into MP4"
            job.progress = 0.98f
            val merged = File(tmp, "out.mp4")
            val ok = try { mux(videoFile, if (audioUrl != null) audioFile else null, merged); merged.length() > 0 } catch (_: Exception) { false }
            val finalName: String
            val savedUri: String?
            val savedSize: Long
            val savedMime: String
            if (ok) {
                finalName = displayName.removeSuffix(".m3u8").removeSuffix(".mp4") + ".mp4"
                savedUri = save(merged, finalName, "video/mp4")
                savedSize = merged.length()
                savedMime = "video/mp4"
            } else {
                finalName = displayName.removeSuffix(".m3u8").removeSuffix(".mp4") + ".ts"
                savedUri = save(videoFile, finalName, "video/mp2t")
                savedSize = videoFile.length()
                savedMime = "video/mp2t"
                if (audioUrl != null) save(audioFile, finalName.removeSuffix(".ts") + " (audio).ts", "video/mp2t")
            }
            return Result(used, finalName, savedUri, savedSize, savedMime)
        } finally { tmp.deleteRecursively() }
    }

    /** Copy the video track(s) of [video] and the audio track(s) of [audio] (or of [video]) into one MP4. */
    private fun mux(video: File, audio: File?, out: File) {
        val exV = MediaExtractor().apply { setDataSource(video.absolutePath) }
        val exA = audio?.let { MediaExtractor().apply { setDataSource(it.absolutePath) } }
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val extractors = ArrayList<MediaExtractor>()
            val perExtractor = HashMap<MediaExtractor, ArrayList<Pair<Int, Int>>>()
            fun addTracks(ex: MediaExtractor, wantVideo: Boolean, wantAudio: Boolean) {
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if ((mime.startsWith("video/") && wantVideo) || (mime.startsWith("audio/") && wantAudio)) {
                        ex.selectTrack(i)
                        perExtractor.getOrPut(ex) { ArrayList() }.add(Pair(i, muxer.addTrack(f)))
                        if (!extractors.contains(ex)) extractors.add(ex)
                    }
                }
            }
            if (exA != null) { addTracks(exV, true, false); addTracks(exA, false, true) } else addTracks(exV, true, true)
            if (perExtractor.isEmpty()) throw IllegalStateException("no tracks")
            muxer.start()
            val base = extractors.map { it.sampleTime }.filter { it >= 0 }.minOrNull() ?: 0L
            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val live = extractors.toMutableList()
            while (live.isNotEmpty()) {
                val ex = live.minByOrNull { if (it.sampleTime < 0) Long.MAX_VALUE else it.sampleTime }!!
                val t = ex.sampleTime
                if (t < 0) { live.remove(ex); continue }
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) { live.remove(ex); continue }
                val muxIdx = perExtractor[ex]!!.firstOrNull { it.first == ex.sampleTrackIndex }?.second
                if (muxIdx != null) {
                    info.set(0, size, (t - base).coerceAtLeast(0L), if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(muxIdx, buf, info)
                }
                ex.advance()
            }
            muxer.stop()
        } finally {
            try { muxer.release() } catch (_: Exception) { }
            exV.release()
            exA?.release()
        }
    }

    /** Write [src] to the public Downloads folder under [name]. */
    private fun save(src: File, name: String, mime: String): String {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_")
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("cannot create file")
            context.contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return uri.toString()
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val dest = File(dir, safe)
            src.copyTo(dest, overwrite = true)
            return dest.absolutePath
        }
    }
}
