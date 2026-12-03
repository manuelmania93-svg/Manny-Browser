package app.mannybrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R

@Composable
private fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 20.dp))
        trailing?.invoke()
    }
}

/** Chrome-style menu: icon row (forward, bookmark, download, page info, reload) over a list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(state: BrowserState) {
    val tab = state.currentTab
    val hasPage = tab?.url != null
    val pausedHere = state.isBlockerPaused(tab?.url)
    val bookmarked = state.isBookmarkedNow()
    fun close(action: () -> Unit) = { state.menuOpen = false; action() }

    ModalBottomSheet(
        onDismissRequest = { state.menuOpen = false },
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (hasPage) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = close { tab?.webView?.goForward() }, enabled = tab?.webView?.canGoForward() == true) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                    }
                    IconButton(onClick = close { state.toggleBookmark() }) {
                        Icon(
                            if (bookmarked) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = stringResource(R.string.add_bookmark)
                        )
                    }
                    IconButton(onClick = close { state.overlay = Overlay.DOWNLOADS }) {
                        Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.downloads))
                    }
                    IconButton(onClick = close { state.siteInfoOpen = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "Site info")
                    }
                    IconButton(onClick = close { tab?.webView?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
                HorizontalDivider()
            }
            MenuRow(Icons.Filled.Add, stringResource(R.string.new_tab), close { state.newTab() })
            if (hasPage) {
                MenuRow(Icons.Filled.Star, stringResource(R.string.add_bookmark), close { state.toggleBookmark() })
            }
            MenuRow(Icons.Filled.History, stringResource(R.string.history), close { state.overlay = Overlay.HISTORY })
            MenuRow(Icons.Filled.Download, stringResource(R.string.downloads), close { state.overlay = Overlay.DOWNLOADS })
            MenuRow(Icons.Filled.Bookmarks, stringResource(R.string.bookmarks), close { state.overlay = Overlay.BOOKMARKS })
            HorizontalDivider()
            if (hasPage) {
                MenuRow(Icons.Filled.Share, stringResource(R.string.share), close { state.shareCurrent() })
                MenuRow(Icons.Filled.FindInPage, stringResource(R.string.find_in_page), close { state.findBarOpen = true })
                MenuRow(Icons.Filled.Computer, stringResource(R.string.desktop_site), close { state.toggleDesktopSite() }) {
                    Checkbox(checked = state.desktopSite, onCheckedChange = null)
                }
                MenuRow(
                    Icons.Filled.PauseCircle,
                    stringResource(if (pausedHere) R.string.ad_blocker_resume_site else R.string.ad_blocker_pause_site),
                    close { state.toggleSitePause() }
                )
                MenuRow(Icons.Filled.Security, stringResource(R.string.strict_scripts_site), close { state.toggleStrictSite() }) {
                    Checkbox(checked = state.isStrict(tab?.url), onCheckedChange = null)
                }
            }
            MenuRow(Icons.Filled.Security, stringResource(if (state.adBlockEnabled) R.string.ad_blocker_on else R.string.ad_blocker_off), close { state.toggleAdBlock() })
            MenuRow(Icons.Filled.Fullscreen, stringResource(R.string.fullscreen), close { state.enterFullscreen() })
            MenuRow(Icons.Filled.DarkMode, stringResource(R.string.dark_mode), close { state.toggleDark() }) {
                Checkbox(checked = state.isDark(), onCheckedChange = null)
            }
            HorizontalDivider()
            MenuRow(Icons.Filled.Settings, stringResource(R.string.settings), close { state.overlay = Overlay.SETTINGS })
        }
    }
}
