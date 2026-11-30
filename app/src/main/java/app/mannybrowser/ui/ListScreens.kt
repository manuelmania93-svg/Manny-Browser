package app.mannybrowser.ui

import android.app.DownloadManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ListShell(title: String, state: BrowserState, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { state.overlay = Overlay.NONE }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

@Composable
private fun UrlRow(
    title: String,
    url: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title.ifBlank { url }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
fun BookmarksScreen(state: BrowserState) {
    ListShell(stringResource(R.string.bookmarks), state) {
        if (state.bookmarks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.no_bookmarks))
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.bookmarks) { b ->
                    UrlRow(b.title, b.url, onClick = {
                        state.navigate(b.url)
                        state.overlay = Overlay.NONE
                    }) {
                        IconButton(onClick = { state.removeBookmark(b.url) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.delete))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(state: BrowserState) {
    ListShell(stringResource(R.string.history), state) {
        if (state.history.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.no_history))
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { }
                    TextButton(onClick = { state.clearHistory() }) {
                        Text(stringResource(R.string.clear_history))
                    }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(state.history) { h ->
                        UrlRow(h.title, h.url, onClick = {
                            state.navigate(h.url)
                            state.overlay = Overlay.NONE
                        }) {
                            Text(
                                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(h.time)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class DlRow(
    val id: Long, val title: String, val status: Int, val total: Long, val sofar: Long, val reason: Int,
)

private fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> String.format("%.2f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format("%.1f MB", b / 1048576.0)
    b >= 1L shl 10 -> String.format("%.0f KB", b / 1024.0)
    else -> "$b B"
}

@Composable
fun DownloadsScreen(state: BrowserState) {
    val context = LocalContext.current
    var downloads by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(queryDownloads(context)) }
    val speeds = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateMapOf<Long, Long>() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var last = downloads.associate { it.id to it.sofar }
        var lastAt = System.currentTimeMillis()
        while (true) {
            kotlinx.coroutines.delay(700)
            val now = queryDownloads(context)
            val t = System.currentTimeMillis()
            val dt = (t - lastAt).coerceAtLeast(1)
            now.forEach { d ->
                val prev = last[d.id]
                speeds[d.id] = if (prev != null && d.status == DownloadManager.STATUS_RUNNING) ((d.sofar - prev) * 1000 / dt).coerceAtLeast(0L) else 0L
            }
            last = now.associate { it.id to it.sofar }
            lastAt = t
            downloads = now
        }
    }
    ListShell(stringResource(R.string.downloads), state) {
        if (downloads.isEmpty() && state.hlsJobs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.no_downloads))
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.hlsJobs.toList(), key = { "hls" + it.id }) { j ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(j.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (!j.finished) IconButton(onClick = { j.cancelled = true }) { Icon(Icons.Filled.Close, contentDescription = "Cancel download") }
                        }
                        if (!j.finished) androidx.compose.material3.LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        Text(j.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                items(downloads, key = { it.id }) { d ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (d.status == DownloadManager.STATUS_RUNNING || d.status == DownloadManager.STATUS_PENDING || d.status == DownloadManager.STATUS_PAUSED) {
                                IconButton(onClick = {
                                    try { (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(d.id) } catch (_: Exception) { }
                                }) { Icon(Icons.Filled.Close, contentDescription = "Cancel download") }
                            }
                        }
                        val active = d.status == DownloadManager.STATUS_RUNNING || d.status == DownloadManager.STATUS_PENDING || d.status == DownloadManager.STATUS_PAUSED
                        if (active) {
                            if (d.total > 0) {
                                androidx.compose.material3.LinearProgressIndicator(progress = { (d.sofar.toFloat() / d.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                            } else {
                                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                            }
                        }
                        val sp = speeds[d.id] ?: 0L
                        val line = when (d.status) {
                            DownloadManager.STATUS_SUCCESSFUL -> "Done, " + fmtSize(d.total.coerceAtLeast(d.sofar))
                            DownloadManager.STATUS_FAILED -> "Failed (error " + d.reason + ")"
                            DownloadManager.STATUS_PENDING -> "Waiting to start..."
                            DownloadManager.STATUS_PAUSED -> "Paused, " + fmtSize(d.sofar)
                            else -> {
                                val pct = if (d.total > 0) (d.sofar * 100 / d.total).toString() + "%  " else ""
                                pct + fmtSize(d.sofar) + (if (d.total > 0) " / " + fmtSize(d.total) else "") + (if (sp > 0) "  " + fmtSize(sp) + "/s" else "")
                            }
                        }
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

private fun queryDownloads(context: Context): List<DlRow> {
    val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val out = mutableListOf<DlRow>()
    try {
        val c = dm.query(DownloadManager.Query())
        c?.use {
            val iId = it.getColumnIndex(DownloadManager.COLUMN_ID)
            val iT = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val iS = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val iTot = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val iSo = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val iR = it.getColumnIndex(DownloadManager.COLUMN_REASON)
            while (it.moveToNext()) {
                out.add(DlRow(
                    if (iId >= 0) it.getLong(iId) else out.size.toLong(),
                    (if (iT >= 0) it.getString(iT) else null) ?: "?",
                    if (iS >= 0) it.getInt(iS) else 0,
                    if (iTot >= 0) it.getLong(iTot) else -1,
                    if (iSo >= 0) it.getLong(iSo) else 0,
                    if (iR >= 0) it.getInt(iR) else 0,
                ))
            }
        }
    } catch (_: Exception) { }
    return out
}

@Composable
fun UpdateOverlay(state: BrowserState) {
    ListShell(stringResource(R.string.update_title), state) {
        UpdateScreen(state)
    }
}
