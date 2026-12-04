package app.mannybrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.media.FoundMedia
import app.mannybrowser.media.MediaKind

/** Bottom sheet listing the media found on the current page; tap a row to download it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSheet(state: BrowserState) {
    val items = state.currentTab?.foundMedia?.toList().orEmpty()
    ModalBottomSheet(onDismissRequest = { state.mediaSheetOpen = false }) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(
                "Media on this page (${items.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            if (items.isEmpty()) {
                Text("Nothing found.", modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            } else {
                LazyColumn {
                    items(items) { m -> MediaRow(m) { state.downloadMedia(m); state.mediaSheetOpen = false; state.overlay = app.mannybrowser.Overlay.DOWNLOADS } }
                }
            }
        }
    }
}

@Composable
private fun MediaRow(m: FoundMedia, onClick: () -> Unit) {
    val base = Modifier.fillMaxWidth()
    val mod = if (m.downloadable) base.clickable(onClick = onClick) else base
    Row(mod.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val icon = when {
            !m.downloadable -> Icons.Filled.Warning
            m.kind == MediaKind.VIDEO -> Icons.Filled.Movie
            m.kind == MediaKind.AUDIO -> Icons.Filled.Audiotrack
            else -> Icons.Filled.Image
        }
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                m.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (m.note != null) Text(m.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        androidx.compose.material3.IconButton(onClick = {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(m.url))
        }) { Icon(Icons.Filled.ContentCopy, contentDescription = "Copy link") }
        if (m.downloadable) Icon(Icons.Filled.Download, contentDescription = "Download " + m.name)
    }
}
