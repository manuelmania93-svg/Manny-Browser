package app.mannybrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R
import app.mannybrowser.data.TabHistoryEntry
import java.text.DateFormat
import java.util.Date

@Composable
fun TabHistoryScreen(state: BrowserState) {
    var removing by remember { mutableStateOf<TabHistoryEntry?>(null) }
    var deletionFailed by remember { mutableStateOf(false) }
    ListShell(stringResource(R.string.tab_history), state, onBack = { state.overlay = Overlay.TABS }) {
        if (state.tabHistory.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.tab_history_empty))
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.tabHistory, key = { it.id }) { entry ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(entry.savedAt)), style = MaterialTheme.typography.titleMedium)
                        val tabs = entry.session.tabs.size
                        val groups = entry.session.groups.size
                        Text(stringResource(R.string.tab_history_summary,
                            pluralStringResource(R.plurals.tab_history_tabs, tabs, tabs),
                            pluralStringResource(R.plurals.tab_history_groups, groups, groups)))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { removing = entry }) { Text(stringResource(R.string.delete)) }
                            TextButton(onClick = { state.reopenTabHistory(entry.id) }) {
                                Text(stringResource(R.string.tab_history_reopen))
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    removing?.let { entry ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.tab_history_delete_title)) },
            text = { Text(stringResource(R.string.tab_history_delete_message)) },
            confirmButton = {
                TextButton(onClick = { deletionFailed = !state.deleteTabHistory(entry.id); removing = null }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    if (deletionFailed) {
        AlertDialog(onDismissRequest = { deletionFailed = false },
            text = { Text(stringResource(R.string.tab_history_delete_failed)) },
            confirmButton = { TextButton(onClick = { deletionFailed = false }) { Text(stringResource(android.R.string.ok)) } })
    }
}
