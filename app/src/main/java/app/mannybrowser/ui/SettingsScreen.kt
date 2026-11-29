package app.mannybrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R

@Composable
private fun SettingRow(title: String, subtitle: String? = null, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
}

/** Chrome-style settings list with the toggles that already exist plus data clearing and update. */
@Composable
fun SettingsScreen(state: BrowserState) {
    ListShell(stringResource(R.string.settings), state) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Header(stringResource(R.string.settings_privacy))
            SettingRow(stringResource(R.string.ad_blocker_title), stringResource(R.string.ad_blocker_sub), { state.toggleAdBlock() }) {
                Switch(checked = state.adBlockEnabled, onCheckedChange = null)
            }
            SettingRow(stringResource(R.string.popup_block_title), stringResource(R.string.popup_block_sub), { state.togglePopupBlock() }) {
                Switch(checked = state.popupBlockEnabled, onCheckedChange = null)
            }
            SettingRow(stringResource(R.string.clear_history), null, { state.clearHistory() })
            SettingRow(stringResource(R.string.clear_cookies_cache), stringResource(R.string.clear_cookies_cache_sub), { state.clearCookiesAndCache() })
            HorizontalDivider()
            Header(stringResource(R.string.settings_appearance))
            SettingRow(stringResource(R.string.dark_mode), null, { state.toggleDark() }) {
                Switch(checked = state.isDark(), onCheckedChange = null)
            }
            SettingRow(stringResource(R.string.desktop_site), null, { state.toggleDesktopSite() }) {
                Switch(checked = state.desktopSite, onCheckedChange = null)
            }
            HorizontalDivider()
            Header(stringResource(R.string.settings_about))
            SettingRow(stringResource(R.string.update_title), null, { state.overlay = Overlay.UPDATE })
        }
    }
}
