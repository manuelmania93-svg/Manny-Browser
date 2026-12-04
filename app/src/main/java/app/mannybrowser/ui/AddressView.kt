package app.mannybrowser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay

private data class Suggestion(val title: String, val url: String)

private fun hostOf(url: String): String =
    url.substringAfter("://").substringBefore('/').removePrefix("www.")

/**
 * Full-screen address view (opened by double tap on the address pill): search field with clear,
 * a "copied link" row (share, copy, edit), shortcut tiles of favorite sites and, while typing,
 * suggestions from history and favorites. Back or the arrow returns to the page unchanged.
 */
@Composable
fun AddressView(state: BrowserState) {
    val context = LocalContext.current
    val start = state.currentTab?.url.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val clip = remember {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = try { cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim() } catch (_: Exception) { null }
        t?.takeIf { (it.startsWith("http://") || it.startsWith("https://")) && !it.contains(' ') }
    }

    fun go(input: String) {
        if (input.isBlank()) return
        state.overlay = Overlay.NONE
        state.navigate(input)
    }

    val q = field.text.trim()
    val suggestions = remember(q, state.history, state.bookmarks) {
        val all = (state.bookmarks.map { Suggestion(it.title, it.url) } + state.history.map { Suggestion(it.title, it.url) })
            .distinctBy { it.url }
        if (q.isEmpty()) emptyList()
        else all.filter { it.url.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }.take(8)
    }
    val tiles = remember(state.history, state.bookmarks) {
        (state.bookmarks.map { Suggestion(it.title, it.url) } + state.history.map { Suggestion(it.title, it.url) })
            .distinctBy { hostOf(it.url) }.filter { hostOf(it.url).isNotBlank() }.take(8)
    }

    Surface(Modifier.fillMaxSize().semantics { contentDescription = "Address view" }, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { state.overlay = Overlay.NONE }, modifier = Modifier.semantics { contentDescription = "Close address view" }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
                BasicTextField(
                    value = field,
                    onValueChange = { field = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go(field.text) }),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { inner ->
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.weight(1f).padding(vertical = 12.dp)) { inner() }
                            if (field.text.isNotEmpty()) {
                                IconButton(onClick = { field = TextFieldValue("") }, modifier = Modifier.size(40.dp).semantics { contentDescription = "Clear" }) {
                                    Icon(Icons.Filled.Close, contentDescription = null)
                                }
                            }
                        }
                    }
                )
            }

            LazyColumn(Modifier.fillMaxSize()) {
                if (clip != null && q.isEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { go(clip) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(24.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                                Text("Copied link", style = MaterialTheme.typography.bodyLarge)
                                Text(clip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, clip)
                                context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Icon(Icons.Filled.Share, contentDescription = "Share copied link") }
                            IconButton(onClick = {
                                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", clip))
                            }) { Icon(Icons.Filled.ContentCopy, contentDescription = "Copy link") }
                            IconButton(onClick = { field = TextFieldValue(clip, TextRange(clip.length)) }) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit copied link")
                            }
                        }
                    }
                }
                if (q.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { go(q) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(24.dp))
                            Text(q, modifier = Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { field = TextFieldValue(q, TextRange(q.length)) }) {
                                Icon(Icons.AutoMirrored.Filled.CallMade, contentDescription = "Use text")
                            }
                        }
                    }
                    items(suggestions) { s ->
                        Row(Modifier.fillMaxWidth().clickable { go(s.url) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(24.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                                Text(s.title.ifBlank { hostOf(s.url) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(s.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { field = TextFieldValue(s.url, TextRange(s.url.length)) }) {
                                Icon(Icons.AutoMirrored.Filled.CallMade, contentDescription = "Fill address")
                            }
                        }
                    }
                } else {
                    items(tiles.chunked(4)) { rowTiles ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                            rowTiles.forEach { t ->
                                Column(Modifier.weight(1f).clickable { go(t.url) }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(28.dp)),
                                        contentAlignment = Alignment.Center
                                    ) { Text(hostOf(t.url).take(1).uppercase(), style = MaterialTheme.typography.titleLarge) }
                                    Text(hostOf(t.url), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                            repeat(4 - rowTiles.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}
