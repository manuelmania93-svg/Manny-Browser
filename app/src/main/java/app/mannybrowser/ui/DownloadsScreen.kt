package app.mannybrowser.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R
import app.mannybrowser.media.HlsJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Kinds: 0 other, 1 image, 2 video, 3 audio. Phases: 0 running, 1 done, 2 failed.
internal class DlItem(
    val key: String,
    val title: String,
    val kind: Int,
    val phase: Int,
    val total: Long,
    val sofar: Long,
    val timeMs: Long,
    val host: String,
    val uri: String?,
    val mime: String,
    val statusText: String,
    val dmId: Long = -1L,
    val hls: HlsJob? = null,
    val progress: Float = -1f,
)

private sealed class DlRow {
    class Header(val text: String) : DlRow()
    class One(val item: DlItem) : DlRow()
    class Card(val item: DlItem) : DlRow()
    class Grid(val items: List<DlItem>) : DlRow()
    class Active(val item: DlItem) : DlRow()
}

private fun kindOf(mime: String?, name: String): Int {
    val m = (mime ?: "").lowercase(Locale.ROOT)
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "avif") -> 1
        m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "3gp") -> 2
        m.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "wav", "flac", "opus") -> 3
        else -> 0
    }
}

/** Decimal units like Google Files ("1,76 MB", "231,76 GB"). */
private fun fmtDec(b: Long): String {
    val l = Locale.getDefault()
    return when {
        b >= 1_000_000_000L -> String.format(l, "%.2f GB", b / 1e9)
        b >= 1_000_000L -> String.format(l, "%.2f MB", b / 1e6)
        b >= 1_000L -> String.format(l, "%.2f kB", b / 1e3)
        else -> "$b B"
    }
}

private fun hostOf(url: String?): String = try {
    if (url == null) "" else (java.net.URI(url).host ?: "")
} catch (_: Exception) { "" }

private fun queryDm(context: Context): List<DlItem> {
    val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val out = mutableListOf<DlItem>()
    try {
        dm.query(DownloadManager.Query())?.use { c ->
            val iId = c.getColumnIndex(DownloadManager.COLUMN_ID)
            val iT = c.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val iS = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val iTot = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val iSo = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val iR = c.getColumnIndex(DownloadManager.COLUMN_REASON)
            val iTime = c.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
            val iMime = c.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
            val iUri = c.getColumnIndex(DownloadManager.COLUMN_URI)
            while (c.moveToNext()) {
                val id = if (iId >= 0) c.getLong(iId) else -1L
                val title = (if (iT >= 0) c.getString(iT) else null) ?: "?"
                val status = if (iS >= 0) c.getInt(iS) else 0
                val total = if (iTot >= 0) c.getLong(iTot) else -1L
                val sofar = if (iSo >= 0) c.getLong(iSo) else 0L
                val reason = if (iR >= 0) c.getInt(iR) else 0
                val time = if (iTime >= 0) c.getLong(iTime) else 0L
                val mime = (if (iMime >= 0) c.getString(iMime) else null) ?: ""
                val host = hostOf(if (iUri >= 0) c.getString(iUri) else null)
                val phase = when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> 1
                    DownloadManager.STATUS_FAILED -> 2
                    else -> 0
                }
                val text = when (status) {
                    DownloadManager.STATUS_FAILED -> "Failed (error $reason)"
                    DownloadManager.STATUS_PENDING -> "Waiting to start..."
                    DownloadManager.STATUS_PAUSED -> "Paused, " + fmtDec(sofar)
                    else -> (if (total > 0) (sofar * 100 / total).toString() + "%  " else "") + fmtDec(sofar) + (if (total > 0) " / " + fmtDec(total) else "")
                }
                out.add(DlItem(
                    key = "dm$id", title = title, kind = kindOf(mime, title), phase = phase,
                    total = total, sofar = sofar, timeMs = time, host = host, uri = null,
                    mime = mime, statusText = text, dmId = id,
                    progress = if (total > 0) (sofar.toFloat() / total).coerceIn(0f, 1f) else -1f,
                ))
            }
        }
    } catch (_: Exception) { }
    return out
}

