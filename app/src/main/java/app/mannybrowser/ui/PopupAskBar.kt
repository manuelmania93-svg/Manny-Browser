package app.mannybrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.R

/** Non-modal question for a window a tapped page script wants to open. Ad hosts never get here. */
@Composable
fun PopupAskBar(state: BrowserState, modifier: Modifier = Modifier) {
    val pending = state.pendingPopup ?: return
    var background by remember(pending) { mutableStateOf(false) }
    var closeOpener by remember(pending) { mutableStateOf(false) }
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.popup_ask, pending.fromHost, pending.host),
                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = background, onCheckedChange = { background = it })
                Text(stringResource(R.string.popup_ask_background), style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = closeOpener, onCheckedChange = { closeOpener = it })
                Text(stringResource(R.string.popup_ask_close_opener), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { state.denyPendingPopup() }) { Text(stringResource(R.string.popup_ask_no)) }
                TextButton(onClick = { state.allowPendingPopup(background, closeOpener) }) { Text(stringResource(R.string.popup_ask_yes)) }
            }
        }
    }
}
