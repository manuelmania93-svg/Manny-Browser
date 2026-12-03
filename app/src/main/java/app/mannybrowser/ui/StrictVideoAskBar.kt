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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.R

/**
 * Non-modal one-tap fix when strict mode blocked third-party scripts on a page that has a video:
 * the player may be one of those scripts. Yes turns strict mode off for the site and reloads.
 */
@Composable
fun StrictVideoAskBar(state: BrowserState, modifier: Modifier = Modifier) {
    val host = state.strictVideoAsk ?: return
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.strict_video_ask, host),
                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { state.denyStrictVideo() }) { Text(stringResource(R.string.popup_ask_no)) }
                TextButton(onClick = { state.allowStrictVideo() }) { Text(stringResource(R.string.strict_video_allow)) }
            }
        }
    }
}