private val thumbCache = object : android.util.LruCache<String, Bitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
}

private fun toUri(u: String): Uri = if (u.contains("://")) Uri.parse(u) else Uri.fromFile(File(u))

private fun loadThumb(context: Context, key: String, uri: Uri, kind: Int): Bitmap? = try {
    when (kind) {
        1 -> {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (o.outWidth / sample > 1000 || o.outHeight / sample > 1000) sample *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
        }
        2 -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                val f = r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0L)
                if (f != null && f.width > 1000) Bitmap.createScaledBitmap(f, 1000, (f.height * 1000f / f.width).toInt().coerceAtLeast(1), true) else f
            } finally { try { r.release() } catch (_: Exception) { } }
        }
        else -> null
    }
} catch (_: Throwable) { null }

private fun itemUri(context: Context, it: DlItem): Uri? {
    if (it.dmId >= 0) {
        return try {
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).getUriForDownloadedFile(it.dmId)
        } catch (_: Exception) { null }
    }
    return it.uri?.let { u -> toUri(u) }
}

@Composable
private fun Thumb(item: DlItem, modifier: Modifier, ratioFromImage: Boolean, crop: Boolean) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.key, item.phase) {
        if (item.phase != 1 || (item.kind != 1 && item.kind != 2)) return@produceState
        val cached = thumbCache.get(item.key)
        if (cached != null) { value = cached; return@produceState }
        val uri = itemUri(context, item) ?: return@produceState
        val b = withContext(Dispatchers.IO) { loadThumb(context, item.key, uri, item.kind) }
        if (b != null) thumbCache.put(item.key, b)
        value = b
    }
    val ratio = if (ratioFromImage) (bmp?.let { it.width.toFloat() / it.height } ?: 1.6f).coerceIn(0.6f, 1.9f) else 1f
    Box(modifier.aspectRatio(ratio).background(Color(0xFFAAAAAA)), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        if (item.kind == 2) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(34.dp))
            }
        }
    }
}

private fun openItem(context: Context, it: DlItem) {
    val u = itemUri(context, it)
    if (u == null) { Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show(); return }
    try {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(u, it.mime.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    } catch (_: Exception) { Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

private fun shareItem(context: Context, it: DlItem) {
    val u = itemUri(context, it)
    if (u == null) { Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show(); return }
    try {
        val i = Intent(Intent.ACTION_SEND).setType(it.mime.ifBlank { "*/*" }).putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) { Toast.makeText(context, "Cannot share this file", Toast.LENGTH_SHORT).show() }
}

private fun deleteItem(context: Context, state: BrowserState, it: DlItem) {
    try {
        if (it.dmId >= 0) {
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(it.dmId)
        } else if (it.uri != null) {
            if (it.uri.contains("://")) context.contentResolver.delete(Uri.parse(it.uri), null, null) else File(it.uri).delete()
            state.stores.removeStreamDone(it.uri)
        } else if (it.hls != null) {
            state.hlsJobs.remove(it.hls)
        }
    } catch (_: Exception) { }
}

@Composable
private fun ItemMenu(context: Context, state: BrowserState, item: DlItem, onDelete: (DlItem) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = null) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (item.phase == 1) {
                DropdownMenuItem(text = { Text(stringResource(R.string.dl_open)) }, onClick = { open = false; openItem(context, item) })
                DropdownMenuItem(text = { Text(stringResource(R.string.dl_share)) }, onClick = { open = false; shareItem(context, item) })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.dl_delete)) }, onClick = { open = false; onDelete(item) })
        }
    }
}

