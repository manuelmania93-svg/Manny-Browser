package app.mannybrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.R

/** Non-modal bar for an unprompted cross-site redirect Manny held back. Allow once loads it one time only. */
@Composable
fun RedirectBar(state: BrowserState, modifier: Modifier = Modifier) {
    val pending = state.pendingRedirect ?: return
    var preview by remember(pending) { mutableStateOf(false) }
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.redirect_blocked, pending.host),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (preview) {
                Text(pending.url, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { preview = !preview }) { Text(stringResource(R.string.redirect_preview)) }
                TextButton(onClick = { state.keepRedirectBlocked() }) { Text(stringResource(R.string.redirect_keep_blocked)) }
                TextButton(onClick = { state.allowPendingRedirect() }) { Text(stringResource(R.string.redirect_allow_once)) }
            }
        }
    }
}
