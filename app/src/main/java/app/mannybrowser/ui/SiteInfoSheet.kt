package app.mannybrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import app.mannybrowser.R
import app.mannybrowser.adblock.AdBlocker
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
private fun InfoRow(icon: ImageVector, title: String, subtitle: String?, onClick: (() -> Unit)? = null) {
    val m = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(m.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(start = 20.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Site info like Chrome's lock sheet: domain, connection security, cookies/site data, last visit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteInfoSheet(state: BrowserState) {
    val url = state.currentTab?.url
    val host = AdBlocker.hostOf(url) ?: url.orEmpty()
    val secure = url?.startsWith("https://") == true
    val cookies = state.siteCookieCount(url)
    val last = state.lastVisitedOf(url)
    val lastText = last?.let {
        val c = Calendar.getInstance().apply { timeInMillis = it }
        val n = Calendar.getInstance()
        val today = c.get(Calendar.YEAR) == n.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR)
        val t = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))
        if (today) stringResource(R.string.last_visit_today, t) else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
    }
    ModalBottomSheet(onDismissRequest = { state.siteInfoOpen = false }) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(host, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            InfoRow(
                if (secure) Icons.Filled.Lock else Icons.Filled.Warning,
                stringResource(if (secure) R.string.connection_secure else R.string.connection_not_secure),
                null
            )
            InfoRow(
                Icons.Filled.Cookie,
                stringResource(R.string.cookies_site_data),
                stringResource(R.string.cookies_count_tap, cookies)
            ) { state.clearSiteData(url); state.siteInfoOpen = false }
            if (lastText != null) InfoRow(Icons.Filled.Schedule, lastText, null)
        }
    }
}