@Composable
private fun Subline(item: DlItem) {
    val t = fmtDec(item.total.coerceAtLeast(item.sofar)) + (if (item.host.isNotBlank()) " \u2022 " + item.host else "")
    Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(state: BrowserState) {
    val context = LocalContext.current
    var dm by remember { mutableStateOf(queryDm(context)) }
    var done by remember { mutableStateOf(state.stores.streamDone()) }
    val speeds = remember { mutableStateMapOf<String, Long>() }
    LaunchedEffect(Unit) {
        var last = dm.associate { it.key to it.sofar }
        var lastAt = System.currentTimeMillis()
        while (true) {
            delay(700)
            val now = queryDm(context)
            val t = System.currentTimeMillis()
            val dt = (t - lastAt).coerceAtLeast(1)
            now.forEach { d ->
                val prev = last[d.key]
                speeds[d.key] = if (prev != null && d.phase == 0) ((d.sofar - prev) * 1000 / dt).coerceAtLeast(0L) else 0L
            }
            last = now.associate { it.key to it.sofar }
            lastAt = t
            dm = now
            done = state.stores.streamDone()
        }
    }
    var filter by remember { mutableIntStateOf(-1) } // -1 all, 2 videos, 3 audio, 1 images, 0 documents
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showGear by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<DlItem?>(null) }

    val all = ArrayList<DlItem>()
    all.addAll(dm)
    for (j in state.hlsJobs.toList()) {
        if (j.finished && !j.failed) continue // saved streams come from the stored list below
        all.add(DlItem(
            key = "hls" + j.id, title = j.title, kind = 2, phase = if (j.failed) 2 else 0, total = -1L, sofar = 0L,
            timeMs = j.startedAt, host = j.host, uri = null, mime = "video/mp4", statusText = j.status, hls = j,
            progress = j.progress,
        ))
    }
    for (d in done) {
        all.add(DlItem(
            key = "st" + d.uri, title = d.name, kind = kindOf(d.mime, d.name), phase = 1, total = d.size, sofar = d.size,
            timeMs = d.time, host = d.host, uri = d.uri, mime = d.mime, statusText = "",
        ))
    }
    val q = query.trim().lowercase(Locale.ROOT)
    val visible = all.filter { q.isEmpty() || it.title.lowercase(Locale.ROOT).contains(q) }
    val running = visible.filter { it.phase != 1 }.sortedByDescending { it.timeMs }
    val finished = visible.filter { it.phase == 1 && (filter == -1 || it.kind == filter) }.sortedByDescending { it.timeMs }

    val dayFmt = remember { SimpleDateFormat("d. MMM yyyy", Locale.getDefault()) }
    val dayKey = remember { SimpleDateFormat("yyyyMMdd", Locale.US) }
    val justNow = stringResource(R.string.dl_just_now)
    val runningLabel = stringResource(R.string.dl_running)
    val rows = ArrayList<DlRow>()
    if (running.isNotEmpty()) {
        rows.add(DlRow.Header(runningLabel))
        running.forEach { rows.add(DlRow.Active(it)) }
    }
    var i = 0
    var lastDay = ""
    val now = System.currentTimeMillis()
    while (i < finished.size) {
        val cur = finished[i]
        val dk = dayKey.format(Date(cur.timeMs))
        if (dk != lastDay) {
            lastDay = dk
            rows.add(DlRow.Header(if (now - cur.timeMs < 10 * 60_000L) justNow else dayFmt.format(Date(cur.timeMs))))
        }
        if (cur.kind == 1) {
            val run = ArrayList<DlItem>()
            var k = i
            while (k < finished.size && finished[k].kind == 1 && dayKey.format(Date(finished[k].timeMs)) == dk) { run.add(finished[k]); k++ }
            if (run.size == 1) rows.add(DlRow.Card(run[0])) else run.chunked(2).forEach { pair -> rows.add(DlRow.Grid(pair)) }
            i = k
        } else {
            rows.add(if (cur.kind == 2) DlRow.Card(cur) else DlRow.One(cur))
            i++
        }
    }

    val storage = remember(dm.size, done.size) {
        try {
            val sf = StatFs(Environment.getExternalStorageDirectory().path)
            val total = sf.blockCountLong * sf.blockSizeLong
            val free = sf.availableBlocksLong * sf.blockSizeLong
            fmtDec(total - free) to fmtDec(total)
        } catch (_: Exception) { "?" to "?" }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) {
                    TextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text(stringResource(R.string.dl_search)) },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(stringResource(R.string.downloads), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showGear = true }) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.dl_settings)) }
                }
                IconButton(onClick = { if (searching) { searching = false; query = "" } else searching = true }) {
                    Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, contentDescription = stringResource(R.string.dl_search))
                }
                if (!searching) IconButton(onClick = { state.overlay = Overlay.NONE }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.dl_close)) }
            }
            Text(
                stringResource(R.string.dl_storage, storage.first, storage.second),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    -1 to R.string.dl_all, 2 to R.string.dl_videos, 3 to R.string.dl_audio, 1 to R.string.dl_images, 0 to R.string.dl_docs
                ).forEach { (f, label) ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(stringResource(label)) })
                }
            }
            if (rows.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.no_downloads)) }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(rows) { row ->
                        when (row) {
                            is DlRow.Header -> Text(row.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp))
                            is DlRow.Active -> {
                                val d = row.item
                                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(d.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (d.phase == 0) IconButton(onClick = {
                                            if (d.hls != null) d.hls.cancelled = true
                                            else try { (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(d.dmId) } catch (_: Exception) { }
                                        }) { Icon(Icons.Filled.Close, contentDescription = "Cancel download") }
                                        else ItemMenu(context, state, d) { toDelete = it }
                                    }
                                    if (d.phase == 0) {
                                        if (d.progress >= 0f) LinearProgressIndicator(progress = { d.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                    }
                                    val sp = speeds[d.key] ?: 0L
                                    Text(
                                        d.statusText + (if (sp > 0) "  " + fmtDec(sp) + "/s" else "") + (if (d.host.isNotBlank()) " \u2022 " + d.host else ""),
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                            is DlRow.Grid -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.items.forEach { g ->
                                    Box(Modifier.weight(1f).clickable { openItem(context, g) }) {
                                        Thumb(g, Modifier.fillMaxWidth(), ratioFromImage = false, crop = true)
                                    }
                                }
                                if (row.items.size == 1) Spacer(Modifier.weight(1f))
                            }
                            is DlRow.Card -> {
                                val d = row.item
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                        .clickable { openItem(context, d) }
                                ) {
                                    Thumb(d, Modifier.fillMaxWidth().padding(2.dp).clip(RoundedCornerShape(18.dp)), ratioFromImage = d.kind == 1, crop = false)
                                    Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(d.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Subline(d)
                                        }
                                        ItemMenu(context, state, d) { toDelete = it }
                                    }
                                }
                            }
                            is DlRow.One -> {
                                val d = row.item
                                Row(Modifier.fillMaxWidth().clickable { openItem(context, d) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.InsertDriveFile, contentDescription = null)
                                    }
                                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                        Text(d.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Subline(d)
                                    }
                                    ItemMenu(context, state, d) { toDelete = it }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    toDelete?.let { d ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.dl_delete_q)) },
            text = { Text(d.title) },
            confirmButton = {
                TextButton(onClick = {
                    deleteItem(context, state, d)
                    toDelete = null
                    dm = queryDm(context)
                    done = state.stores.streamDone()
                }) { Text(stringResource(R.string.dl_delete)) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.dl_cancel)) } },
        )
    }
    if (showGear) {
        AlertDialog(
            onDismissRequest = { showGear = false },
            title = { Text(stringResource(R.string.dl_settings)) },
            text = {
                Text(stringResource(R.string.dl_folder) + "\n" + Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath)
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val mgr = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        queryDm(context).filter { it.phase == 2 }.forEach { mgr.remove(it.dmId) }
                    } catch (_: Exception) { }
                    state.hlsJobs.removeAll { it.failed }
                    dm = queryDm(context)
                    showGear = false
                }) { Text(stringResource(R.string.dl_clear_failed)) }
            },
            dismissButton = { TextButton(onClick = { showGear = false }) { Text(stringResource(R.string.dl_close)) } },
        )
    }
}
